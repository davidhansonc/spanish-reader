#!/usr/bin/env python3
"""
Text corrections: fixes found while reading, exported from the app
(Settings -> Text corrections -> Export) and kept in pipeline/corrections.json.
build_db.py applies them to paragraph text, so the published spanish.db includes them.

Usage:
    python corrections_tool.py merge ~/Downloads/corrections.json   # add an app export
    python corrections_tool.py list                                 # what's in the file
    python corrections_tool.py issues                               # Markdown for reporting errata upstream

A correction is anchored by work key (e.g. gutenberg:2000) + chapter ref + paragraph number,
then by its original string and which occurrence of it in that paragraph. Same
logic as Patcher in the app (data/Corrections.kt); keep the two in step.
"""
from __future__ import annotations

import argparse
import json
import sys
import unicodedata
from collections import defaultdict
from pathlib import Path

HERE = Path(__file__).resolve().parent
DEFAULT_FILE = HERE / "corrections.json"

# Where to report errors in each source.
UPSTREAM = {
    "gutenberg": "errata@pglaf.org (see gutenberg.org/help/errata.html)",
}


def nfc(s: str) -> str:
    return unicodedata.normalize("NFC", s)


def citation(c: dict) -> str:
    return " ".join(x for x in (c.get("chapter_ref"), f"¶{c['n']}") if x)


def flat(text: str) -> str:
    """Line breaks (verse lines, speaker changes) count as spaces when matching; same length, so offsets hold."""
    return text.replace("\n", " ")


def keep_breaks(region: str, corrected: str) -> str:
    """If the replaced text spanned line breaks, put "\n" back at the same word gaps in the correction."""
    if "\n" not in region:
        return corrected
    gaps = [i for i, ch in enumerate(region) if ch in " \n"]
    spaces = [i for i, ch in enumerate(corrected) if ch == " "]
    out = list(corrected)
    for n, i in enumerate(gaps):
        if region[i] == "\n" and n < len(spaces):
            out[spaces[n]] = "\n"
    return "".join(out)


def occurrences(text: str, needle: str) -> list[int]:
    text = flat(text)
    out, i = [], text.find(needle) if needle else -1
    while i >= 0:
        out.append(i)
        i = text.find(needle, i + len(needle))
    return out


def apply_to_paragraph(text: str, cs: list[dict]) -> tuple[str, dict[str, str]]:
    """Apply corrections for one paragraph. Returns (new_text, {id: applied|built_in|stale})."""
    states: dict[str, str] = {}
    located: list[tuple[int, int, dict]] = []
    for c in sorted(cs, key=lambda c: c.get("created_at", 0)):
        hits = occurrences(text, c["original"])
        occ = c.get("occurrence", 0)
        if occ >= len(hits):
            states[c["id"]] = "built_in" if c["corrected"] and c["corrected"] in flat(text) else "stale"
            continue
        start, end = hits[occ], hits[occ] + len(c["original"])
        if any(s < end and start < e for s, e, _ in located):
            states[c["id"]] = "stale"
            continue
        located.append((start, end, c))
        states[c["id"]] = "applied"
    out, cursor = [], 0
    for start, end, c in sorted(located, key=lambda t: t[0]):
        out.append(text[cursor:start])
        out.append(keep_breaks(text[start:end], c["corrected"]))
        cursor = end
    out.append(text[cursor:])
    return "".join(out), states


def read_file(path: Path) -> list[dict]:
    if not path.exists():
        return []
    data = json.loads(path.read_text(encoding="utf-8"))
    items = data.get("corrections", []) if isinstance(data, dict) else data
    for c in items:
        c["original"] = nfc(c["original"])
        c["corrected"] = nfc(c["corrected"])
        c.setdefault("occurrence", 0)
        c.setdefault("chapter_ref", None)
    return items


def write_file(path: Path, items: list[dict]) -> None:
    items = sorted(items, key=lambda c: (c["work_key"], c.get("chapter_ref") or "", c["n"], c.get("created_at", 0)))
    path.write_text(
        json.dumps({"format": 1, "corrections": items}, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )


class CorrectionIndex:
    """Corrections looked up by paragraph, for build_db.py."""

    def __init__(self, items: list[dict]):
        self.items = items
        self.by_paragraph: dict[tuple, list[dict]] = defaultdict(list)
        for c in items:
            self.by_paragraph[(c["work_key"], c.get("chapter_ref"), c["n"])].append(c)
        self.states: dict[str, str] = {}

    @classmethod
    def load(cls, path: Path) -> "CorrectionIndex":
        return cls(read_file(path))

    def apply(self, work_key: str, chapter_ref: str | None, n: int, text: str) -> str:
        cs = self.by_paragraph.get((work_key, chapter_ref, n))
        if not cs:
            return text
        new, states = apply_to_paragraph(text, cs)
        self.states.update(states)
        return new

    def report(self, built_works: set[str]) -> dict:
        """Summary for build_report.json. Corrections for works not in this build are ignored."""
        stale, built_in, applied = [], [], 0
        for c in self.items:
            if c["work_key"] not in built_works:
                continue
            st = self.states.get(c["id"])
            brief = {"id": c["id"], "work_key": c["work_key"], "citation": citation(c),
                     "original": c["original"], "corrected": c["corrected"]}
            if st == "applied":
                applied += 1
            elif st == "built_in":
                built_in.append(brief)
            else:
                stale.append({**brief, "reason": "paragraph not found" if st is None else "text changed"})
        return {"total": len(self.items), "applied": applied, "built_in": built_in, "stale": stale}


# ---------------------------------------------------------------- CLI

def cmd_merge(args) -> int:
    current = read_file(args.file)
    by_id = {c["id"]: c for c in current}
    added = updated = 0
    for src in args.exports:
        for c in read_file(Path(src).expanduser()):
            if c["id"] not in by_id:
                added += 1
            elif by_id[c["id"]] != c:
                updated += 1
            by_id[c["id"]] = c
    write_file(args.file, list(by_id.values()))
    print(f"{args.file.name}: {added} added, {updated} updated, {len(by_id)} total")
    return 0


def cmd_list(args) -> int:
    for c in read_file(args.file):
        note = f"  # {c['note']}" if c.get("note") else ""
        print(f"{c['kind']:<10} {c['work_key']} {citation(c):<12} {c['original']} -> {c['corrected']}{note}")
    return 0


def cmd_issues(args) -> int:
    """One Markdown section per work, ready to paste into an upstream GitHub issue."""
    # Skip anything the last build found already fixed upstream.
    report = HERE / "build_report.json"
    fixed = set()
    if report.exists():
        fx = json.loads(report.read_text(encoding="utf-8")).get("corrections") or {}
        fixed = {c["id"] for c in fx.get("built_in", [])}
    items = [c for c in read_file(args.file)
             if c.get("kind") != "reading" and c["id"] not in fixed
             and (not args.source or c.get("source") == args.source)]
    by_work: dict[str, list[dict]] = defaultdict(list)
    for c in items:
        by_work[c["work_key"]].append(c)
    for key, cs in sorted(by_work.items()):
        src = cs[0].get("source", "")
        print(f"## {key}  {cs[0].get('label', '')}  ({UPSTREAM.get(src, src)})\n")
        print("Typos found while reading:\n")
        print("| Where | Reads | Should read | Note |")
        print("|---|---|---|---|")
        for c in sorted(cs, key=lambda c: (int(c.get("chapter_ref") or 0), c["n"])):
            print(f"| {citation(c)} | {c['original']} | {c['corrected'] or '(delete)'} | {c.get('note') or ''} |")
        print()
    if not items:
        print("No corrections to report (reading-kind corrections are left out).", file=sys.stderr)
    return 0


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--file", type=Path, default=DEFAULT_FILE, help="corrections file (default: %(default)s)")
    sub = ap.add_subparsers(dest="cmd", required=True)
    m = sub.add_parser("merge", help="merge app exports into the corrections file")
    m.add_argument("exports", nargs="+")
    m.set_defaults(func=cmd_merge)
    sub.add_parser("list", help="print all corrections").set_defaults(func=cmd_list)
    i = sub.add_parser("issues", help="Markdown tables for upstream issues")
    i.add_argument("--source", choices=sorted(UPSTREAM))
    i.set_defaults(func=cmd_issues)
    args = ap.parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
