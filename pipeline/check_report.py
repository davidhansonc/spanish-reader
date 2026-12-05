#!/usr/bin/env python3
"""
Compare a new build_report.json with the previous release's, and fail if the
library shrank suspiciously (a sign of a broken catalog or download or a parser bug).

Usage: python check_report.py PREVIOUS.json NEW.json [--max-drop 0.03]
Exits 0 if OK (or there is no previous report), 1 if counts dropped too far.
"""
import argparse
import json
import sys
from pathlib import Path


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("previous", type=Path)
    ap.add_argument("new", type=Path)
    ap.add_argument("--max-drop", type=float, default=0.03, help="allowed fractional drop per count")
    args = ap.parse_args(argv)

    new = json.loads(args.new.read_text(encoding="utf-8"))
    if new.get("failed"):
        print(f"{len(new['failed'])} book(s) failed to parse:")
        for f in new["failed"][:20]:
            print("  ", f)

    if not args.previous.exists():
        print("No previous report; skipping comparison.")
        return 0
    old = json.loads(args.previous.read_text(encoding="utf-8"))

    ok = True
    for key in ("authors", "works", "chapters", "paragraphs"):
        a, b = old.get(key, 0), new.get(key, 0)
        change = (b - a) / a if a else 0.0
        flag = ""
        if change < -args.max_drop:
            flag, ok = "  <-- dropped too much", False
        print(f"{key:10} {a:>9} -> {b:>9}  ({change:+.1%}){flag}")

    def keys(report):
        return {f"gutenberg:{w['pg_id']}" for w in report.get("works_list", [])}

    removed = sorted(keys(old) - keys(new))
    added = sorted(keys(new) - keys(old))
    print(f"works added: {len(added)}, removed: {len(removed)}")
    for key in removed[:50]:
        print("  removed:", key)

    # Corrections never block publishing; stale ones just need a look.
    fx = new.get("corrections") or {}
    if fx:
        print(f"corrections: {fx.get('applied', 0)} applied, {len(fx.get('built_in', []))} already upstream, "
              f"{len(fx.get('stale', []))} stale")
        for c in fx.get("stale", [])[:50]:
            print(f"  stale: {c['work_key']} {c['citation']}  {c['original']!r} ({c['reason']})")

    if not ok:
        print("Library shrank by more than the allowed amount; not publishing.")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
