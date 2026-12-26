"""Offline checks of the Reference section's converters (build_reference.py) on small samples."""
import io
import re
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

import build_reference as B  # noqa: E402

FELIZ = """== {{lengua|es}} ==
{{pron-graf|fone=feˈliθ}}

=== Etimología ===
{{etimología|la|felix}}<ref>{{DRAE}}</ref>

=== {{adjetivo|es}} ===
{{inflect.es.adj.no-género-cons|feli|z}}

;1: Que [[sentir|siente]] [[felicidad]].
{{sinónimo|alegre|nota=x|dichoso}}
{{antónimo|triste}}
:*'''Ejemplo:'''
::"el Conde era ''feliz''"

;2 {{náutica}}: {{plm|viento}} [[favorable]].
{{ámbito|España}}.<ref>{{DRAE}}</ref>
{{uso|utcs}}

=== Forma verbal ===
;1: {{forma verbo|felizar|1s}}.

== {{lengua|pt}} ==
=== {{adjetivo|pt}} ===
;1: Português.
"""


class WikcionarioTest(unittest.TestCase):
    def test_page(self):
        (pos, body), = B.parse_wikc_page(FELIZ)
        self.assertEqual(pos, "adj")
        self.assertEqual(body["ety"], "Del latín felix")
        self.assertEqual(body["senses"], [
            {"g": "Que siente felicidad.", "syn": ["alegre", "dichoso"], "ant": ["triste"],
             "x": '"el Conde era feliz"'},
            {"g": "Viento favorable.", "q": "náutica, España, usado también como sustantivo"},
        ])

    def test_templates(self):
        self.assertEqual(B.wiki_text("{{sustantivo de verbo|[[correr]]}}."), "Acción o efecto de correr.")
        self.assertEqual(B.wiki_text("{{l|es|agua}} [[a|b]] '''c''' <br/>d"), "agua b c d")

    def test_forms_only(self):
        page = "== {{lengua|es}} ==\n=== {{sustantivo propio|es}} ===\n;1: {{apellido}}.\n"
        self.assertEqual(list(B.parse_wikc_page(page)), [])


class AcademyTest(unittest.TestCase):
    PAGE1 = ("12\nALA\nA. f. Primera letra del abecedario.\n"
             "Adarga. (Del ár. x.) f. Escudo de cue- ro, ovalado.\n"
             "Alpaca, f. Mamífero ru- miante. || Tela hecha de su pelo. II fig. Cosa. ¡| Otra cosa.\n"
             "Alparg^ata. (Del ár.) f. Calzado de cáñamo")
    PAGE2 = ("ALP\n13\nó de esparto, en forma de sandalia.\nCata, da. adj. Fuera de orden.\n"
             "Alpargatero, ra. m. y f. Persona que hace alpargatas.\n"
             "Hidalgo, ga. (Contracc. de hijo de algo.) ni. y f. Persona noble.\n"
             "SUPLEMENTO\nZeta, f. Otra.")

    def entries(self):
        text = self.PAGE1 + self.PAGE2
        n = len(self.PAGE1)
        known = {w: w for w in ("adarga", "alpaca", "alpargata", "alpargatero", "hidalgo")}
        vocabulary = {B.fold(w) for w in re.findall(r"\w+", text.replace("- ", ""))}
        return dict(B.parse_drae(text, [[0, n], [n, len(text)]], known, vocabulary, deleted=()))

    def test_entries(self):
        e = self.entries()
        self.assertEqual(e["adarga"], {"t": ["(Del ár. x.) f. Escudo de cuero, ovalado."], "p": 0})
        self.assertEqual(e["alpaca"]["t"], ["f. Mamífero rumiante.", "Tela hecha de su pelo.", "fig. Cosa.", "Otra cosa."])
        self.assertIn("alpargatero, ra", e)
        self.assertEqual(e["hidalgo, ga"]["t"], ["(Contracc. de hijo de algo.) m. y f. Persona noble."])
        self.assertNotIn("zeta", e)

    def test_entry_runs_on_to_the_next_page(self):
        text = self.entries()["alpargata"]["t"][0]
        self.assertTrue(text.startswith("(Del ár.) f. Calzado de cáñamo ó de esparto, en forma de sandalia."))

    def test_old_alphabet(self):
        self.assertLess(B.old_sort_key("cuzco"), B.old_sort_key("chico"))
        self.assertLess(B.old_sort_key("luz"), B.old_sort_key("llave"))


class ThesaurusTest(unittest.TestCase):
    def test_openthes(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "th.dat"
            p.write_text("ISO8859-1\nfeliz|2\n-|dichoso|feliz\n(m.)|próspero|rico\nsolo|1\n-|solo\n", encoding="iso-8859-1")
            self.assertEqual(list(B.parse_openthes(p)), [
                ("feliz", {"senses": [{"syn": ["dichoso"]}, {"syn": ["próspero", "rico"]}]})])

    def test_wordnet(self):
        def entry(lang, w, *synsets, rel=""):
            senses = "".join(f'<Sense id="omw-{lang}-{w}-{s}" synset="omw-{lang}-{s}">{rel}</Sense>' for s in synsets)
            return f'<LexicalEntry><Lemma writtenForm="{w}" partOfSpeech="a"/>{senses}</LexicalEntry>'
        es = "<R>" + entry("es", "feliz", "1-a") + entry("es", "contento", "1-a") + entry("es", "triste", "2-a") + "</R>"
        en = ("<R>" + entry("en", "happy", "1-a", rel='<SenseRelation relType="antonym" target="omw-en-sad-2-a"/>')
              + entry("en", "sad", "2-a")
              + '<Synset id="omw-en-1-a"><Definition>joyful</Definition></Synset></R>')
        got = {w: b for w, _, b in B.parse_wordnet(io.BytesIO(es.encode()), io.BytesIO(en.encode()))}
        self.assertEqual(got["feliz"], {"senses": [{"g": "joyful", "syn": ["contento"], "ant": ["triste"]}]})


if __name__ == "__main__":
    unittest.main()
