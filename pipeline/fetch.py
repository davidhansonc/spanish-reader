#!/usr/bin/env python3
"""
Download Project Gutenberg's Spanish books into ../corpora/gutenberg.

For each book this keeps two files, the same ones gutenberg.org serves under
/cache/epub/<N>/:
    corpora/gutenberg/<N>/pg<N>.rdf           metadata (title, authors, subjects...)
    corpora/gutenberg/<N>/pg<N>-images.html   the text, as HTML (chapters + paragraphs)

Usage:
    python fetch.py                        # catalog + every Spanish text not yet downloaded
    python fetch.py --ids 2000 320 17340   # just these books (dev)
    python fetch.py --refresh              # download again even if present
    python fetch.py --from-gitenberg DIR   # offline: copy GITenberg clones (DIR/*_<N>/) instead

Gutenberg asks robots to go slowly: one request at a time, with a pause
(--delay, default 2 s). --mirror points at another gutenberg.org mirror.

Exit codes (like greek-reader's fetch.sh): 0 = nothing new, 10 = new or
refreshed books (rebuild), other = error.
"""
from __future__ import annotations

import argparse
import csv
import io
import shutil
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent
CACHE = ROOT / "corpora" / "gutenberg"
DEFAULT_MIRROR = "https://www.gutenberg.org"
USER_AGENT = "spanish-reader-pipeline/1.0 (+https://www.gutenberg.org/policy/robot_access.html)"


def get(url: str, tries: int = 4) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    for n in range(tries):
        try:
            with urllib.request.urlopen(req, timeout=60) as r:
                return r.read()
        except urllib.error.HTTPError as e:
            if e.code == 404:
                raise
            err = e
        except (urllib.error.URLError, TimeoutError) as e:
            err = e
        time.sleep(2 ** (n + 1))
    raise err


def spanish_ids(catalog_csv: bytes) -> list[int]:
    """Texts in Spanish, alone or with another language ('es; en': often readers for learners,
    which build_db.py keeps; it skips other bilingual books)."""
    rows = csv.DictReader(io.StringIO(catalog_csv.decode("utf-8")))
    return sorted(int(r["Text#"]) for r in rows
                  if r["Type"] == "Text" and "es" in {l.strip() for l in r["Language"].split(";")})


def book_dir(n: int) -> Path:
    return CACHE / str(n)


def have(n: int) -> bool:
    d = book_dir(n)
    return (d / f"pg{n}.rdf").exists() and any(d.glob(f"pg{n}*.htm*"))


def fetch_book(n: int, mirror: str, delay: float) -> bool:
    d = book_dir(n)
    d.mkdir(parents=True, exist_ok=True)
    base = f"{mirror}/cache/epub/{n}"
    files = [(f"pg{n}.rdf", [f"{base}/pg{n}.rdf"]),
             (f"pg{n}-images.html", [f"{base}/pg{n}-images.html", f"{base}/pg{n}.html"])]
    for name, urls in files:
        for url in urls:
            try:
                data = get(url)
            except urllib.error.HTTPError as e:
                if e.code == 404:
                    continue
                raise
            finally:
                time.sleep(delay)
            tmp = d / (name + ".part")
            tmp.write_bytes(data)
            tmp.replace(d / name)
            break
        else:
            print(f"  {n}: no {name} on the server", file=sys.stderr)
            return False
    return True


def from_gitenberg(src: Path, only: set[int] | None) -> list[int]:
    """Copy GITenberg clones (Title_<N>/pg<N>.rdf, <N>-h/<N>-h.htm) into the cache."""
    done = []
    for repo in sorted(p for p in src.iterdir() if p.is_dir()):
        try:
            n = int(repo.name.rsplit("_", 1)[1])
        except (IndexError, ValueError):
            continue
        if only and n not in only:
            continue
        rdf, html = repo / f"pg{n}.rdf", repo / f"{n}-h" / f"{n}-h.htm"
        if not (rdf.exists() and html.exists()):
            print(f"  skip {repo.name}: no rdf/html", file=sys.stderr)
            continue
        d = book_dir(n)
        d.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(rdf, d / f"pg{n}.rdf")
        shutil.copyfile(html, d / f"pg{n}-images.html")
        done.append(n)
    return done


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--ids", nargs="*", type=int, help="only these Gutenberg ebook numbers")
    ap.add_argument("--refresh", action="store_true", help="download again books already present")
    ap.add_argument("--mirror", default=DEFAULT_MIRROR)
    ap.add_argument("--delay", type=float, default=2.0, help="seconds between requests")
    ap.add_argument("--from-gitenberg", type=Path, metavar="DIR")
    args = ap.parse_args(argv)
    CACHE.mkdir(parents=True, exist_ok=True)

    if args.from_gitenberg:
        got = from_gitenberg(args.from_gitenberg, set(args.ids) if args.ids else None)
        print(f"copied {len(got)} book(s): {got}")
        return 10 if got else 0

    if args.ids:
        ids = args.ids
    else:
        cat = get(f"{args.mirror}/cache/epub/feeds/pg_catalog.csv")
        (CACHE / "pg_catalog.csv").write_bytes(cat)
        ids = spanish_ids(cat)
        print(f"catalog: {len(ids)} Spanish texts")

    todo = [n for n in ids if args.refresh or not have(n)]
    print(f"{len(todo)} to download")
    got, missing = [], []
    for i, n in enumerate(todo, 1):
        print(f"[{i}/{len(todo)}] {n}", flush=True)
        (got if fetch_book(n, args.mirror, args.delay) else missing).append(n)
    (CACHE / "VERSIONS").write_text(
        f"gutenberg {time.strftime('%Y-%m-%d', time.gmtime())} {sum(have(n) for n in ids)} books\n")
    if missing:
        print(f"{len(missing)} without HTML: {missing}", file=sys.stderr)
    return 10 if got else 0


if __name__ == "__main__":
    sys.exit(main())
