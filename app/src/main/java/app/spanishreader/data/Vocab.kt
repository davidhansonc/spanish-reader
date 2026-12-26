package app.spanishreader.data

import java.io.BufferedReader
import java.util.Locale

/** A dictionary word: what it is used as, most often first, and how often it is used in the whole library. */
class VocabWord(val lemma: String, val pos: List<String>, val used: Int, val isName: Boolean)

/** A word in a text: the paragraph it is in and where. */
data class Token(val chapter: Chapter, val paragraph: Paragraph, val start: Int, val end: Int) {
    val text: String get() = paragraph.text.substring(start, end)
}

/** A dictionary word used in a book or chapter: how often there, and where first. */
class UsedWord(val word: VocabWord, val first: Token) {
    var count = 0
}

/** A form as it stands in the text (dijo), with the dictionary word it belongs to and where it first comes. */
class UsedForm(val form: String, val word: VocabWord, val first: Token)

/**
 * Which dictionary word each form belongs to, and how often the words are used: vocab.tsv, built from the whole
 * library by pipeline/build_vocab.py. A form that could be several words (vino) is taken for the likeliest one.
 */
class Vocab private constructor(private val words: List<VocabWord>, private val byForm: Map<String, VocabWord>) {

    private val byLemma = words.associateBy { it.lemma }
    private val rare = HashMap<String, VocabWord?>()      // looked up in the dictionary: forms seldom used

    /** The dictionary word [form] most likely is, or null when nothing is known of it. */
    fun wordOf(form: String, dict: Dictionary): VocabWord? {
        val f = form.lowercase(Locale.ROOT)
        byForm[f]?.let { return it }
        return synchronized(rare) {
            rare.getOrPut(f) {
                val r = dict.lookup(form)
                val (lemma, pos) = r.analyses.firstOrNull()?.let { it.lemma to it.pos }
                    ?: r.headwords.firstOrNull()?.let { it.word to it.pos }
                    ?: return@getOrPut null
                byLemma[lemma] ?: VocabWord(lemma, listOf(pos), 1, pos == "prop")
            }
        }
    }

    /** How many words are used more often than [times] in the library: those a limit leaves out. */
    fun commonerThan(times: Int): Int = words.count { it.used > times && !it.isName }

    /** The words of a text, in the order they first come. */
    fun wordsIn(tokens: Sequence<Token>, dict: Dictionary): List<UsedWord> {
        val out = LinkedHashMap<String, UsedWord>()
        for (t in tokens) {
            val w = wordOf(t.text, dict) ?: continue
            out.getOrPut(w.lemma) { UsedWord(w, t) }.count++
        }
        return out.values.toList()
    }

    /** The forms in a text, each once, where it first comes. */
    fun formsIn(tokens: Sequence<Token>, dict: Dictionary): List<UsedForm> {
        val out = LinkedHashMap<String, UsedForm>()
        for (t in tokens) {
            val f = t.text.lowercase(Locale.ROOT)
            if (f in out) continue
            val w = wordOf(t.text, dict) ?: continue
            out[f] = UsedForm(if (w.isName) t.text else f, w, t)
        }
        return out.values.toList()
    }

    companion object {
        const val ASSET = "vocab.tsv"

        /** A word: letters only, as pipeline/build_vocab.py counts them. */
        private val WORD = Regex("\\p{L}+")

        fun tokens(chapter: Chapter, paragraphs: List<Paragraph>): Sequence<Token> =
            paragraphs.asSequence().flatMap { p ->
                WORD.findAll(p.text).map { Token(chapter, p, it.range.first, it.range.last + 1) }
            }

        fun read(reader: BufferedReader): Vocab {
            val words = ArrayList<VocabWord>(50_000)
            val byForm = HashMap<String, VocabWord>(170_000)
            reader.forEachLine { line ->
                val c = line.split('\t')
                if (c.size < 5) return@forEachLine
                val w = VocabWord(c[0], c[1].split(','), c[2].toInt(), c[3] == "1")
                words += w
                // Each form is the number of letters it shares with the lemma (base 36), then the rest.
                if (c[4].isNotEmpty()) for (f in c[4].split(' ')) {
                    byForm[w.lemma.substring(0, Character.digit(f[0], 36)) + f.substring(1)] = w
                }
            }
            return Vocab(words, byForm)
        }

        /**
         * The sentence around [start]..[end] of [text], for the front of a card. A long one is cut
         * to about [max] letters around the word, with … where something is left out.
         */
        fun sentenceAround(text: String, start: Int, end: Int, max: Int = 280): InSentence {
            var a = 0
            for (m in SENTENCE_END.findAll(text)) {
                if (m.range.last + 1 > start) break
                a = m.range.last + 1
            }
            var b = SENTENCE_END.find(text, end)?.let { it.range.first + it.value.trimEnd().length } ?: text.length
            while (a < start && text[a].isWhitespace()) a++
            while (b > end && text[b - 1].isWhitespace()) b--
            var before = ""
            var after = ""
            if (b - a > max) {
                val side = (max - (end - start)) / 2
                // What one side doesn't need, the other can have.
                val left = maxOf(side, max - (end - start) - (b - end))
                val right = maxOf(side, max - (end - start) - (start - a))
                if (start - a > left) {
                    a = cutBefore(text, start - left, start)
                    before = "… "
                }
                if (b - end > right) {
                    b = cutAfter(text, end + right, end)
                    after = " …"
                }
            }
            val clean = { s: String -> s.replace(Regex("\\s+"), " ") }
            val head = before + clean(text.substring(a, start))
            val word = text.substring(start, end)
            return InSentence(head + word + clean(text.substring(end, b)) + after, head.length, head.length + word.length)
        }

        // A stop, with any closing quotes, then a space and a capital, perhaps after an opening mark
        // ("—¿Quién? —dijo él" goes on). Not after D., Sr., Vd. and the like.
        private val SENTENCE_END = Regex(
            "(?<!\\b(?:\\p{Lu}|[DS]ra?|[DS]res?|Vds?|Vmd?|Ud|Uds|Dña|Dn|Sto|Sta|Excmo|Ilmo|cap|pág|etc))[.!?…]+[»”\"’)]*\\s+(?=[\\s¿¡«“\"'(—–-]*\\p{Lu})",
        )

        /** The first word starting at or after [i], but not past [limit]. */
        private fun cutBefore(t: String, i: Int, limit: Int): Int {
            var k = i
            while (k < limit && !(t[k].isLetter() && !t[k - 1].isLetter())) k++
            return k
        }

        /** The end of the last word ending at or before [i], but not before [limit]. */
        private fun cutAfter(t: String, i: Int, limit: Int): Int {
            var k = i
            while (k > limit && !(t[k - 1].isLetter() && !t[k].isLetter())) k--
            return k
        }
    }
}
