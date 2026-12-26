#!/usr/bin/env python3
"""
Download the sources of the Reference section's extra dictionaries and thesauruses
into ../corpora/reference (skips files already there).

The versions are pinned, so a rebuild gives the same data:
  wikcionario.xml.bz2   Wikcionario (es.wiktionary.org) dump of 2022-05-01, from the Internet Archive
  drae1899.txt.gz       Real Academia Española, Diccionario de la lengua castellana, 13th ed. (1899):
  drae1899_pages.json.gz  OCR text of the Internet Archive's scan, and where each page starts in it
  th_es_v2.dat          OpenThesaurus-es, from LibreOffice's dictionaries
  omw-es.tar.xz         Spanish WordNet (Multilingual Central Repository 3.0), Open Multilingual Wordnet 1.4
  omw-en.tar.xz         Princeton WordNet 3.0, for its glosses and relations between senses

Usage: python fetch_reference.py [--out DIR]
"""
from __future__ import annotations

import argparse
import hashlib
import shutil
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

DEFAULT_OUT = Path(__file__).resolve().parent.parent / "corpora" / "reference"
IA = "https://archive.org/download"
DRAE = "diccionariodela00acaduoft"
OMW = "https://github.com/omwn/omw-data/releases/download/v1.4"
LO_COMMIT = "79195b017e6d70151337856c59e7d13d311d6630"

FILES = {
    "wikcionario.xml.bz2": (f"{IA}/eswiktionary-20220501/eswiktionary-20220501-pages-articles.xml.bz2", "403ff7f1e1ef2686d5df549f87447774f82df095722d8aa56db1ab1525a30cce"),
    "drae1899.txt.gz": (f"{IA}/{DRAE}/{DRAE}_hocr_searchtext.txt.gz", "50bc66951b68bf6acae4a6a16563519037c0db0117acae2c1e2ba33d5b0ebc35"),
    "drae1899_pages.json.gz": (f"{IA}/{DRAE}/{DRAE}_hocr_pageindex.json.gz", "b95a08801d3e386163f79132927ef4b01c06205e27c253f48a748ee3b233ed81"),
    "th_es_v2.dat": (f"https://raw.githubusercontent.com/LibreOffice/dictionaries/{LO_COMMIT}/es/th_es_v2.dat", "ee0b7ad7dfede636aa5d5509cbbcbab59bef4cb8cbdff01f9528b15bd139b889"),
    "omw-es.tar.xz": (f"{OMW}/omw-es-1.4.tar.xz", "cbf8a93a4d4f79703875c1c4388902539ff4830f427a4129f34e84479410f27f"),
    "omw-en.tar.xz": (f"{OMW}/omw-en-1.4.tar.xz", "04379e2223898d792d6e1cb51e0fa85aad5ed80215f56ef4dd647a2ed2223047"),
}


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def download(url: str, dest: Path, tries: int = 5) -> None:
    part = dest.with_name(dest.name + ".part")
    req = urllib.request.Request(url, headers={"User-Agent": "spanish-reader-pipeline/1.0"})
    for n in range(tries):
        try:
            with urllib.request.urlopen(req, timeout=120) as r, part.open("wb") as f:
                shutil.copyfileobj(r, f, 1 << 20)
            part.replace(dest)
            return
        except (urllib.error.URLError, TimeoutError, ConnectionError) as e:
            if n == tries - 1:
                raise
            print(f"  {e}; trying again", file=sys.stderr)
            time.sleep(5 * 2 ** n)


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--out", type=Path, default=DEFAULT_OUT)
    args = ap.parse_args(argv)
    args.out.mkdir(parents=True, exist_ok=True)
    for name, (url, want) in FILES.items():
        dest = args.out / name
        if dest.exists() and sha256(dest) == want:
            print(f"{name}: already here")
            continue
        print(f"{name}: {url}")
        download(url, dest)
        got = sha256(dest)
        if got != want:
            print(f"{name}: sha256 is {got}, expected {want}", file=sys.stderr)
            return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
