#!/usr/bin/env python3
"""
The English to Spanish search: which Spanish entries have a given English word as a translation.

Made from the English glosses already in dictionary.db ("home, house (where one lives)" gives
home and house), so it needs no other source. build_dict.py calls add().

Tables (optional for the app, so schema_version stays 1):
  english(key, ord, entry, senses)   WITHOUT ROWID, primary key (key, ord)
      key     the English word, fold()ed
      ord     best translation first (see score())
      entry   entries.id
      senses  which senses say so, "0,3": positions in the entry's senses counted depth first
              (a sense, then its sub-senses)
  english_forms(form, base)          WITHOUT ROWID
      houses > house, went > go, better > good; both are english keys or lead to one

Usage: python pipeline/english_index.py dist/dictionary.db house red went
"""
from __future__ import annotations

import collections
import csv
import json
import math
import re
import sqlite3
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import es_morph as M  # noqa: E402

# Labels of senses that aren't the plain modern word: ranked lower, not left out.
RESTRICTED = re.compile(
    r"obsolete|archaic|dated|rare|uncommon|historical|dialectal|nonstandard|proscribed|slang|vulgar|"
    r"colloquial|informal|derogatory|offensive|euphemistic|humorous|figurative|poetic|literary|rustic|"
    r"text messaging|Spain|Mexico|Latin America|Latam|America|Caribbean|Chile|Colombia|Venezuela|Peru|"
    r"Rioplatense|Argentina|Uruguay|Paraguay|Bolivia|Ecuador|Cuba|Puerto Rico|Dominican Republic|"
    r"Costa Rica|Honduras|El Salvador|Guatemala|Nicaragua|Panama|Philippines|Canary|Andalusia|Andes|"
    r"Cono Sur|New Mexico|\bUS\b", re.I)
# Glosses about the word, not translations of it.
ABOUT = re.compile(r'\b(?:of|for) "|^(?:used|indicates|expresses|forms)\b', re.I)
# "of, from or relating to London": London isn't a translation, and neither is "of".
RELATING = re.compile(r"^(?:of|from|relating|related|pertaining)\b(?=.*\s\S)", re.I)
SMALL = {"of", "to", "and", "or", "not", "from", "with", "the", "a", "an", "for", "in", "on", "at", "by", "etc", "e.g", "i.e"}
LEAD = re.compile(r"^(?:to be|to|an?|the|be)\s+(?=\S)", re.I)
WORD = re.compile(r"[^\W\d_][\w'’.-]*$")


def outside_brackets(text: str) -> str:
    """The gloss without its (notes) and [grammar]."""
    out, depth = [], 0
    for ch in text:
        if ch in "([":
            depth += 1
        elif ch in ")]":
            depth = max(0, depth - 1)
        elif depth == 0:
            out.append(ch)
    return "".join(out)


def translations(gloss: str, pos: str = "") -> list[tuple[str, float]]:
    """
    The single English words a gloss gives, each with how far it is from being the main
    translation: "to talk; to speak up; to chat" > (talk, 0), (chat, 2).
    """
    plain = outside_brackets(gloss)
    if ABOUT.search(gloss) or (pos != "prep" and RELATING.search(plain.strip())):
        return []
    parts = [re.sub(r"\s+", " ", p).strip(" .!?¡¿\"“”") for p in re.split(r"[,;:/]|(?<=\w)\s+or\s+(?=\w)", plain)]
    parts = [p for p in parts if p]
    if pos == "prop":             # "a city in Antioquia, Colombia"
        parts = parts[:1]
    out = []
    # After an explanation, a single word is seldom a translation: "a drink of maize, water and sugar".
    if parts and len(parts[0].split()) > 4:
        return []
    for i, part in enumerate(parts):
        word = LEAD.sub("", part)
        away = min(i, 4)
        if re.fullmatch(r"(?:to )?be", part, re.I):
            word = "be"
        elif re.match(r"to be ", part, re.I):          # "to be left" isn't quite left
            away += 3
        # Loose ends of a longer phrase: "of, or like, a monk".
        if i and word.lower() in SMALL:
            continue
        if WORD.match(word):
            out.append((word, away))
    return out


def flatten(senses: list[dict]):
    for s in senses:
        yield s
        yield from flatten(s.get("sub", []))


def score(freq: int, order: int, away: float, qualifier: str, noted: bool, pos: str) -> float:
    """Common Spanish words first, helped by the word being the main meaning."""
    s = math.log10(freq + 3)
    s -= 0.55 * min(order, 5) + 0.3 * away
    if order == 0 and away == 0:
        s += 0.7
    if pos in ("phrase", "proverb"):
        s -= 1
    if RESTRICTED.search(qualifier or ""):
        s -= 2.5
    if noted:                     # "house (music)": a narrower meaning
        s -= 0.2
    return s


def read_frequency(path: Path) -> dict[tuple[str, str], int]:
    """(lemma, pos) -> how often it occurs, from spanish_data's frequency.csv."""
    if not path.exists():
        return {}
    with path.open(encoding="utf-8", newline="") as f:
        return {(r["spanish"], r["pos"]): int(r["count"]) for r in csv.DictReader(f)}


# ---------------------------------------------------------------- English forms

IRREGULAR = """
be am is are was were been being|have has had having|do does did done|go goes went gone|say said|
see saw seen|come came|take took taken|get got gotten|give gave given|know knew known|think thought|
tell told|become became|leave left|feel felt|bring brought|begin began begun|keep kept|hold held|
write wrote written|stand stood|hear heard|mean meant|meet met|run ran|pay paid|sit sat|speak spoke spoken|
lie lay lain lying|lay laid|lead led|read|grow grew grown|lose lost|fall fell fallen|send sent|build built|
understand understood|draw drew drawn|break broke broken|spend spent|rise rose risen|drive drove driven|
buy bought|wear wore worn|choose chose chosen|seek sought|throw threw thrown|catch caught|deal dealt|
win won|forget forgot forgotten|sleep slept|fight fought|teach taught|eat ate eaten|sing sang sung|
strike struck stricken|hang hung|shake shook shaken|ride rode ridden|feed fed|shoot shot|drink drank drunk|
swim swam swum|fly flew flown|steal stole stolen|hide hid hidden|bite bit bitten|blow blew blown|
sell sold|find found|make made|bear bore borne born|beat beaten|bend bent|bind bound|bleed bled|breed bred|
burn burnt|cling clung|creep crept|dig dug|dream dreamt|dwell dwelt|flee fled|forbid forbade forbidden|
forgive forgave forgiven|freeze froze frozen|grind ground|kneel knelt|leap leapt|learn learnt|lend lent|
light lit|overcome overcame|ring rang rung|sew sewn|shine shone|show shown|shrink shrank shrunk|
sink sank sunk|slay slew slain|slide slid|sow sown|spill spilt|spin spun|spit spat|spring sprang sprung|
stick stuck|sting stung|stink stank stunk|swear swore sworn|sweep swept|swell swollen|swing swung|
tear tore torn|tread trod trodden|wake woke woken|weave wove woven|weep wept|wind wound|wring wrung|
withdraw withdrew withdrawn|undo undid undone|can could|will would|shall should|may might|die dying|tie tying|
man men|woman women|child children|person people|foot feet|tooth teeth|goose geese|mouse mice|louse lice|ox oxen|
wife wives|knife knives|life lives|leaf leaves|half halves|wolf wolves|thief thieves|loaf loaves|shelf shelves|
calf calves|self selves|scarf scarves|hoof hooves|
good better best|bad worse worst|far farther farthest further furthest|little less least|much more most|
many more most|old elder eldest|I me|he him|she her|we us|they them|who whom|this these|that those|a an
"""


def irregular_forms():
    for group in IRREGULAR.replace("\n", "").split("|"):
        base, *forms = group.split()
        for f in forms:
            yield f, base


VOWELS = "aeiou"


def regular_forms(word: str, pos: str) -> set[str]:
    """Regular plurals, -ing, -ed, -er, -est. Where doubling depends on the stress, both spellings."""
    if not re.fullmatch(r"[a-z]{2,}", word):
        return set()
    y = word.endswith("y") and word[-2] not in VOWELS
    if re.search(r"(?:s|x|z|ch|sh)$", word) or (word.endswith("o") and word[-2] not in VOWELS):
        s = {word + "es"} | ({word + "s"} if word.endswith("o") else set())
    else:
        s = {word[:-1] + "ies"} if y else {word + "s"}
    if pos == "n":
        return s
    if word.endswith("ie"):
        ed, ing = {word}, {word[:-2] + "y"}
    elif word.endswith("e"):
        ed, ing = {word}, {word if word.endswith(("ee", "oe", "ye")) else word[:-1]}
    elif y:
        ed, ing = {word[:-1] + "ie"}, {word}
    else:
        stems = {word}
        if re.search(r"[^aeiou][aeiou][^aeiouwxy]$", word) or re.fullmatch(r"[aeiou][^aeiouwxy]", word):
            one_syllable = len(re.findall(r"[aeiouy]+", word)) == 1
            stems = ({word + word[-1]} if one_syllable else {word, word + word[-1]})
        ed, ing = {x + "e" for x in stems}, stems
    if pos == "v":
        return s | {x + "d" for x in ed} | {x + "ing" for x in ing}
    if pos == "adj" and len(re.findall(r"[aeiouy]+", word)) <= 2:
        return {x + "r" for x in ed} | {x + "st" for x in ed}
    return set()


# ---------------------------------------------------------------- build


def add(con: sqlite3.Connection, freq: dict[tuple[str, str], int]) -> dict:
    """Add the tables to a dictionary.db that has its entries."""
    found: dict[str, dict[int, list]] = collections.defaultdict(dict)   # key -> entry -> [score, senses]
    kinds: dict[str, set[str]] = collections.defaultdict(set)
    words: dict[int, tuple[str, str]] = {}
    for eid, word, pos, senses in con.execute("SELECT id, word, pos, senses FROM entries"):
        n = freq.get((word, pos), 0)
        words[eid] = (word, pos)
        # Letters, prefixes and misspellings aren't answers to a search for a word.
        if pos in ("prefix", "suffix", "letter", "symbol"):
            continue
        for order, s in enumerate(flatten(json.loads(senses))):
            for en, away in translations(s["g"], pos):
                sc = score(n, order, away, s.get("q", ""), "(" in s["g"], pos)
                row = found[M.fold(en)].setdefault(eid, [sc, []])
                row[0] = max(row[0], sc)
                if order not in row[1]:
                    row[1].append(order)
                kinds[M.fold(en)].add(pos)
    con.executescript(
        """
        DROP TABLE IF EXISTS english;
        DROP TABLE IF EXISTS english_forms;
        CREATE TABLE english(
            key TEXT NOT NULL, ord INTEGER NOT NULL, entry INTEGER NOT NULL REFERENCES entries(id),
            senses TEXT NOT NULL, PRIMARY KEY(key, ord)) WITHOUT ROWID;
        CREATE TABLE english_forms(
            form TEXT NOT NULL, base TEXT NOT NULL, PRIMARY KEY(form, base)) WITHOUT ROWID;
        """
    )
    for key, rows in found.items():
        # One row for a word that has several entries (rojo, red and rojo, communist): its best.
        ranked, seen = [], set()
        for r in sorted(rows.items(), key=lambda r: (-r[1][0], r[0])):
            if words[r[0]] not in seen:
                seen.add(words[r[0]])
                ranked.append(r)
        con.executemany("INSERT INTO english VALUES (?,?,?,?)",
                        ((key, i, eid, ",".join(map(str, at))) for i, (eid, (_, at)) in enumerate(ranked)))
    irregular = {(M.fold(f), M.fold(b)) for f, b in irregular_forms()}
    has_irregular = {b for _, b in irregular}
    forms = {(f, b) for f, b in irregular if b in found}
    for key, poses in kinds.items():
        for pos in poses & {"n", "v", "adj"}:
            for f in regular_forms(key, pos):
                # Not "goed", "mans"; but "goes" and "making" are regular.
                if key in has_irregular and not f.endswith(("s", "ing")):
                    continue
                forms.add((f, key))
    con.executemany("INSERT OR IGNORE INTO english_forms VALUES (?,?)", sorted(f for f in forms if f[0] != f[1]))
    con.commit()
    return {"english words": len(found), "english translations": con.execute("SELECT count(*) FROM english").fetchone()[0],
            "english forms": len(forms)}


def search(con: sqlite3.Connection, word: str) -> list[dict]:
    """As Dictionary.english in the app: the word itself, then what it is a form of."""
    key = M.fold(word.strip().strip("¡!¿?.,;:\"“”").replace("’", "'"))
    bases = [b for b, in con.execute("SELECT base FROM english_forms WHERE form = ? ORDER BY base", (key,))]
    out, seen = [], set()
    for k in [key] + bases:
        for eid, at, w, pos, senses in con.execute(
                "SELECT e.id, x.senses, e.word, e.pos, e.senses FROM english x JOIN entries e ON e.id = x.entry "
                "WHERE x.key = ? ORDER BY x.ord", (k,)):
            if eid in seen:
                continue
            seen.add(eid)
            every = list(flatten(json.loads(senses)))
            out.append({"english": k, "word": w, "pos": pos, "glosses": [every[int(i)]["g"] for i in at.split(",")]})
    return out


def main(argv=None):
    db, *words = argv if argv is not None else sys.argv[1:]
    con = sqlite3.connect(db)
    for word in words:
        print(f"== {word}")
        for r in search(con, word)[:12]:
            print(f"  {r['english']}: {r['word']} ({r['pos']})  {' | '.join(r['glosses'])[:90]}")


if __name__ == "__main__":
    main()
