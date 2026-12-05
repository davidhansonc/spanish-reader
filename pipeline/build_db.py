#!/usr/bin/env python3
"""
Build spanish.db (SQLite) from the Project Gutenberg books fetch.py downloaded.

Table of contents in the app: Author -> Work -> Chapter -> paragraphs.
A chapter may carry a part ("Segunda parte ..."), so the app can group them.

Usage:
    python build_db.py                         # full build -> ../app/src/main/assets/spanish.db
    python build_db.py --out spanish.db
    python build_db.py --only 2000 320 17340   # just these Gutenberg books (dev)
    python build_db.py --fts                   # also build a full-text search index

Saved positions in the app should be keyed by works.pg_id + chapters.ref +
paragraphs.n: row ids change with every build. The app writes the work key as
"gutenberg:<pg_id>".

Text fixes in corrections.json (exported from the app's Text corrections screen,
merged with corrections_tool.py) are applied to paragraph text as it is written.
"""
from __future__ import annotations

import argparse
import json
import re
import sqlite3
import sys
import time
import unicodedata
from pathlib import Path

import yaml
from lxml import etree

from corrections_tool import CorrectionIndex
from parse_html import Meta, ParseError, parse_file, parse_rdf

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
CACHE = ROOT / "corpora" / "gutenberg"
SCHEMA_VERSION = "1"
MIN_CHARS = 2000        # skip "books" shorter than this (fragments, single poems' front matter)

SCHEMA = """
PRAGMA foreign_keys = ON;
CREATE TABLE meta       (key TEXT PRIMARY KEY, value TEXT);
CREATE TABLE authors    (id INTEGER PRIMARY KEY, pg_agent TEXT UNIQUE NOT NULL,
                         name TEXT NOT NULL,           -- display: "Benito Pérez Galdós"
                         name_inverted TEXT NOT NULL,  -- Gutenberg's: "Pérez Galdós, Benito"
                         birth INTEGER, death INTEGER, sort_key TEXT NOT NULL);
CREATE TABLE works      (id INTEGER PRIMARY KEY, author_id INTEGER NOT NULL REFERENCES authors(id),
                         pg_id INTEGER UNIQUE NOT NULL, title TEXT NOT NULL, subtitle TEXT,
                         other_authors TEXT, subjects TEXT, issued TEXT,
                         heading_mode TEXT NOT NULL, chars INTEGER NOT NULL,
                         collection TEXT NOT NULL,     -- "library" (literature) | "learners"
                         sort_key TEXT NOT NULL);
CREATE TABLE chapters   (id INTEGER PRIMARY KEY, work_id INTEGER NOT NULL REFERENCES works(id),
                         ref TEXT NOT NULL, part TEXT, label TEXT NOT NULL, title TEXT,
                         ord INTEGER NOT NULL);
-- kind: p = prose, v = verse (lines separated by "\\n"), h = subheading inside a chapter
CREATE TABLE paragraphs (id INTEGER PRIMARY KEY, chapter_id INTEGER NOT NULL REFERENCES chapters(id),
                         n INTEGER NOT NULL, kind TEXT NOT NULL, text TEXT NOT NULL);
CREATE INDEX works_author   ON works(author_id, sort_key);
CREATE INDEX works_collection ON works(collection, sort_key);
CREATE INDEX chapters_work  ON chapters(work_id, ord);
CREATE INDEX paragraphs_ch  ON paragraphs(chapter_id, n);
"""

ANON = {"anonymous", "unknown", "anónimo", "anonimo", "various"}


def sort_key(s: str) -> str:
    s = unicodedata.normalize("NFD", s or "")
    s = "".join(c for c in s if not unicodedata.combining(c))
    return re.sub(r"^(el|la|los|las|lo|un|una|the)\s+", "", s.lower().strip(" ¡¿\"«'")).strip()


def display_name(inverted: str) -> str:
    """'Pérez Galdós, Benito' -> 'Benito Pérez Galdós'; 'Cervantes Saavedra, Miguel de' ->
    'Miguel de Cervantes Saavedra'. Parenthesised full names are dropped."""
    n = re.sub(r"\s*\(.*?\)", "", inverted).strip()
    if n.lower() in ANON:
        return "Anónimo"
    if n.count(",") == 1:
        last, first = (x.strip() for x in n.split(","))
        return f"{first} {last}"
    return n


# Only works first written in Spanish (David, 2026-12-05). Gutenberg's "es" books also
# hold translations (Homer, Dante, Dostoyevsky...) and annotated readers for English
# speakers. These rules catch most; overrides.yaml can exclude or keep a book by hand.
OTHER_LIT = (r"english|american|british|french|german|italian|russian|latin|greek|classical|"
             r"portuguese|brazilian|catalan|galician|basque|arabic|hebrew|persian|sanskrit|"
             r"chinese|japanese|danish|norwegian|swedish|dutch|flemish|polish|czech|hungarian|"
             r"scandinavian|irish|scottish|provençal|provencal")
TRANSLATED_SUBJECT = re.compile(
    rf"translations? into spanish|^({OTHER_LIT}) (fiction|poetry|drama|literature|prose|essays|wit|"
    rf"letters|short stories)|^(epic|classical|didactic|narrative|lyric) poetry, ({OTHER_LIT})\b|"
    rf", ({OTHER_LIT})( --|$)", re.I)
# Books for Spanish learners (David, 2026-12-05) go in their own collection, "learners":
# graded readers and school editions with English notes and vocabulary. Many are
# tagged Spanish + English, so for these the language rule is "includes es".
READER_SUBJECT = re.compile(r"spanish language -- (readers|textbooks|grammar|composition|"
                            r"conversation|study and teaching)", re.I)
READER_TITLE = re.compile(r"\breader\b|with (introduction, )?(notes|exercises|vocabulary)|"
                          r"notes and vocabulary|for (the use of )?(schools|students|beginners)", re.I)


def is_learner_book(meta: Meta) -> bool:
    text = " ".join(filter(None, [meta.title, meta.subtitle]))
    return any(READER_SUBJECT.search(s) for s in meta.subjects) or bool(READER_TITLE.search(text))


def not_original(meta: Meta) -> str | None:
    """Why a book is not an original Spanish work, or None if it looks like one."""
    if any(a.role == "trl" for a in meta.authors):
        return "has a translator"
    for s in meta.subjects:
        if TRANSLATED_SUBJECT.search(s):
            return f"subject: {s}"
    old = [a for a in meta.authors if a.role == "creator" and a.death is not None and a.death < 1100]
    if old:                                  # Homer, Aesop, Ovid...: before written Castilian
        return f"author died {old[0].death}"
    return None


def load_overrides() -> dict:
    p = HERE / "overrides.yaml"
    data = (yaml.safe_load(p.read_text(encoding="utf-8")) if p.exists() else None) or {}
    data["authors"] = {str(k): v for k, v in (data.get("authors") or {}).items()}
    data["works"] = {int(k): v for k, v in (data.get("works") or {}).items()}
    data["exclude_authors"] = {str(x) for x in data.get("exclude_authors") or []}
    data["exclude_works"] = {int(x) for x in data.get("exclude_works") or []}
    data["keep_works"] = {int(x) for x in data.get("keep_works") or []}
    data["learners"] = {int(x) for x in data.get("learners") or []}
    data["library"] = {int(x) for x in data.get("library") or []}
    return data


def books(only: set[int] | None):
    for d in sorted((p for p in CACHE.iterdir() if p.is_dir() and p.name.isdigit()),
                    key=lambda p: int(p.name)):
        n = int(d.name)
        if only and n not in only:
            continue
        rdf = d / f"pg{n}.rdf"
        htmls = sorted(d.glob(f"pg{n}*.htm*"))
        if rdf.exists() and htmls:
            yield n, rdf, htmls[0]


def build(out: Path, only: set[int] | None, fts: bool) -> dict:
    ov = load_overrides()
    fixes = CorrectionIndex.load(HERE / "corrections.json")
    t0 = time.time()
    if not CACHE.is_dir():
        sys.exit(f"missing {CACHE} (run fetch.py)")
    if out.exists():
        out.unlink()
    out.parent.mkdir(parents=True, exist_ok=True)
    db = sqlite3.connect(out)
    db.executescript(SCHEMA)

    stats = {"authors": 0, "works": 0, "chapters": 0, "paragraphs": 0,
             "skipped": [], "not_original": [], "failed": [], "works_list": []}
    author_ids: dict[str, int] = {}

    for n, rdf, html_path in books(only):
        if n in ov["exclude_works"]:
            continue
        try:
            meta: Meta = parse_rdf(rdf)
        except (ParseError, etree.XMLSyntaxError, OSError) as e:
            stats["failed"].append(f"{n}: rdf: {e}")
            continue
        learners = n in ov["learners"] or (n not in ov["library"] and is_learner_book(meta))
        if "es" not in meta.languages or (meta.languages != ["es"] and not learners):
            stats["skipped"].append(f"{n}: language {meta.languages}")
            continue
        # Learner books are kept even when adapted or translated; literature must be original.
        why = None if learners or n in ov["keep_works"] else not_original(meta)
        if why:
            stats["not_original"].append(f"{n} {meta.title}: {why}")
            continue
        w_ov = ov["works"].get(n, {})
        title = w_ov.get("title", meta.title)
        try:
            book = parse_file(html_path, title)
        except (ParseError, etree.ParserError, OSError) as e:
            stats["failed"].append(f"{n}: {e}")
            continue
        if book.chars < MIN_CHARS:
            stats["skipped"].append(f"{n}: only {book.chars} chars")
            continue

        creators = [a for a in meta.authors if a.role == "creator"] or meta.authors
        main = creators[0] if creators else None
        key = main.pg_agent if main else "anon"
        if key in ov["exclude_authors"]:
            continue
        if key not in author_ids:
            inv = main.name if main else "Anónimo"
            a_ov = ov["authors"].get(key, {})
            name = a_ov.get("name", display_name(inv))
            cur = db.execute(
                "INSERT INTO authors(pg_agent, name, name_inverted, birth, death, sort_key)"
                " VALUES (?,?,?,?,?,?)",
                (key, name, inv, main.birth if main else None, main.death if main else None,
                 sort_key(a_ov.get("sort", inv))))
            author_ids[key] = cur.lastrowid
            stats["authors"] += 1

        others = [f"{display_name(a.name)} ({a.role})" if a.role != "creator" else display_name(a.name)
                  for a in meta.authors if a is not main]
        cur = db.execute(
            "INSERT INTO works(author_id, pg_id, title, subtitle, other_authors, subjects, issued,"
            " heading_mode, chars, collection, sort_key) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
            (author_ids[key], n, title, w_ov.get("subtitle", meta.subtitle),
             "; ".join(others) or None, "; ".join(meta.subjects) or None, meta.issued,
             book.heading_mode, book.chars, "learners" if learners else "library", sort_key(title)))
        work_id = cur.lastrowid
        stats["works"] += 1
        stats["works_list"].append({"pg_id": n, "title": title, "chapters": len(book.chapters),
                                    "collection": "learners" if learners else "library",
                                    "mode": book.heading_mode, "chars": book.chars})

        rows = []
        for k, ch in enumerate(book.chapters):
            cur = db.execute(
                "INSERT INTO chapters(work_id, ref, part, label, title, ord) VALUES (?,?,?,?,?,?)",
                (work_id, str(k + 1), ch.part, ch.label, ch.title, k))
            rows += [(cur.lastrowid, i + 1, p.kind, fixes.apply(f"gutenberg:{n}", str(k + 1), i + 1, p.text))
                     for i, p in enumerate(ch.paras)]
        db.executemany("INSERT INTO paragraphs(chapter_id, n, kind, text) VALUES (?,?,?,?)", rows)
        stats["chapters"] += len(book.chapters)
        stats["paragraphs"] += len(rows)

    if fts:
        db.executescript("""
            CREATE VIRTUAL TABLE paragraphs_fts USING fts5(text, content='paragraphs', content_rowid='id',
                                                           tokenize='unicode61 remove_diacritics 2');
            INSERT INTO paragraphs_fts(paragraphs_fts) VALUES ('rebuild');
        """)

    versions_file = CACHE / "VERSIONS"
    meta_rows = {
        "built_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "schema_version": SCHEMA_VERSION,
        "corpus_versions": versions_file.read_text().strip() if versions_file.exists() else "",
    }
    db.executemany("INSERT INTO meta VALUES (?,?)", meta_rows.items())
    db.commit()
    db.execute("VACUUM")
    db.close()

    stats["corrections"] = fixes.report(built_works={f"gutenberg:{w['pg_id']}" for w in stats["works_list"]})
    stats["seconds"] = round(time.time() - t0, 1)
    stats["size_mb"] = round(out.stat().st_size / 1e6, 1)
    return stats


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", type=Path, default=ROOT / "app" / "src" / "main" / "assets" / "spanish.db")
    ap.add_argument("--only", nargs="*", type=int, help="Gutenberg ebook numbers to include")
    ap.add_argument("--fts", action="store_true", help="build FTS5 search index")
    ap.add_argument("--report", type=Path, default=HERE / "build_report.json")
    args = ap.parse_args(argv)

    stats = build(args.out, set(args.only) if args.only else None, args.fts)
    args.report.write_text(json.dumps(stats, ensure_ascii=False, indent=2), encoding="utf-8")
    failed, skipped = stats.pop("failed"), stats.pop("skipped")
    print(f"{len(stats.pop('not_original'))} translation(s) left out; see {args.report.name}",
          file=sys.stderr)
    stats.pop("works_list")
    fx = stats.pop("corrections")
    print(json.dumps(stats))
    print(f"corrections: {fx['applied']} applied, {len(fx['built_in'])} already upstream, "
          f"{len(fx['stale'])} stale", file=sys.stderr)
    print(f"{len(failed)} book(s) failed, {len(skipped)} skipped; see {args.report.name}", file=sys.stderr)


if __name__ == "__main__":
    main()
