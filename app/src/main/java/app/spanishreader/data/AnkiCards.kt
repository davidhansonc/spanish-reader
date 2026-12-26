package app.spanishreader.data

import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

/** A place in the library, as saved places are kept: work key + chapter ref + paragraph number. */
data class PlaceLink(val workKey: String, val chapterRef: String?, val n: Int) {
    /** spanishreader://open?work=gutenberg:2000&ch=2&n=5 (the reference on a card opens it, see MainActivity). */
    override fun toString(): String =
        "$SCHEME://open?work=${enc(workKey)}" + (chapterRef?.let { "&ch=${enc(it)}" } ?: "") + "&n=$n"

    companion object {
        const val SCHEME = "spanishreader"

        fun parse(link: String): PlaceLink? {
            if (!link.startsWith("$SCHEME://open?")) return null
            val q = link.substringAfter('?').split('&').associate {
                it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
            }
            val work = q["work"]?.ifEmpty { null } ?: return null
            return PlaceLink(work, q["ch"]?.ifEmpty { null }, q["n"]?.toIntOrNull() ?: 0)
        }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("%3A", ":")
    }
}

/** A word where it stands: its sentence, and which part of the sentence is the word. */
data class InSentence(val sentence: String, val start: Int, val end: Int) {
    val word: String get() = sentence.substring(start, end)
}

/**
 * What is written on the cards, as on the Greek Bible app's word cards. The reference is a link: to the place
 * in this app ([PlaceLink]), or to a news article's own page.
 */
object AnkiCards {
    // Two cards for each note: word -> meaning and meaning -> word. The second leaves out the reference.
    const val QUESTION = "{{Front}}"
    const val ANSWER = "{{FrontSide}}<hr id=answer>{{Back}}"
    const val REVERSE_QUESTION = "<style>.src{display:none}</style>{{Back}}"
    const val REVERSE_ANSWER = "{{Back}}<hr id=answer>{{Front}}"
    const val CSS =
        ".card{font-family:\"Noto Serif\",\"Times New Roman\",serif;font-size:24px;text-align:center;color:#111;background:#fff}\n" +
            ".nightMode .card,.card.nightMode{color:#eee;background:#1e1e1e}\n.w{font-size:36px}\n" +
            ".ctx{font-size:18px;margin-top:14px;opacity:.75}\n.p{font-size:16px;margin-top:10px;opacity:.75}\n" +
            ".src{font-size:14px;margin-top:10px;opacity:.55}"

    /** A card for a word in the form it has in the text: its sentence on the front, what it means there on the back. */
    fun form(word: String, at: InSentence, translation: String, parsing: String, source: String, link: String) = AnkiNote(
        front = "<div class=\"w\">${esc(word)}</div>" + FORM_MARK +
            esc(at.sentence.substring(0, at.start)) + "<b>" + esc(at.word) + "</b>" + esc(at.sentence.substring(at.end)) + "</div>",
        back = esc(translation) + part("p", esc(parsing)) + src(source, link),
        tags = "spanish-reader form",
    )

    /** A card for a dictionary form. */
    fun lemma(lemma: String, gloss: String, grammar: String, source: String, link: String?) = AnkiNote(
        front = "<div class=\"w\">${esc(lemma)}</div>",
        back = esc(gloss) + part("p", esc(grammar)) + src(source, link),
        tags = "spanish-reader lemma",
    )

    private const val FORM_MARK = "<div class=\"ctx\">"

    fun isForm(front: String) = FORM_MARK in front

    /** The word on the front of a card, as [key] writes it. */
    fun wordOf(front: String): String = key(unesc(plain(front.substringBefore(FORM_MARK))))

    fun key(word: String): String = word.trim().lowercase(Locale.ROOT)

    /** A field without its tags, to tell whether two are the same. */
    fun plain(field: String): String = field.replace(Regex("<[^>]*>"), "").trim()

    private fun part(cls: String, html: String) = if (html.isBlank()) "" else "<div class=\"$cls\">$html</div>"

    private fun src(source: String, link: String?) =
        part("src", if (link == null) esc(source) else "<a href=\"${esc(link)}\">${esc(source)}</a>")

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun unesc(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
}

/** What the Anki sheets remember: decks, and the last choices in Words to Anki. */
class AnkiPrefs(context: android.content.Context) {
    private val prefs = context.getSharedPreferences("anki", android.content.Context.MODE_PRIVATE)

    /** The deck of a book's cards: the one chosen for every book, else for this one, else a new one named after it. */
    fun deck(workKey: String, title: String): String =
        prefs.getString("deck_all", null)
            ?: prefs.getString("deck|$workKey", null)
            ?: "Spanish::${title.replace(Regex("::+"), ":").trim()}"

    val oneDeck: Boolean get() = prefs.contains("deck_all")

    fun saveDeck(workKey: String, deck: String, everyBook: Boolean) = prefs.edit().apply {
        if (everyBook) putString("deck_all", deck) else { remove("deck_all"); putString("deck|$workKey", deck) }
    }.apply()

    var forms: Boolean
        get() = prefs.getBoolean("forms", false)
        set(v) = prefs.edit().putBoolean("forms", v).apply()
    var atLeast: Int
        get() = prefs.getInt("at_least", 1)
        set(v) = prefs.edit().putInt("at_least", v).apply()
    /** 0 = any number of times. */
    var atMost: Int
        get() = prefs.getInt("at_most", DEFAULT_AT_MOST)
        set(v) = prefs.edit().putInt("at_most", v).apply()
    var countInBook: Boolean
        get() = prefs.getBoolean("in_book", false)
        set(v) = prefs.edit().putBoolean("in_book", v).apply()
    var names: Boolean
        get() = prefs.getBoolean("names", false)
        set(v) = prefs.edit().putBoolean("names", v).apply()

    private companion object {
        /** Leaves out about the two thousand most common words of the library. */
        const val DEFAULT_AT_MOST = 2000
    }
}
