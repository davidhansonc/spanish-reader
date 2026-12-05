"""Only works first written in Spanish: checks of build_db.not_original (offline)."""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from build_db import not_original  # noqa: E402
from parse_html import Agent, Meta  # noqa: E402


def meta(subjects=(), authors=None):
    authors = authors or [Agent("3821", "Pérez Galdós, Benito", 1843, 1920, "creator")]
    return Meta(1, "Título", None, ["es"], list(authors), list(subjects), None, None)


class OriginalsTest(unittest.TestCase):
    def test_spanish_originals_kept(self):
        for subjects in (["Spanish fiction -- 19th century"], ["Picaresque literature, Spanish"],
                         ["Spanish American fiction"], ["Spain -- History -- 1808-1814 -- Fiction"],
                         ["Knights and knighthood -- Spain -- Fiction", "Romances"]):
            self.assertIsNone(not_original(meta(subjects)), subjects)

    def test_translations_left_out(self):
        homer = Agent("705", "Homer", -750, -650, "creator")
        trl = Agent("1", "Segalá y Estalella, Luis", 1873, 1938, "trl")
        self.assertEqual(not_original(meta(authors=[homer, trl])), "has a translator")
        self.assertEqual(not_original(meta(authors=[homer])), "author died -650")
        for s in ("Russian fiction -- Translations into Spanish", "French fiction",
                  "Epic poetry, Italian", "English drama -- 16th century"):
            self.assertIsNotNone(not_original(meta([s])), s)

    def test_readers_left_out(self):
        self.assertIn("reader", not_original(meta(["Spanish language -- Readers"])))


if __name__ == "__main__":
    unittest.main()
