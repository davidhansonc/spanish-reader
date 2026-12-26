package app.spanishreader.ui

import app.spanishreader.data.DictEntry
import app.spanishreader.data.Dictionary
import app.spanishreader.data.VocabWord
import app.spanishreader.data.posLabel
import java.util.Locale

/** Short English meanings and grammar lines for cards, from the offline dictionary. */
object CardText {
    private const val MAX = 90

    /** "to say, to tell, to name, to mention; to pronounce, sound out". Empty when the dictionary has nothing. */
    fun gloss(word: VocabWord, dict: Dictionary): String = gloss(word.lemma, word.pos, dict)

    /** With several parts of speech the first comes as it is and the others named: "dressed; noun: dress". */
    fun gloss(lemma: String, pos: List<String>, dict: Dictionary): String {
        val entries = dict.entriesOf(lemma)
        val parts = pos.mapNotNull { p -> short(entries.filter { it.pos == p })?.let { p to it } }
        if (parts.isEmpty()) return short(entries).orEmpty()
        return parts.withIndex().joinToString("; ") { (i, x) ->
            if (i == 0) x.second else "${posLabel(x.first)}: ${x.second}"
        }
    }

    /** The main senses, as many as fit; those marked archaic, slang or regional only when there is nothing else. */
    private fun short(entries: List<DictEntry>): String? {
        val senses = entries.flatMap { it.senses }.filter { it.gloss.isNotBlank() }
        val main = senses.filter { it.qualifier == null || ASIDE.none { a -> a in it.qualifier.lowercase(Locale.ROOT) } }
            .ifEmpty { senses }
        val out = ArrayList<String>()
        for (g in main.map { brief(it.gloss) }.distinct()) {
            if (out.isNotEmpty() && out.sumOf { it.length + 2 } + g.length > MAX) break
            out += g
            if (out.size == 3) break
        }
        return out.joinToString("; ").ifEmpty { null }
    }

    /** Without the long explanations in brackets: "cow (adult female of the species Bos taurus)" is cow. */
    private fun brief(gloss: String): String =
        gloss.replace(LONG_ASIDE, "").trim().ifEmpty { gloss.trim() }.trimEnd('.', ';')

    private val LONG_ASIDE = Regex("\\s*\\([^()]{30,}\\)")

    private val ASIDE = listOf(
        "archaic", "obsolete", "dated", "slang", "vulgar", "colloquial", "regional", "historical",
        "latin america", "latam", "mexico", "spain", "argentina", "chile", "colombia", "peru", "cuba", "venezuela",
        "central america", "ecuador", "bolivia", "uruguay", "guatemala", "honduras", "el salvador", "nicaragua",
        "costa rica", "panama", "puerto rico", "dominican", "andalusia", "aragon", "philippines", "rioplatense",
    )

    /** "noun, feminine"; "verb". */
    fun grammar(lemma: String, pos: List<String>, dict: Dictionary): String {
        val entries = dict.entriesOf(lemma)
        return pos.joinToString("; ") { p ->
            val gender = if (p == "n") entries.firstOrNull { it.pos == p }?.gender?.let(::gender) else null
            listOfNotNull(posLabel(p), gender).joinToString(", ")
        }
    }

    /** What [form] is as a form of [lemma]: "verb, preterite, 3rd person singular", or "noun, feminine" for the word itself. */
    fun parsing(form: String, lemma: String, pos: List<String>, dict: Dictionary): String {
        val mine = dict.lookup(form).analyses.filter { it.lemma == lemma && it.tags.isNotEmpty() }
        val a = pos.firstNotNullOfOrNull { p -> mine.firstOrNull { it.pos == p } } ?: mine.firstOrNull()
            ?: return grammar(lemma, pos.take(1), dict)
        val tags = a.tags.split("; ").take(3).joinToString(" / ")
        return "${posLabel(a.pos)}, $tags" + if (a.clitics.isEmpty()) "" else " + " + a.clitics.joinToString(" + ")
    }

    /** The label of the usual gender: "m; f<q:less common>" is masculine. */
    private fun gender(g: String): String? =
        genderLabel(g.substringBefore(';').substringBefore('<').let { if (it.startsWith("mf")) "mf" else it })
}
