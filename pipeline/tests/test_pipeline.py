"""Offline checks for the pipeline: python -m unittest discover -s pipeline/tests"""
import json
import sqlite3
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

import build_db  # noqa: E402
from corrections_tool import apply_to_paragraph  # noqa: E402
from parse_text import parse_file  # noqa: E402

FIX = HERE / "fixtures"


class ParseTest(unittest.TestCase):
    def test_prose_chapters_and_parts(self):
        p = parse_file(FIX / "pg9001.txt")
        labels = [c.label for c in p.chapters]
        self.assertEqual(labels[0], "Preliminares")
        self.assertEqual(labels[1], "Primera parte · Capítulo primero. Que trata de cómo empieza esta historia")
        self.assertEqual(labels[2], "Primera parte · Capítulo II. Del segundo día")
        self.assertEqual(labels[3], "Segunda parte · Capítulo primero")
        first = p.chapters[1].paragraphs
        self.assertEqual(first[0], "En un pueblo pequeño vivía un hombre que leía libros de día y de "
                                   "noche, y que tenía mucho tiempo libre.")
        self.assertEqual(first[1], "—¿Qué hace usted? —le preguntó el cura.")
        self.assertEqual(p.form, "prose")
        text = json.dumps([c.paragraphs for c in p.chapters], ensure_ascii=False)
        self.assertNotIn("Ilustración", text)
        self.assertNotIn("License", text)

    def test_verse(self):
        p = parse_file(FIX / "pg9002.txt")
        self.assertEqual(p.form, "verse")
        self.assertEqual([c.label for c in p.chapters], ["I", "II"])
        self.assertIn("\n", p.chapters[0].paragraphs[0])


class AuthorTest(unittest.TestCase):
    def test_parse_author(self):
        a = build_db.parse_author("Cervantes Saavedra, Miguel de, 1547-1616; Ormsby, John, 1829-1895 [Translator]")
        self.assertEqual((a["name"], a["birth"], a["death"]), ("Miguel de Cervantes Saavedra", 1547, 1616))
        self.assertEqual(build_db.parse_author("Anonymous")["name"], "Anónimo")
        self.assertEqual(build_db.parse_author("Pérez Galdós, Benito, 1843-1920")["name"], "Benito Pérez Galdós")


class BuildTest(unittest.TestCase):
    def test_build(self):
        with tempfile.TemporaryDirectory() as d:
            out = Path(d) / "spanish.db"
            stats = build_db.build(out, FIX, None, fts=False)
            self.assertEqual((stats["works"], stats["authors"]), (2, 2))
            db = sqlite3.connect(out)
            self.assertEqual(db.execute("SELECT key, title, form FROM works ORDER BY key").fetchall(),
                             [("gutenberg:9001", "La novela de prueba: Primera parte", "prose"),
                              ("gutenberg:9002", "Rimas de prueba", "verse")])
            self.assertEqual(db.execute("SELECT value FROM meta WHERE key='schema_version'").fetchone(), ("1",))
            row = db.execute("""SELECT c.ref, p.n FROM paragraphs p JOIN chapters c ON c.id = p.chapter_id
                                JOIN works w ON w.id = c.work_id
                                WHERE w.key = 'gutenberg:9001' AND p.text LIKE 'Leo%'""").fetchone()
            self.assertEqual(row, None)   # dialogue starts with the raya
            row = db.execute("""SELECT c.ref, p.n FROM paragraphs p JOIN chapters c ON c.id = p.chapter_id
                                WHERE p.text LIKE '—Leo%'""").fetchone()
            self.assertEqual(row, ("2", 3))


class CorrectionTest(unittest.TestCase):
    def test_apply(self):
        c = {"id": "x", "original": "pequeño", "corrected": "grande", "occurrence": 0, "created_at": 0}
        text, states = apply_to_paragraph("Un pueblo pequeño.", [c])
        self.assertEqual((text, states), ("Un pueblo grande.", {"x": "applied"}))


if __name__ == "__main__":
    unittest.main()
