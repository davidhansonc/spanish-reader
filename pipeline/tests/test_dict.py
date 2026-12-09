"""Offline checks of the dictionary builder, the verb parser and the lookup."""
import sqlite3
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

import build_dict  # noqa: E402
import dict_lookup  # noqa: E402
import es_morph as M  # noqa: E402

FIXTURES = HERE / "fixtures" / "dict"


def slots_of(lemma, form):
    every = {}
    for slot, fs in M.conjugate(lemma).items():
        for f in fs:
            every.setdefault(f, set()).add(slot)
    return every.get(form, set())


class MorphTest(unittest.TestCase):
    def test_fold_keeps_enye(self):
        self.assertEqual(M.fold("Año"), "año")
        self.assertEqual(M.fold("Fué"), "fue")
        self.assertEqual(M.fold("pingüino"), "pinguino")

    def test_regular_and_spelling_changes(self):
        self.assertIn("pret_1s", slots_of("buscar", "busqué"))
        self.assertIn("pres_1s", slots_of("vencer", "venzo"))
        self.assertIn("pres_1s", slots_of("coger", "cojo"))
        self.assertIn("pret_3s", slots_of("leer", "leyó"))
        self.assertIn("pret_2s", slots_of("leer", "leíste"))
        self.assertIn("isra_1p", slots_of("hablar", "habláramos"))

    def test_irregulars(self):
        self.assertIn("pret_3s", slots_of("decir", "dijo"))
        self.assertIn("pret_3p", slots_of("decir", "dijeron"))
        self.assertIn("fut_1s", slots_of("decir", "diré"))
        self.assertIn("pret_3s", slots_of("hacer", "hizo"))
        self.assertIn("pres_1s", slots_of("tener", "tengo"))
        self.assertIn("pres_3s", slots_of("tener", "tiene"))
        self.assertIn("pret_3s", slots_of("mantener", "mantuvo"))
        self.assertIn("pret_3s", slots_of("ser", "fue"))
        self.assertIn("impf_1p", slots_of("ir", "íbamos"))
        self.assertIn("isra_3s", slots_of("conducir", "condujera"))

    def test_stem_changes_are_chosen_from_the_listed_forms(self):
        listed, _ = M.analyze_verb("pedir", {"pido", "pidió", "pedimos", "pidiendo", "pida", "pedir"})
        self.assertIn("pres_1s", listed["pido"])
        self.assertIn("pret_3s", listed["pidió"])
        listed, _ = M.analyze_verb("seguir", {"sigo", "sigue", "seguimos", "siguió"})
        self.assertIn("pres_1s", listed["sigo"])
        listed, _ = M.analyze_verb("dormir", {"duermo", "durmió", "dormimos"})
        self.assertIn("pret_3s", listed["durmió"])

    def test_archaic_endings_and_regular_nominal_forms(self):
        self.assertIn("seguisteis", M.archaic_respellings("seguistes"))
        self.assertIn("hacerle", M.archaic_respellings("hacelle"))
        self.assertEqual(M.regular_nominal_forms("bueno", "adj")["buenos"], "masculine plural")
        self.assertEqual(M.regular_plural("canción"), "canciones")
        self.assertEqual(M.regular_plural("luz"), "luces")

    def test_clitics(self):
        self.assertIn(("di", ["me", "lo"]), M.split_clitics("dímelo"))
        self.assertIn(("vamos", ["nos"]), M.split_clitics("vámonos"))
        self.assertIn(("sentad", ["os"]), M.split_clitics("sentaos"))
        self.assertIn(("digamos", ["se", "lo"]), M.split_clitics("digámoselo"))


class BuildAndLookupTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.db = Path(cls.tmp.name) / "dictionary.db"
        build_dict.build(FIXTURES, cls.db)
        cls.con = sqlite3.connect(cls.db)

    @classmethod
    def tearDownClass(cls):
        cls.con.close()
        cls.tmp.cleanup()

    def look(self, word):
        return dict_lookup.lookup(self.con, word)

    def test_schema(self):
        meta = dict(self.con.execute("SELECT key, value FROM meta"))
        self.assertEqual(meta["schema_version"], "1")
        self.assertGreater(int(meta["entries"]), 10)

    def test_inflected_verb(self):
        a = self.look("dijo")["analyses"]
        self.assertEqual(a[0]["lemma"], "decir")
        self.assertIn("preterite indicative, 3rd person singular", a[0]["tags"])
        self.assertTrue(a[0]["entries"][0]["senses"])

    def test_old_spelling_resolves_through_the_modern_one(self):
        r = self.look("dixo")
        self.assertTrue(r["headwords"])                     # "obsolete spelling of dijo"
        self.assertEqual(r["analyses"][0]["lemma"], "decir")
        self.assertEqual(r["analyses"][0]["via"], "dijo")

    def test_noun_plural_and_verb_homograph(self):
        lemmas = {(a["lemma"], a["pos"]) for a in self.look("casas")["analyses"]}
        self.assertEqual(lemmas, {("casa", "n"), ("casar", "v")})

    def test_headword_and_capitals(self):
        self.assertEqual(self.look("Casa")["headwords"][0]["word"], "casa")
        self.assertEqual(self.look("merced")["headwords"][0]["pos"], "n")

    def test_preposition_a_from_the_supplement(self):
        self.assertEqual(self.look("a")["headwords"][0]["pos"], "prep")

    def test_pronouns_attached(self):
        a = self.look("dímelo")["analyses"]
        self.assertEqual(a[0]["lemma"], "decir")
        self.assertEqual(a[0]["clitics"], ["me", "lo"])

    def test_old_vosotros_ending(self):
        a = self.look("hablastes")["analyses"]
        self.assertEqual(a[0]["lemma"], "hablar")
        self.assertIn("preterite indicative, 2nd person plural", a[0]["tags"])

    def test_unknown_word(self):
        r = self.look("xyzzy")
        self.assertEqual((r["headwords"], r["analyses"]), ([], []))


if __name__ == "__main__":
    unittest.main()
