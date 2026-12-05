#!/usr/bin/env python3
"""
Write manifest.json for a compressed library, the file the app checks for updates.

Usage: python make_manifest.py dist/spanish.db dist/spanish.db.gz --url URL --out dist/manifest.json
"""
import argparse
import hashlib
import json
import sqlite3
import time
from pathlib import Path


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("db", type=Path)
    ap.add_argument("gz", type=Path)
    ap.add_argument("--url", required=True, help="public download URL of the .gz file")
    ap.add_argument("--out", type=Path, required=True)
    args = ap.parse_args(argv)

    con = sqlite3.connect(args.db)
    meta = dict(con.execute("SELECT key, value FROM meta"))
    con.close()

    manifest = {
        # Increases with every published build; the app compares it with what it has.
        "version": int(time.strftime("%Y%m%d%H%M", time.gmtime())),
        "url": args.url,
        "sha256": sha256(args.gz),
        "size": args.gz.stat().st_size,
        "db_size": args.db.stat().st_size,
        "schema_version": int(meta.get("schema_version", "1")),
        "built_at": meta.get("built_at"),
        "corpus_versions": meta.get("corpus_versions", ""),
    }
    args.out.write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    print(json.dumps(manifest, indent=2))


if __name__ == "__main__":
    main()
