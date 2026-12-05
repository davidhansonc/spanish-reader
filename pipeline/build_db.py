#!/usr/bin/env python3
"""
Build spanish.db (SQLite) from the Project Gutenberg Spanish texts fetched by fetch.py.

Table of contents in the app: Author -> Work -> Chapter -> paragraphs.
Every key the app saves is stable across rebuilds: work key "source:id" (e.g. gutenberg:2000),
chapter ref (its position in the work, "1", "2", ...; NULL for a one-chapter work),
and paragraph number n within the chapter.

Usage:
    python build_db.py                      # full build -> ../app/src/main/assets/spanish.db
    python build_db.py --out spanish.db
    python build_db.py --only 2000 320      # just these ebook numbers (dev)
    python build_db.py --fts                # also build a full-text search index
    python build_db.py --corpus DIR         # read catalog.csv + pg*.txt from DIR (tests)

Text fixes in corrections.json (exported from the app's Text corrections screen,
merged with corrections_tool.py) are applied to paragraph text as it is written.
"""
from __future__ import annotations

import argparse
import csv
import json
import re
import sqlite3
import sys
import time
import unicodedata
from pathlib import Path

import yaml

from corrections_tool import CorrectionIndex
from parse_text import parse_file

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
DEFAULT_CORPUS = ROOT / "corpora" / "gutenberg"
SOURCE = "gutenberg"
SCHEMA_VERSION = 1      # bump when the app can no longer read the new layout (BuildConfig.SUPPORTED_SCHEMA)

SCHEMA = """
PRAGMA foreign_keys = ON;
CREATE TABLE meta       (key TEXT PRIMARY KEY, value TEXT);
CREATE TABLE authors    (id INTEGER PRIMARY KEY, key TEXT UNIQUE NOT NULL, name TEXT NOT NULL,
                         birth_year INTEGER, death_year INTEGER, sort_key TEXT NOT NULL);
CREATE TABLE works      (id INTEGER PRIMARY KEY, author_id INTEGER NOT NULL REFERENCES authors(id),
                         key TEXT UNIQUE NOT NULL, title TEXT NOT NULL, source TEXT NOT NULL,
                         form TEXT NOT NULL, issued TEXT, sort_key TEXT NOT NULL);
CREATE TABLE chapters   (id INTEGER PRIMARY KEY, work_id INTEGER NOT NULL REFERENCES works(id),
                         ref TEXT, label TEXT NOT NULL, ord INTEGER NOT NULL);
CREATE TABLE paragraphs (id INTEGER PRIMARY KEY, chapter_id INTEGER NOT NULL REFERENCES chapters(id),
                         n INTEGER NOT NULL, text TEXT NOT NULL);
CREATE INDEX works_author ON works(author_id, sort_key);
CREATE INDEX chapters_work ON chapters(work_id, ord);
CREATE INDEX paragraphs_chapter ON paragraphs(chapter_id, n);
"""

ROLE = re.compile(r"\s*\[([^\]]+)\]\s*$")
YEARS = re.compile(r",\s*(?:(\d{3,4})\??(?: BCE)?)?\s*-\s*(?:(\d{3,4})\??)?\s*$")


def fold(s: str) -> str:
    s = unicodedata.normalize("NFD", s or "")
    return "".join(c for c in s if not unicodedata.combining(c)).lower()


def sort_key(s: str) -> str:
    return re.sub(r"^(el |la |los |las |un |una |lo )", "", fold(s).strip(" ¡¿\"'«"))


def slug(s: str) -> str:
    return re.sub(r"[^a-z0-9]+", "-", fold(s)).strip("-") or "anonimo"


def parse_author(field: str) -> dict:
    """First creator from the catalog's Authors field.

    "Cervantes Saavedra, Miguel de, 1547-1616; Ormsby, John, 1829-1895 [Translator]"
    -> name "Miguel de Cervantes Saavedra", sort "Cervantes Saavedra, Miguel de", 1547, 1616.
    Authors win over editors, translators, illustrators.
    """
    people = [p.strip() for p in (field or "").split(";") if p.strip()]
    people.sort(key=lambda p: 0 if not ROLE.search(p) else 1 if "Editor" in p else 2)
    raw = ROLE.sub("", people[0]) if people else ""
    m = YEARS.search(raw)
    birth = death = None
    if m:
        birth = int(m.group(1)) if m.group(1) else None
        death = int(m.group(2)) if m.group(2) else None
        raw = raw[: m.start()]
    raw = raw.strip(" ,")
    if not raw or raw.lower() in ("anonymous", "various", "unknown"):
        raw = {"various": "Varios"}.get(raw.lower(), "Anónimo")
    parts = [p.strip() for p in raw.split(",", 1)]
    display = f"{parts[1]} {parts[0]}" if len(parts) == 2 and parts[1] else raw
    display = re.sub(r"\s*\([^)]*\)", "", display).strip()    # "(Benito Pérez)" expansions
    return {"name": display, "sort": raw, "birth": birth, "death": death}


def clean_title(t: str) -> str:
    """The catalog puts a subtitle on its own line: "Title\nSubtitle" -> "Title: Subtitle"."""
    lines = [" ".join(l.split()) for l in (t or "").splitlines()]
    return ": ".join(l for l in lines if l).rstrip(" .")


def load_overrides() -> dict:
    p = HERE / "overrides.yaml"
    data = (yaml.safe_load(p.read_text(encoding="utf-8")) if p.exists() else None) or {}
    data["authors"] = data.get("authors") or {}
    data["works"] = {str(k): v for k, v in (data.get("works") or {}).items()}
    data["exclude_works"] = {str(x) for x in data.get("exclude_works") or []}
    return data


def build(out: Path, corpus: Path, only: set[str] | None, fts: bool) -> dict:
    ov = load_overrides()
    fixes = CorrectionIndex.load(HERE / "corrections.json")
    t0 = time.time()

    catalog = corpus / "catalog.csv"
    if not catalog.exists():
        sys.exit(f"missing {catalog}: run fetch.py first")
    rows = list(csv.DictReader(catalog.open(encoding="utf-8")))

    if out.exists():
        out.unlink()
    out.parent.mkdir(parents=True, exist_ok=True)
    db = sqlite3.connect(out)
    db.executescript(SCHEMA)

    stats = {"authors": 0, "works": 0, "chapters": 0, "paragraphs": 0, "failed": [], "work_keys": []}
    author_ids: dict[str, int] = {}

    for row in rows:
        n = row["Text#"]
        if (only and n not in only) or n in ov["exclude_works"]:
            continue
        path = corpus / f"pg{n}.txt"
        if not path.exists():
            stats["failed"].append(f"pg{n}: not downloaded")
            continue
        w_ov = ov["works"].get(n, {})
        title = w_ov.get("title") or clean_title(row.get("Title", "")) or f"Gutenberg {n}"
        try:
            parsed = parse_file(path, title)
        except (OSError, ValueError) as e:
            stats["failed"].append(f"pg{n}: {e}")
            continue
        if not parsed.chapters:
            stats["failed"].append(f"pg{n}: no text")
            continue

        a = parse_author(row.get("Authors", ""))
        a_key = slug(a["sort"])
        a.update(ov["authors"].get(a_key, {}))
        if a_key not in author_ids:
            cur = db.execute(
                "INSERT INTO authors(key, name, birth_year, death_year, sort_key) VALUES (?,?,?,?,?)",
                (a_key, a["name"], a["birth"], a["death"], sort_key(a["sort"])))
            author_ids[a_key] = cur.lastrowid
            stats["authors"] += 1

        subjects = (row.get("Subjects") or "").lower()
        form = w_ov.get("form") or ("drama" if "drama" in subjects or "teatro" in subjects else parsed.form)
        key = f"{SOURCE}:{n}"
        cur = db.execute(
            "INSERT INTO works(author_id, key, title, source, form, issued, sort_key) VALUES (?,?,?,?,?,?,?)",
            (author_ids[a_key], key, title, SOURCE, form, row.get("Issued"), sort_key(title)))
        work_id = cur.lastrowid
        stats["works"] += 1
        stats["work_keys"].append(key)

        single = len(parsed.chapters) == 1
        rows_out = []
        for ord_, ch in enumerate(parsed.chapters):
            ref = None if single else str(ord_ + 1)
            cur = db.execute("INSERT INTO chapters(work_id, ref, label, ord) VALUES (?,?,?,?)",
                             (work_id, ref, title if single else ch.label, ord_))
            ch_id = cur.lastrowid
            for k, text in enumerate(ch.paragraphs, start=1):
                rows_out.append((ch_id, k, fixes.apply(key, ref, k, text)))
        db.executemany("INSERT INTO paragraphs(chapter_id, n, text) VALUES (?,?,?)", rows_out)
        stats["chapters"] += len(parsed.chapters)
        stats["paragraphs"] += len(rows_out)

    if fts:
        db.executescript("""
            CREATE VIRTUAL TABLE paragraphs_fts USING fts5(text, content='paragraphs', content_rowid='id',
                                                           tokenize='unicode61 remove_diacritics 2');
            INSERT INTO paragraphs_fts(paragraphs_fts) VALUES ('rebuild');
        """)

    versions_file = corpus.parent / "VERSIONS"
    meta = {
        "built_at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "schema_version": str(SCHEMA_VERSION),
        "corpus_versions": versions_file.read_text().strip() if versions_file.exists() else "",
    }
    db.executemany("INSERT INTO meta VALUES (?,?)", meta.items())
    db.commit()
    db.execute("VACUUM")
    db.close()

    stats["corrections"] = fixes.report(built_works=set(stats["work_keys"]))
    stats["seconds"] = round(time.time() - t0, 1)
    stats["size_mb"] = round(out.stat().st_size / 1e6, 1)
    return stats


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", type=Path, default=ROOT / "app" / "src" / "main" / "assets" / "spanish.db")
    ap.add_argument("--corpus", type=Path, default=DEFAULT_CORPUS)
    ap.add_argument("--only", nargs="*", help="Gutenberg ebook numbers to include (e.g. 2000)")
    ap.add_argument("--fts", action="store_true", help="build FTS5 search index")
    ap.add_argument("--report", type=Path, default=HERE / "build_report.json")
    args = ap.parse_args(argv)

    stats = build(args.out, args.corpus, set(args.only) if args.only else None, args.fts)
    args.report.write_text(json.dumps(stats, ensure_ascii=False, indent=2), encoding="utf-8")
    failed = stats.pop("failed")
    stats.pop("work_keys")
    fx = stats.pop("corrections")
    print(json.dumps(stats))
    print(f"corrections: {fx['applied']} applied, {len(fx['built_in'])} already upstream, "
          f"{len(fx['stale'])} stale", file=sys.stderr)
    print(f"{len(failed)} text(s) failed; see {args.report.name}", file=sys.stderr)


if __name__ == "__main__":
    main()
