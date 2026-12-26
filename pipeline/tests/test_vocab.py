"""Offline checks of the vocabulary list: which word a form is given to, and the file's format."""
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import build_vocab as V  # noqa: E402


class VocabTest(unittest.TestCase):
    def test_common_word_wins_an_ambiguous_form(self):
        cands = {
            "casa": [("casa", "n", ""), ("casar", "v", "present 3s")],
            "casas": [("casa", "n", "plural"), ("casar", "v", "present 2s")],
            "casar": [("casar", "v", "infinitive")],
            "come": [("comer", "v", "present 3s")],
            "comer": [("comer", "v", "infinitive")],
            "libro": [("libro", "n", "")],
            "libros": [("libro", "n", "plural")],
        }
        counts = {"casa": 1000, "casas": 300, "casar": 20, "come": 30, "comer": 30, "libro": 200, "libros": 80}
        best, used = V.disambiguate(cands, counts)
        self.assertEqual(best["casa"], "casa")
        self.assertEqual(best["casar"], "casar")
        self.assertGreater(used["casa", "n"], 3 * used["casar", "v"])
        self.assertGreater(used["casar", "v"], 20)

    def test_encode(self):
        self.assertEqual(V.encode("dijo", "decir"), "1ijo")
        self.assertEqual(V.encode("decir", "decir"), "5")
        self.assertEqual(V.encode("era", "ser"), "0era")

    def test_names_are_written_with_a_capital(self):
        self.assertTrue(V.is_name(100, 1))
        self.assertFalse(V.is_name(100, 60))

    def test_rows_join_the_parts_of_speech_of_a_word(self):
        forms = {"poder": (100, 95), "puede": (300, 290), "poderes": (40, 40)}
        cands = {
            "poder": [("poder", "v", "infinitive"), ("poder", "n", "")],
            "puede": [("poder", "v", "present 3s")],
            "poderes": [("poder", "n", "plural")],
        }
        (lemma, pos, used, name, listed), = V.rows(forms, cands, min_form=1)
        self.assertEqual((lemma, pos, used, name), ("poder", "v,n", 440, 0))
        self.assertEqual(listed, "1uede 5 5es")


if __name__ == "__main__":
    unittest.main()
