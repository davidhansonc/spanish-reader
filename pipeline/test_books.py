#!/usr/bin/env python3
"""
Smoke test: parse the reference books and check their structure.
Needs them in ../corpora/gutenberg (python fetch.py --ids 2000 320 17340).

    python -m pytest test_books.py      or      python test_books.py
"""
from pathlib import Path

from parse_html import parse_file, parse_rdf

CACHE = Path(__file__).resolve().parent.parent / "corpora" / "gutenberg"


def book(n):
    d = CACHE / str(n)
    html = sorted(d.glob(f"pg{n}*.htm*"))[0]
    return parse_rdf(d / f"pg{n}.rdf"), parse_file(html)


def test_quijote():
    meta, b = book(2000)
    assert meta.authors[0].name.startswith("Cervantes")
    caps = [c for c in b.chapters if c.label.lower().startswith("capítulo")]
    assert len(caps) == 126                      # 52 + 74
    parts = {c.part for c in caps}
    assert len(parts) == 2 and any(p and p.startswith("Segunda parte") for p in parts)
    assert caps[0].title.startswith("Que trata de la condición")
    assert any(p.kind == "v" for c in b.chapters for p in c.paras)
    assert b.chapters[0].label.upper() == "TASA"   # title page dropped, front matter kept


def test_lazarillo():
    _, b = book(320)
    assert [c.label for c in b.chapters][:2] == ["Prólogo", "Tratado Primero"]
    assert sum(c.label.startswith("Tratado") for c in b.chapters) == 7
    assert b.chapters[1].title == "Cuenta Lázaro su vida, y cuyo hijo fue"
    assert b.chapters[1].paras[0].text.startswith("Pues sepa V.M.")


def test_marianela():
    meta, b = book(17340)
    assert meta.authors[0].name == "Pérez Galdós, Benito"
    assert len(b.chapters) == 22
    assert (b.chapters[0].label, b.chapters[0].title) == ("I", "Perdido")
    assert b.chapters[0].paras[0].text.startswith("Se puso el sol.")
    assert all("Gutenberg" not in p.text for c in b.chapters for p in c.paras)


if __name__ == "__main__":
    for name, f in list(globals().items()):
        if name.startswith("test_"):
            f()
            print("ok", name)
