package app.spanishreader.data

import org.json.JSONArray
import org.json.JSONObject

/** One of the extra dictionaries or thesauruses in dictionary.db (pipeline/build_reference.py). */
data class RefSource(
    val id: String,
    val name: String,
    val kind: String,          // dictionary | thesaurus
    val license: String,
    val url: String,
    val entries: Int,
)

data class RefSense(
    val gloss: String,
    val labels: String?,
    val example: String?,
    val synonyms: List<String>,
    val antonyms: List<String>,
    val broader: List<String>,
    val narrower: List<String>,
) {
    val hasRelated: Boolean
        get() = synonyms.isNotEmpty() || antonyms.isNotEmpty() || broader.isNotEmpty() || narrower.isNotEmpty()
}

/** One word's entry (for one part of speech) in one source. */
data class Article(
    val source: String,
    val word: String,
    val pos: String,           // the dictionary's codes (n, v, adj ...), or ""
    val etymology: String?,
    val senses: List<RefSense>,
    val text: List<String>,    // the 1899 dictionary: its senses as printed
    val page: Int?,            // the 1899 dictionary: page index in the scan
) {
    companion object {
        const val WIKCIONARIO = "wikc"
        const val ACADEMY_1899 = "drae1899"
        const val WORDNET = "wordnet"
        const val OPENTHESAURUS = "openthes"

        fun parse(source: String, word: String, pos: String, body: String): Article {
            val o = JSONObject(body)
            val senses = o.optJSONArray("senses")
            return Article(
                source = source,
                word = word,
                pos = pos,
                etymology = o.optString("ety").ifEmpty { null },
                senses = (0 until (senses?.length() ?: 0)).map { sense(senses!!.getJSONObject(it)) },
                text = strings(o.optJSONArray("t")),
                page = if (o.has("p")) o.getInt("p") else null,
            )
        }

        private fun sense(o: JSONObject) = RefSense(
            gloss = o.optString("g"),
            labels = o.optString("q").ifEmpty { null },
            example = o.optString("x").ifEmpty { null },
            synonyms = strings(o.optJSONArray("syn")),
            antonyms = strings(o.optJSONArray("ant")),
            broader = strings(o.optJSONArray("up")),
            narrower = strings(o.optJSONArray("down")),
        )

        private fun strings(a: JSONArray?): List<String> =
            if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }
    }
}

/** Free dictionaries on the web, opened in the browser at a word. */
data class OnlineSource(val name: String, val note: String, private val template: String) {
    fun url(word: String): String = template.replace("%s", android.net.Uri.encode(word))
}

val ONLINE_SOURCES = listOf(
    OnlineSource("Diccionario de la lengua española", "The Academy's current dictionary, with synonyms", "https://dle.rae.es/%s"),
    OnlineSource("Tesoro de los diccionarios históricos", "The Academy's historical dictionaries", "https://www.rae.es/tdhle/%s"),
    OnlineSource("Diccionario histórico", "Word histories with dated examples, in progress", "https://www.rae.es/dhle/%s"),
    OnlineSource("WordReference: sinónimos", "Synonyms and antonyms", "https://www.wordreference.com/sinonimos/%s"),
    OnlineSource("WordReference: Spanish to English", "Translations and forum questions", "https://www.wordreference.com/es/en/translation.asp?spen=%s"),
    OnlineSource("Wikcionario", "Current version, in Spanish", "https://es.wiktionary.org/wiki/%s"),
    OnlineSource("Wiktionary", "Current version, in English, with full conjugations", "https://en.wiktionary.org/wiki/%s#Spanish"),
)

/** The scanned page of the 1899 dictionary at the Internet Archive. */
fun academyScanUrl(page: Int): String =
    "https://archive.org/details/diccionariodela00acaduoft/page/n$page/mode/1up"
