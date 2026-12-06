#!/usr/bin/env python3
"""
Look a word up in dictionary.db the way the app does (app/.../data/Dictionary.kt
follows the same steps; keep the two in step).

  1. Rows whose key is fold(word). If any form or headword matches the word
     exactly (accents included, case ignored), keep only the exact ones;
     otherwise keep them all, so 19th-century spellings (fué, á) still land.
  2. Nothing found: split off attached pronouns (dímelo = di + me + lo) and
     look the verb up.
  3. Still nothing: try the modern spelling of an old verb ending
     (seguistes > seguisteis, hacelle > hacerle) and repeat 1-2.

Usage: python dict_lookup.py dist/dictionary.db dijo dixo dímelo
"""
from __future__ import annotations

import json
import re
import sqlite3
import sys
import unicodedata
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import es_morph as M  # noqa: E402

VARIANT_OF = re.compile(r'(?:spelling|form|abbreviation) of "([^"]+)"')
PUNCT = "¡!¿?.,;:«»\"'“”‘’()[]—–-…"


def _forms(con, key):
    return [
        {"form": f or key, "lemma": lemma, "pos": pos, "tags": tags, "via": via}
        for f, lemma, pos, tags, via in con.execute(
            "SELECT f.form, f.lemma, f.pos, t.text, f.via FROM forms f JOIN tagsets t ON t.id = f.tags "
            "WHERE f.key = ?", (key,))
    ]


def _entries(con, key):
    return [
        {"word": w, "pos": pos, "gender": g, "etymology": ety, "usage": use, "senses": json.loads(senses)}
        for w, pos, g, ety, use, senses in con.execute(
            "SELECT word, pos, gender, etymology, usage, senses FROM entries WHERE key = ? ORDER BY id", (key,))
    ]


def _rank(f):
    """With pronouns attached, imperatives, infinitives and gerunds come first."""
    return 0 if any(t in f["tags"] for t in ("imperative", "infinitive", "gerund")) else 1


def lookup(con, word: str) -> dict:
    r = _lookup(con, word)
    if not r["headwords"] and not r["analyses"]:
        # Older verb endings (seguistes, hacelle): try the modern spelling.
        for alt in M.archaic_respellings(r["word"].lower()):
            r2 = _lookup(con, alt)
            if r2["analyses"] or r2["headwords"]:
                analyses = [dict(a, via=a["via"] or alt) for a in r2["analyses"]]
                analyses += [{"form": alt, "lemma": h["word"], "pos": h["pos"], "tags": "", "via": alt,
                              "clitics": [], "entries": [h]} for h in r2["headwords"]]
                return {"word": r["word"], "headwords": [], "analyses": analyses}
    return r


def _lookup(con, word: str) -> dict:
    w = unicodedata.normalize("NFC", word).strip().strip(PUNCT)
    lw = w.lower()
    key = M.fold(w)
    forms, heads = _forms(con, key), _entries(con, key)
    if not forms and not heads and word.rstrip().endswith("."):
        heads = [h for h in _entries(con, key + ".") if h["word"].lower() == lw + "."]   # Sr., Vd.
    exact_f = [f for f in forms if f["form"] == lw]
    exact_h = [h for h in heads if h["word"] in (w, lw)] or [h for h in heads if h["word"].lower() == lw]
    if exact_f or exact_h:
        forms, heads = exact_f, exact_h
    clitics: list[str] = []
    if not forms and not heads:
        for base, cl in M.split_clitics(lw):
            found = [f for f in _forms(con, M.fold(base)) if f["pos"] == "v" and f["form"] == base]
            if not found:
                found = [{"form": base, "lemma": h["word"], "pos": "v", "tags": "infinitive", "via": ""}
                         for h in _entries(con, M.fold(base)) if h["pos"] == "v" and h["word"] == base]
            if found:
                forms, clitics = found, cl
                break

    # A headword that is only a variant of another word (fué, mesmo, á):
    # bring in what that word is.
    for h in heads:
        for target in {m.group(1) for s in h["senses"] for m in [VARIANT_OF.search(s["g"])] if m}:
            if M.fold(target) == key and target.lower() == lw:
                continue
            tf = [dict(f, via=target) for f in _forms(con, M.fold(target)) if f["form"] == target.lower()]
            th = [h2 for h2 in _entries(con, M.fold(target)) if h2["word"] == target]
            forms = forms + tf + [{"form": target, "lemma": h2["word"], "pos": h2["pos"], "tags": "",
                                   "via": target} for h2 in th]

    analyses = []
    seen = set()
    for f in sorted(forms, key=_rank) if clitics else forms:
        k = (f["lemma"], f["pos"], f["tags"])
        if k in seen:
            continue
        seen.add(k)
        lemma_entries = [e for e in _entries(con, M.fold(f["lemma"])) if e["word"] == f["lemma"]]
        same_pos = [e for e in lemma_entries if e["pos"] == f["pos"]]
        analyses.append({**f, "clitics": clitics, "entries": same_pos or lemma_entries})
    return {"word": w, "headwords": heads, "analyses": analyses}


def main(argv=None):
    argv = argv if argv is not None else sys.argv[1:]
    con = sqlite3.connect(argv[0])
    for word in argv[1:]:
        r = lookup(con, word)
        print(f"== {r['word']}")
        for h in r["headwords"]:
            print(f"  [{h['pos']}] " + " | ".join(s["g"] for s in h["senses"][:3]))
        for a in r["analyses"]:
            extra = (" + " + " + ".join(a["clitics"])) if a["clitics"] else ""
            via = f" (via {a['via']})" if a["via"] else ""
            gloss = a["entries"][0]["senses"][0]["g"] if a["entries"] else ""
            print(f"  {a['form']}{extra} = {a['lemma']} ({a['pos']}): {a['tags']}{via}  — {gloss}")


if __name__ == "__main__":
    main()
