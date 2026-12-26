#!/usr/bin/env python3
"""
Build dictionary.db, the app's offline Spanish-English dictionary and parser.

Source: Wiktionary's Spanish entries as extracted by github.com/doozan/spanish_data
(CC BY-SA, updated about monthly):
  es-en.data       every Spanish headword with its senses, gender, etymology
  es_allforms.csv  every inflected form -> its lemma(s)
  frequency.csv    how common each lemma is (ranks the English to Spanish search)
es_morph.py names each form's place in the paradigm (dijo: decir, preterite,
3rd person singular).

Usage:
  git clone --depth 1 https://github.com/doozan/spanish_data corpora/spanish_data
  python pipeline/build_dict.py corpora/spanish_data --out dist/dictionary.db

Schema (schema_version 1):
  entries(word, key, pos, gender, etymology, usage, senses)  senses is JSON:
      [{"g": gloss, "q": qualifier, "s": synonyms, "sub": [same shape]}]
  forms(key, form, lemma, pos, tags, via)   WITHOUT ROWID, primary key starts with key
      key   fold(form): lower case without accents, the lookup column
      form  '' when it equals key (most rows), saves space
      tags  tagsets.id; tagsets.text is "preterite, 3rd person singular; ..." or ""
      via   for an old or variant spelling, the standard form it was resolved
            through (dixo -> via dijo -> decir); '' otherwise
  Forms that are a listed verb form plus attached pronouns (dámelo) are left
  out; the app splits the pronouns off with the same rules as es_morph.split_clitics.
  english, english_forms: the English to Spanish search, see english_index.py.
"""
from __future__ import annotations

import argparse
import collections
import csv
import html
import json
import re
import sqlite3
import subprocess
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import english_index  # noqa: E402
import es_morph as M  # noqa: E402

SCHEMA_VERSION = 1
EXTRA = Path(__file__).resolve().parent / "dict_extra.data"

# ---------------------------------------------------------------- es-en.data


def clean(text: str) -> str:
    """Wiki leftovers out of a gloss: entities and the few remaining templates."""
    text = html.unescape(text).replace("‎", "")

    def template(m):
        parts = [p for p in m.group(1).split("|")]
        name, args = parts[0].strip(), parts[1:]
        pos = [a for a in args if "=" not in a]
        if name.endswith("spelling of") and pos:
            target = pos[0]
            year = f" ({pos[1]})" if len(pos) > 1 and pos[1].isdigit() else ""
            return f'{name.replace("es-", "")} "{target}"{year}'
        if name in ("tcl", "transclude"):
            return ""
        # Drop language codes, keep the words.
        words = [a for a in pos if not re.fullmatch(r"[a-z]{2,3}(-[a-z]+)?", a)]
        return " ".join(words)

    for _ in range(3):
        new = re.sub(r"\{\{([^{}]*)\}\}", template, text)
        if new == text:
            break
        text = new
    return re.sub(r"\s+", " ", text).strip()


def parse_es_en(path: Path):
    """Yield (word, entry) from es-en.data, one entry per part of speech."""
    word, entry, sense, sub = None, None, None, None

    def flush():
        if word and entry and entry["senses"]:
            return word, entry
        return None

    with path.open(encoding="utf-8") as f:
        for raw in f:
            line = raw.rstrip("\n")
            if line == "_____":
                r = flush()
                if r:
                    yield r
                word, entry, sense, sub = None, None, None, None
                continue
            if word is None:
                word = line
                continue
            if line.startswith("pos: "):
                r = flush()
                if r:
                    yield r
                entry = {"pos": line[5:].strip(), "senses": []}
                sense = sub = None
                continue
            if entry is None:
                continue
            indent = len(line) - len(line.lstrip(" "))
            key, _, value = line.strip().partition(": ")
            value = value.strip()
            if indent == 2:
                if key == "gloss":
                    sense = {"g": clean(value)}
                    entry["senses"].append(sense)
                    sub = None
                elif key == "g":
                    entry["gender"] = value
                elif key == "etymology":
                    entry["etymology"] = clean(value)
                elif key == "usage":
                    entry["usage"] = clean(value)
                elif key == "q" and entry["senses"]:
                    entry["senses"][-1]["q"] = clean(value)
            elif indent == 4 and sense is not None:
                if key == "_gloss":
                    sub = {"g": clean(value)}
                    sense.setdefault("sub", []).append(sub)
                elif key in ("q", "syn"):
                    sense["q" if key == "q" else "s"] = clean(value)
            elif indent >= 6 and sub is not None and key in ("q", "syn"):
                sub["q" if key == "q" else "s"] = clean(value)
    r = flush()
    if r:
        yield r


# ---------------------------------------------------------------- es_allforms.csv


def read_allforms(path: Path):
    """(form, pos, lemma) rows."""
    with path.open(encoding="utf-8", newline="") as f:
        for parts in csv.reader(f):
            if len(parts) < 3:
                continue
            form, pos = parts[0], parts[1]
            for lemma in parts[2:]:
                if lemma:
                    yield form, pos, lemma


# ---------------------------------------------------------------- build


def build_forms(rows, headwords: set[tuple[str, str]]):
    """
    rows: (form, pos, lemma). headwords: (word, pos) pairs that have entries.
    Returns (form, lemma, pos, tags, via) rows and some counts.
    """
    by_lemma: dict[tuple[str, str], set[str]] = collections.defaultdict(set)
    for form, pos, lemma in rows:
        by_lemma[(lemma, pos)].add(form)

    out = []
    stats = collections.Counter()
    verb_analysis: dict[str, dict[str, list[str]]] = {}
    for (lemma, pos), forms in by_lemma.items():
        if pos == "v" and re.search(r"(ar|er|ir|ír)(se)?$", lemma) and " " not in lemma:
            listed, every = M.analyze_verb(lemma, forms)
            verb_analysis[lemma] = listed
            for form in forms:
                if form in listed:
                    out.append((form, lemma, pos, M.verb_tags(listed[form]), None))
                    stats["verb placed"] += 1
                    continue
                splits = [(b, c) for b, c in M.split_clitics(form) if b in every]
                if any(b in forms for b, _ in splits):
                    stats["verb + pronouns (left to the app)"] += 1
                    continue
                if splits:
                    b, c = splits[0]
                    tags = M.verb_tags(every[b]) + " + " + " + ".join(c)
                    out.append((form, lemma, pos, tags, None))
                    stats["verb + pronouns (kept)"] += 1
                else:
                    out.append((form, lemma, pos, "", None))
                    stats["verb unplaced"] += 1
        else:
            for form in forms:
                out.append((form, lemma, pos, M.nominal_tags(form, lemma, pos), None))
                stats[f"{pos} forms"] += 1

    # Nouns and adjectives with no listed forms at all (bueno): add the regular ones.
    for word, pos in headwords:
        if pos in ("n", "adj") and (word, pos) not in by_lemma:
            for form, tags in M.regular_nominal_forms(word, pos).items():
                out.append((form, word, pos, tags, None))
                stats["regular forms added"] += 1

    # Old spellings point at a form rather than a lemma (dixo -> dijo):
    # follow them one step to the lemma.
    by_form = collections.defaultdict(list)
    for r in out:
        by_form[(r[0], r[2])].append(r)
    resolved = []
    for r in out:
        form, lemma, pos, tags, _ = r
        if (lemma, pos) not in headwords and (lemma, pos) in by_form and lemma != form:
            for t in by_form[(lemma, pos)]:
                if t[1] != lemma:
                    resolved.append((form, t[1], pos, t[3], lemma))
                    stats["resolved through a variant spelling"] += 1
            continue
        resolved.append(r)

    # A form that is its own lemma with nothing to add (casa, hablar) is
    # found through entries; no forms row needed.
    final = [r for r in resolved if not (r[0] == r[1] and r[3] in ("", "infinitive"))]
    return final, stats


def build(src: Path, out: Path):
    t0 = time.time()
    entries = list(parse_es_en(src / "es-en.data"))
    headwords = {(w, e["pos"]) for w, e in entries}
    # A few common words the extract lacks (the preposition a, abbreviations).
    for w, e in parse_es_en(EXTRA):
        if (w, e["pos"]) not in headwords:
            entries.append((w, e))
            headwords.add((w, e["pos"]))
    forms, stats = build_forms(read_allforms(src / "es_allforms.csv"), headwords)

    out.parent.mkdir(parents=True, exist_ok=True)
    if out.exists():
        out.unlink()
    con = sqlite3.connect(out)
    con.executescript(
        """
        CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT);
        CREATE TABLE entries(
            id INTEGER PRIMARY KEY, word TEXT NOT NULL, key TEXT NOT NULL, pos TEXT NOT NULL,
            gender TEXT, etymology TEXT, usage TEXT, senses TEXT NOT NULL);
        CREATE TABLE tagsets(id INTEGER PRIMARY KEY, text TEXT NOT NULL);
        CREATE TABLE forms(
            key TEXT NOT NULL, form TEXT NOT NULL, lemma TEXT NOT NULL, pos TEXT NOT NULL,
            tags INTEGER NOT NULL REFERENCES tagsets(id), via TEXT NOT NULL,
            PRIMARY KEY(key, form, lemma, pos, via)) WITHOUT ROWID;
        """
    )
    con.executemany(
        "INSERT INTO entries(word, key, pos, gender, etymology, usage, senses) VALUES (?,?,?,?,?,?,?)",
        (
            (w, M.fold(w), e["pos"], e.get("gender"), e.get("etymology"), e.get("usage"),
             json.dumps(e["senses"], ensure_ascii=False, separators=(",", ":")))
            for w, e in entries
        ),
    )
    tagsets = {t: i for i, t in enumerate(sorted({r[3] for r in forms}))}
    con.executemany("INSERT INTO tagsets(id, text) VALUES (?,?)", ((i, t) for t, i in tagsets.items()))
    rows = {}
    for f, lemma, pos, tags, via in forms:
        k = M.fold(f)
        pk = (k, "" if k == f else f, lemma, pos, via or "")
        # Same form, lemma and pos from two lists: keep the analysis with more to say.
        if pk not in rows or len(tags) > len(rows[pk][1]):
            rows[pk] = (pk, tags)
    con.executemany(
        "INSERT INTO forms(key, form, lemma, pos, via, tags) VALUES (?,?,?,?,?,?)",
        (pk + (tagsets[tags],) for pk, tags in rows.values()),
    )
    con.execute("CREATE INDEX entries_key ON entries(key)")
    stats.update(english_index.add(con, english_index.read_frequency(src / "frequency.csv")))
    try:
        commit = subprocess.run(["git", "-C", str(src), "log", "-1", "--format=%h %cs"],
                                capture_output=True, text=True, check=True).stdout.strip()
    except (OSError, subprocess.CalledProcessError):
        commit = ""
    n_entries = con.execute("SELECT count(*) FROM entries").fetchone()[0]
    n_forms = con.execute("SELECT count(*) FROM forms").fetchone()[0]
    meta = {
        "schema_version": str(SCHEMA_VERSION),
        "built_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "corpus_versions": f"spanish_data {commit}".strip(),
        "entries": str(n_entries),
        "forms": str(n_forms),
        "source": "Wiktionary (en.wiktionary.org), CC BY-SA 4.0, via github.com/doozan/spanish_data",
    }
    con.executemany("INSERT INTO meta VALUES (?,?)", meta.items())
    con.commit()
    con.execute("VACUUM")
    con.close()

    report = {"entries": n_entries, "forms": n_forms, **dict(stats),
              "size_mb": round(out.stat().st_size / 1e6, 1), "seconds": round(time.time() - t0)}
    print(json.dumps(report, indent=2, ensure_ascii=False))
    return report


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("src", type=Path, help="clone of github.com/doozan/spanish_data")
    ap.add_argument("--out", type=Path, default=Path("dist/dictionary.db"))
    args = ap.parse_args(argv)
    build(args.src, args.out)


if __name__ == "__main__":
    main()
