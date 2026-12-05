"""Offline checks of the HTML splitter on small fixtures (no corpus needed).

    cd pipeline && python -m unittest discover -s tests
"""
import sys
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

from parse_html import parse_file  # noqa: E402

FIX = HERE / "fixtures"


class HeadingsTest(unittest.TestCase):
    """h1 parts over h3 chapters, as in Gutenberg's Don Quijote (pg2000)."""

    def setUp(self):
        self.book = parse_file(FIX / "headings.html", "Historia de prueba")

    def test_chapters_and_parts(self):
        self.assertEqual(self.book.heading_mode, "html")
        got = [(c.part, c.label, c.title) for c in self.book.chapters]
        p1, p2 = "Historia de prueba", "Segunda parte de la historia de prueba"
        self.assertEqual(got, [
            (p1, "PRÓLOGO", None),
            (p1, "Capítulo primero", "Que trata de cómo empieza esta historia"),
            (p1, "Capítulo II", "Del segundo día"),
            (p1, "Capítulo III", "Del tercer día"),
            (p2, "Capítulo primero", "De la vuelta"),
            (p2, "Capítulo II", "Del fin"),
        ])

    def test_paragraphs(self):
        ch = self.book.chapters
        self.assertEqual(ch[0].paras[0].text, "Desocupado lector: este libro es una prueba.")
        self.assertEqual(ch[1].paras[0].text, "En un lugar de la prueba vivía un hidalgo que leía.")
        self.assertEqual(ch[1].paras[1].kind, "v")
        self.assertEqual(ch[1].paras[1].text.count("\n"), 2)
        self.assertEqual(len(ch[1].paras), 2)          # the &nbsp; spacer is gone

    def test_boilerplate_dropped(self):
        text = " ".join(p.text for c in self.book.chapters for p in c.paras)
        for junk in ("Gutenberg", "transcripción", "pesetas", "por Autor"):
            self.assertNotIn(junk, text)


class TextHeadingsTest(unittest.TestCase):
    """No <h*> at all: "Tratado Primero" in a <p>, as in Lazarillo (pg320). Latin-1 file."""

    def test_tratados(self):
        book = parse_file(FIX / "text_headings.html")
        self.assertEqual(book.heading_mode, "text")
        self.assertEqual([(c.label, c.title) for c in book.chapters], [
            ("Prólogo", None),
            ("Tratado Primero", "Cuenta Lázaro su vida"),
            ("Tratado Segundo", "Cómo Lázaro se asentó con un clérigo")])
        self.assertEqual(book.chapters[0].paras[0].text,
                         "Yo por bien tengo que cosas tan señaladas vengan a noticia de muchos.")
        self.assertEqual(book.chapters[1].paras[0].text,
                         "Pues sepa V.M. ante todas cosas que a mí llaman Lázaro.")


if __name__ == "__main__":
    unittest.main()
