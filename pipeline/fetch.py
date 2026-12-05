#!/usr/bin/env python3
"""
Download Project Gutenberg's catalog and every Spanish text in it into ../corpora/gutenberg/,
and record what was fetched in corpora/VERSIONS (saved into spanish.db's meta table).

Texts already on disk are not downloaded again (CI caches the folder between runs).

Usage:
    python fetch.py                 # everything in Spanish (~900 books, a few hundred MB)
    python fetch.py --only 2000 320 # just these ebook numbers (dev)
    python fetch.py --limit 20      # the first 20 Spanish ebooks (dev)

Exit codes: 0 = no change in the list of Spanish texts, 10 = changed (rebuild), other = error.

Set GUTENBERG_MIRROR to use a mirror that serves the same /cache/epub/ layout.
Project Gutenberg asks automated clients to go slowly; keep --delay at 1 s or more on its main site.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import io
import os
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
CORPUS = ROOT / "corpora" / "gutenberg"
VERSIONS = ROOT / "corpora" / "VERSIONS"

MIRROR = os.environ.get("GUTENBERG_MIRROR", "https://www.gutenberg.org").rstrip("/")
CATALOG_URL = f"{MIRROR}/cache/epub/feeds/pg_catalog.csv"
USER_AGENT = "spanish-reader-pipeline/1.0 (personal reading app; slow single-threaded fetch)"


def get(url: str, retries: int = 3) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    for attempt in range(retries):
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                return r.read()
        except urllib.error.HTTPError as e:
            if e.code == 404:
                raise
            err = e
        except (urllib.error.URLError, TimeoutError) as e:
            err = e
        time.sleep(5 * (attempt + 1))
    raise err


def spanish_rows(catalog_csv: str) -> list[dict]:
    """Catalog rows for texts whose languages include Spanish."""
    rows = []
    for row in csv.DictReader(io.StringIO(catalog_csv)):
        langs = {l.strip() for l in (row.get("Language") or "").split(";")}
        if row.get("Type") == "Text" and "es" in langs:
            rows.append(row)
    rows.sort(key=lambda r: int(r["Text#"]))
    return rows


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--only", nargs="*", help="ebook numbers to fetch")
    ap.add_argument("--limit", type=int, help="fetch only the first N Spanish ebooks")
    ap.add_argument("--delay", type=float, default=1.0, help="seconds between downloads")
    args = ap.parse_args(argv)

    CORPUS.mkdir(parents=True, exist_ok=True)
    print(f"Catalog: {CATALOG_URL}")
    catalog = get(CATALOG_URL).decode("utf-8")
    rows = spanish_rows(catalog)
    if args.only:
        rows = [r for r in rows if r["Text#"] in set(args.only)]
    if args.limit:
        rows = rows[: args.limit]

    # Keep only the Spanish rows: build_db.py reads its metadata from this file.
    out = io.StringIO()
    w = csv.DictWriter(out, fieldnames=list(rows[0].keys()) if rows else ["Text#"])
    w.writeheader()
    w.writerows(rows)
    (CORPUS / "catalog.csv").write_text(out.getvalue(), encoding="utf-8")

    fetched = missing = 0
    for row in rows:
        n = row["Text#"]
        dest = CORPUS / f"pg{n}.txt"
        if dest.exists() and dest.stat().st_size > 0:
            continue
        try:
            data = get(f"{MIRROR}/cache/epub/{n}/pg{n}.txt")
        except urllib.error.HTTPError as e:
            print(f"  pg{n}: HTTP {e.code}, skipped", file=sys.stderr)
            missing += 1
            continue
        dest.write_bytes(data)
        fetched += 1
        if fetched % 50 == 0:
            print(f"  {fetched} downloaded...")
        time.sleep(args.delay)
    print(f"{len(rows)} Spanish texts in the catalog, {fetched} downloaded now, {missing} unavailable.")

    # The id list decides whether the library needs a rebuild.
    ids = ",".join(r["Text#"] for r in rows)
    line = f"gutenberg {len(rows)} texts {hashlib.sha256(ids.encode()).hexdigest()[:12]} {time.strftime('%Y-%m-%d')}"
    old = VERSIONS.read_text().split() if VERSIONS.exists() else []
    VERSIONS.write_text(line + "\n")
    if old[:4] == line.split()[:4]:
        print("No change in the list of Spanish texts.")
        return 0
    print("Corpus changed:", line)
    return 10


if __name__ == "__main__":
    sys.exit(main())
