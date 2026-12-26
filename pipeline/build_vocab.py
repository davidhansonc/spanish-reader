#!/usr/bin/env python3
"""
Build vocab.tsv, the word list behind the app's Words to Anki: which dictionary
word each form in the library belongs to, and how often each dictionary word is
used in the whole library.

A form can belong to several words (vino: el vino, venir; casa: la casa, casar).
The texts are not tagged, so each form is given to the word it most likely is,
over the library as a whole, by expectation-maximization on
    P(word) * P(place in the paradigm | part of speech)
Casar is common enough in casar, casó, casado to explain some of the casa's in
the library, but far from all of them, so casa goes to the noun.

Usage:
  python pipeline/build_vocab.py spanish.db dictionary.db --out app/src/main/assets/vocab.tsv

Lines (the app's data/Vocab.kt reads them), most used word first:
  lemma <TAB> pos <TAB> times used in the library <TAB> 1 if a name <TAB> forms
A dictionary word is one line whatever it is used as (poder, v,n: can; power), its
parts of speech in order of use. Forms are separated by spaces, each written as the number of letters it shares
with the start of the lemma, in base 36, then the rest: under decir, "1ijo" is
d + ijo. Only forms used at least --min-form times are listed; the
app looks the others up in the dictionary.
"""
from __future__ import annotations

import argparse
import collections
import multiprocessing
import re
import sqlite3
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import dict_lookup  # noqa: E402

WORD = re.compile(r"[^\W\d_]+")          # the same words as Vocab.WORD in the app
ITERATIONS = 25
DIGITS = "0123456789abcdefghijklmnopqrstuvwxyz"
NAME_POS = "prop"
# Little words. Next to one of these, a noun or interjection of up to three letters written
# the same (la, the musical note; no, a refusal) is too rare to count.
MIN_POS_SHARE = 0.15                     # a part of speech used less than this is left out of its line
CLOSED_POS = {"prep", "conj", "art", "pron", "adv", "contraction", "determiner"}
# Letters, suffixes and the like have entries of their own; they are not words of a text.
SKIP_POS = {"letter", "suffix", "prefix", "symbol", "interfix", "infix", "affix", "phrase", "proverb", "punct"}


def count_forms(db: str) -> dict[str, tuple[int, int]]:
    """form in lower case -> (times used, times used in lower case)."""
    counts = collections.Counter()
    con = sqlite3.connect(db)
    for (text,) in con.execute("SELECT text FROM paragraphs"):
        counts.update(WORD.findall(text))
    con.close()
    out: dict[str, list[int]] = {}
    for w, n in counts.items():
        low = w.lower()
        r = out.setdefault(low, [0, 0])
        r[0] += n
        if w == low:
            r[1] += n
    return {w: (a, b) for w, (a, b) in out.items()}


def is_name(total: int, lower: int) -> bool:
    """Written with a capital nearly always, not just at the start of a sentence."""
    return lower * 20 < total


def candidates(result: dict) -> list[tuple[str, str, str]]:
    """(lemma, pos, tags) for everything a word can be. A headword that is only
    a variant of another (fué) stands for that one, which is among the analyses."""
    out = []
    for a in result["analyses"]:
        out.append((a["lemma"], a["pos"], a["tags"]))
    for h in result["headwords"]:
        if result["analyses"] and all(dict_lookup.VARIANT_OF.search(s["g"]) for s in h["senses"]):
            continue
        out.append((h["word"], h["pos"], ""))
    return [c for c in dict.fromkeys(out) if c[1] not in SKIP_POS]


_con = None


def _open(path):
    global _con
    _con = sqlite3.connect(path)


def _analyse(job):
    form, name = job
    cands = candidates(dict_lookup.lookup(_con, form))
    if name:
        # Sancho, Dios: the name when the dictionary has it, else what the word otherwise is.
        capital = candidates(dict_lookup.lookup(_con, form[:1].upper() + form[1:]))
        cands = [c for c in capital if c[1] == NAME_POS] or cands
    else:
        cands = [c for c in cands if c[1] != NAME_POS] or cands
    if len(form) <= 3 and any(c[1] in CLOSED_POS for c in cands):
        cands = [c for c in cands if c[1] in CLOSED_POS or c[1] == "v"]
    if len(form) <= 2 and any(c[1] == "v" for c in cands):
        cands = [c for c in cands if c[1] not in ("n", "adv", "interj")]      # es, ha, he, va
    # Words with one form only look likelier than they are beside words with several:
    # nombre is not the interjection, and fácil is the adjective.
    cands = [c for c in cands if c[1] != "interj"] or cands
    adjectives = {c[0] for c in cands if c[1] == "adj"}
    cands = [c for c in cands if not (c[1] == "adv" and c[0] in adjectives)]
    return form, cands


def analyse(forms: dict, dictionary: str) -> dict[str, list]:
    jobs = [(f, is_name(*n)) for f, n in forms.items()]
    with multiprocessing.Pool(initializer=_open, initargs=(dictionary,)) as pool:
        return {f: c for f, c in pool.imap_unordered(_analyse, jobs, chunksize=500) if c}


def disambiguate(cands: dict[str, list], counts: dict[str, int]):
    """-> ({form: lemma}, {(lemma, pos): times used})"""
    lemma_p: dict = collections.defaultdict(lambda: 1.0)
    tag_p: dict = collections.defaultdict(lambda: 1.0)
    lemma_n: dict = {}
    # An adjective with one form for both genders (grande, joven) spreads over fewer places
    # than casado does, so weighed as an adjective it would always lose to the noun
    # written the same. Those two share the noun's weight.
    gendered = {c[0] for cs in cands.values() for c in cs if c[1] == "adj" and "feminine" in c[2]}

    def weight(c, cs):
        t = tag_p[c[1], c[2]]
        if c[1] == "adj" and c[0] not in gendered and (c[0], "n", c[2]) in cs:
            t = max(t, tag_p["n", c[2]])
        return lemma_p[c[0], c[1]] * t

    for _ in range(ITERATIONS):
        lemma_n = collections.defaultdict(float)
        tag_n = collections.defaultdict(float)
        pos_n = collections.defaultdict(float)
        for form, cs in cands.items():
            n = counts[form]
            weights = [weight(c, cs) for c in cs]
            total = sum(weights) or 1.0
            for c, w in zip(cs, weights):
                share = n * w / total
                lemma_n[c[0], c[1]] += share
                tag_n[c[1], c[2]] += share
                pos_n[c[1]] += share
        lemma_p = lemma_n
        tag_p = {k: v / pos_n[k[0]] if pos_n[k[0]] else 0.0 for k, v in tag_n.items()}
    best = {}
    for form, cs in cands.items():
        per_word = collections.defaultdict(float)
        for c in cs:
            per_word[c[0]] += weight(c, cs)
        best[form] = max(per_word, key=per_word.get)
    return best, lemma_n


def encode(form: str, lemma: str) -> str:
    k = 0
    while k < min(len(form), len(lemma), 35) and form[k] == lemma[k]:
        k += 1
    return DIGITS[k] + form[k:]


def rows(forms: dict, cands: dict, min_form: int):
    best, lemma_n = disambiguate(cands, {f: n for f, (n, _) in forms.items()})
    forms_of = collections.defaultdict(list)
    for form, lemma in best.items():
        forms_of[lemma].append(form)
    pos_of = collections.defaultdict(dict)
    for (lemma, pos), n in lemma_n.items():
        pos_of[lemma][pos] = n
    out = []
    for lemma, fs in forms_of.items():
        by_pos = sorted(pos_of[lemma].items(), key=lambda x: (-x[1], x[0]))
        used = sum(n for _, n in by_pos)
        if used < 0.5:
            continue
        pos = [p for i, (p, n) in enumerate(by_pos) if i == 0 or n >= MIN_POS_SHARE * used]
        listed = sorted((f for f in fs if forms[f][0] >= min_form), key=lambda f: (-forms[f][0], f))
        name = pos[0] == NAME_POS or all(is_name(*forms[f]) for f in fs)
        out.append((lemma, ",".join(pos), max(1, round(used)), int(name),
                    " ".join(encode(f, lemma) for f in listed)))
    out.sort(key=lambda r: (-r[2], r[0], r[1]))
    return out


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("library")
    ap.add_argument("dictionary")
    ap.add_argument("--out", required=True)
    ap.add_argument("--min-form", type=int, default=5)
    a = ap.parse_args(argv)
    forms = count_forms(a.library)
    cands = analyse(forms, a.dictionary)
    table = rows(forms, cands, a.min_form)
    with open(a.out, "w", encoding="utf-8", newline="\n") as f:
        for r in table:
            f.write("\t".join(map(str, r)) + "\n")
    total = sum(n for n, _ in forms.values())
    known = sum(forms[f][0] for f in cands)
    print(f"{len(table)} words; {known / total:.1%} of the {total} words in the library are in the dictionary")


if __name__ == "__main__":
    main()
