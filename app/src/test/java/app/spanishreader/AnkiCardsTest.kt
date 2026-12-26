package app.spanishreader

import app.spanishreader.data.AnkiCards
import app.spanishreader.data.InSentence
import app.spanishreader.data.PlaceLink
import app.spanishreader.data.Vocab
import app.spanishreader.data.WordCardAi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnkiCardsTest {

    private fun around(text: String, word: String, max: Int = 280): InSentence {
        val i = text.indexOf(word)
        return Vocab.sentenceAround(text, i, i + word.length, max)
    }

    @Test fun sentenceIsTheOneWithTheWord() {
        val t = "No quiso comer. —¿Quién eres? —dijo el ventero. Calló don Quijote."
        val s = around(t, "dijo")
        assertEquals("dijo", s.word)
        assertEquals("—¿Quién eres? —dijo el ventero.", s.sentence)
        assertEquals("No quiso comer.", around(t, "comer").sentence)
        assertEquals("Calló don Quijote.", around(t, "Quijote").sentence)
    }

    @Test fun abbreviationsDoNotEndASentence() {
        assertEquals("Vino el Sr. D. Juan a verla.", around("Era tarde. Vino el Sr. D. Juan a verla. Nada dijo.", "Juan").sentence)
    }

    @Test fun lineBreaksBecomeSpacesAndTheWordKeepsItsPlace() {
        val s = around("Con diez cañones por banda,\nviento en popa,\na toda vela", "popa")
        assertEquals("Con diez cañones por banda, viento en popa, a toda vela", s.sentence)
        assertEquals("popa", s.word)
    }

    @Test fun aLongSentenceIsCutAroundTheWord() {
        val s = around("palabra ".repeat(100) + "adarga" + " otra".repeat(100), "adarga", max = 100)
        assertEquals("adarga", s.word)
        assertTrue(s.sentence.length <= 106)
        assertTrue(s.sentence.startsWith("… palabra ") && s.sentence.endsWith(" otra …"))
    }

    @Test fun frontsTellFormsFromDictionaryForms() {
        val at = InSentence("—¿Qué? —dijo <él>.", 8, 12)
        val link = PlaceLink("gutenberg:2000", "2", 5).toString()
        val form = AnkiCards.form("dijo", at, "he said", "verb, preterite of decir", "Cervantes, Quijote", link)
        val lemma = AnkiCards.lemma("Decir", "to say", "verb", "Cervantes, Quijote", link)
        assertTrue(AnkiCards.isForm(form.front))
        assertFalse(AnkiCards.isForm(lemma.front))
        assertEquals("dijo", AnkiCards.wordOf(form.front))
        assertEquals("decir", AnkiCards.wordOf(lemma.front))
        assertTrue("<b>dijo</b> &lt;él&gt;" in form.front)
        assertTrue("href=\"spanishreader://open?work=gutenberg:2000&amp;ch=2&amp;n=5\"" in form.back)
    }

    @Test fun linksReadBack() {
        val link = PlaceLink("gutenberg:2000", "2", 5)
        assertEquals(link, PlaceLink.parse(link.toString()))
        assertEquals(PlaceLink("gutenberg:320", null, 0), PlaceLink.parse("spanishreader://open?work=gutenberg:320"))
        assertNull(PlaceLink.parse("https://example.com/?work=x"))
    }

    @Test fun aiAnswersAreRead() {
        val a = WordCardAi.parseWord("TRANSLATION: he said\n**LEMMA:** decir\nPARSING: verb, preterite, 3rd person singular.")!!
        assertEquals("he said", a.translation)
        assertEquals("decir", a.lemma)
        assertEquals("verb, preterite, 3rd person singular", a.parsing)
        assertNull(WordCardAi.parseWord("I can't tell."))
        assertEquals(listOf("he said", "", "of the"), WordCardAi.parseForms("1. he said\n3. of the.", 3))
    }

    @Test fun wordListIsRead() {
        val v = Vocab.read("decir\tv\t260637\t0\t1ijo 5\nSancho\tprop\t4684\t1\t0sancho\n".reader().buffered())
        assertEquals(1, v.commonerThan(2000))       // names aren't counted
    }
}
