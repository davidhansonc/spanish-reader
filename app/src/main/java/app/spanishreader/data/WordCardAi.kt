package app.spanishreader.data

/** The AI's part in making Anki cards: what a word means where it stands. */
class WordCardAi(private val client: AiClient) {

    data class Answer(val translation: String, val lemma: String, val parsing: String)

    /** One word, as it is meant in its sentence. Null when the answer has no translation in it. */
    suspend fun word(at: InSentence, source: String): Answer? {
        val user = "Text: $source\n\nSentence:\n${marked(at)}\n\nWord (between ** in the sentence): ${at.word}"
        return parseWord(client.complete(WORD, user, maxTokens = 300))
    }

    /** Many words at once, each in its sentence, [LOT] or fewer. The answer has "" for those left out. */
    suspend fun forms(words: List<Item>, source: String): List<String> {
        val user = "Text: $source\n\n" + words.withIndex().joinToString("\n") { (i, w) ->
            "${i + 1}. ${w.at.word} (${w.lemma}, ${w.parsing}): ${marked(w.at)}"
        }
        return parseForms(client.complete(FORMS, user, maxTokens = 4000), words.size)
    }

    data class Item(val at: InSentence, val lemma: String, val parsing: String)

    private fun marked(at: InSentence) =
        at.sentence.substring(0, at.start) + "**" + at.word + "**" + at.sentence.substring(at.end)

    companion object {
        const val LOT = 40

        private const val ROLE = "You are an expert philologist of Spanish in every period: medieval Castilian, " +
            "the Siglo de Oro, and modern Spanish of Spain and the Americas."

        private const val WORD = "$ROLE You are given one word of a Spanish text in its sentence, for a vocabulary card. " +
            "Reply in exactly three lines, each starting with its label, with no Markdown: " +
            "TRANSLATION: what this word (not the whole phrase) means here in English, in the form it has here, in one to six words. " +
            "LEMMA: its dictionary form in modern spelling. " +
            "PARSING: the parsing it has here, in this style: verb, preterite, 3rd person singular; noun, feminine plural; preposition."

        private const val FORMS = "$ROLE You are given a numbered list of words from a Spanish text (word, dictionary form, " +
            "parsing, and its sentence, where the word is between **), for vocabulary cards that teach each word in the form " +
            "it has in the text. For each, give what that word means in its sentence in English, in one to six words, so that " +
            "the form shows: he said; having seen; of the; give it to me. Translate the word only, not the phrase around it, " +
            "and give no alternatives and no notes. Reply with one line for each word and nothing else: its number, a period, " +
            "the translation. Leave no number out."

        fun parseWord(answer: String): Answer? {
            fun line(label: String) = Regex("^\\W*$label\\W*:\\W*(.+?)[\\s*]*$", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))
                .find(answer)?.groupValues?.get(1).orEmpty()
            val t = line("TRANSLATION")
            return if (t.isEmpty()) null else Answer(t.trimEnd('.'), line("LEMMA").trimEnd('.'), line("PARSING").trimEnd('.'))
        }

        fun parseForms(answer: String, count: Int): List<String> {
            val got = HashMap<Int, String>()
            for (l in answer.lines()) {
                val m = Regex("^\\W*(\\d+)[.):]\\W*?(\\S.*?)[\\s*]*$").find(l) ?: continue
                got[m.groupValues[1].toIntOrNull() ?: continue] = m.groupValues[2].trimEnd('.', ';')
            }
            return (1..count).map { got[it].orEmpty() }
        }
    }
}
