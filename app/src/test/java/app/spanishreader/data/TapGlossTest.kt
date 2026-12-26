package app.spanishreader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The card of a tapped word picks its reading from the words beside it. */
class TapGlossTest {

    private fun entry(word: String, pos: String, gloss: String, gender: String? = null) =
        DictEntry(word, pos, gender, null, null, listOf(Sense(gloss, null, null, emptyList())))

    private fun form(form: String, lemma: String, pos: String, tags: String, gloss: String, clitics: List<String> = emptyList()) =
        Analysis(form, lemma, pos, tags, "", clitics, listOf(entry(lemma, pos, gloss)))

    private val words = listOf(
        LookupResult("la", listOf(entry("la", "pron", "her; it")), listOf(form("la", "el", "art", "feminine singular", "the"))),
        LookupResult("casa", listOf(entry("casa", "n", "house", "f")),
            listOf(form("casa", "casar", "v", "present indicative, 3rd person singular; imperative (tú)", "to marry"))),
        LookupResult("vio", emptyList(), listOf(form("vio", "ver", "v", "preterite, 3rd person singular", "to see"))),
        LookupResult("vino", listOf(entry("vino", "n", "wine (an alcoholic beverage)", "m")),
            listOf(form("vino", "venir", "v", "preterite, 3rd person singular", "to come"))),
        LookupResult("vivía", emptyList(), listOf(form("vivía", "vivir", "v",
            "imperfect indicative, 1st person singular; imperfect indicative, 3rd person singular", "to live"))),
        LookupResult("dímelo", emptyList(), listOf(
            form("di", "dar", "v", "preterite, 1st person singular", "to give", listOf("me", "lo")),
            form("di", "decir", "v", "imperative (tú)", "to say", listOf("me", "lo")))),
    ).associateBy { it.word }

    private val glosser = TapGloss { w -> words[w.lowercase()] ?: LookupResult(w, emptyList(), emptyList()) }

    private fun gloss(text: String, word: String): Gloss? {
        val at = Regex("\\b$word\\b", RegexOption.IGNORE_CASE).find(text)!!.range
        return glosser.gloss(text, at.first, at.last + 1)
    }

    @Test fun nounAfterArticleVerbAfterPronoun() {
        assertEquals("casa", gloss("la casa grande", "casa")!!.lemma)
        assertEquals("casar", gloss("ella se casa mañana", "casa")!!.lemma)
        assertEquals("vino", gloss("bebió el vino", "vino")!!.lemma)
        assertEquals("venir", gloss("él vino tarde", "vino")!!.lemma)
    }

    @Test fun articleOrPronoun() {
        assertEquals("art", gloss("la casa", "la")!!.pos)
        assertEquals("pron", gloss("no la vio", "la")!!.pos)
    }

    @Test fun parsing() {
        val g = gloss("la casa", "casa")!!
        assertEquals(listOf("noun, feminine singular"), g.parsings)
        assertTrue(g.sure)
        assertEquals("wine", gloss("el vino", "vino")!!.meaning)
        assertEquals(listOf("verb, imperfect indicative, 1st or 3rd person singular"), gloss("que vivía allí", "vivía")!!.parsings)
        assertEquals(listOf("verb, imperfect indicative, 1st person singular"), gloss("yo vivía allí", "vivía")!!.parsings)
        assertEquals(listOf("verb, imperative (tú) + me + lo"), gloss("Dímelo", "Dímelo")!!.parsings)
    }

    @Test fun closeCallIsNotSure() {
        assertFalse(gloss("casa", "casa")!!.sure)
    }

    @Test fun unknownWord() = assertNull(gloss("un zzz", "zzz"))
}
