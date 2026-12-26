package app.spanishreader.data

/** Which words Words to Anki is asked for. [atMost] 0 = no limit; [chapter] null = the whole book. */
data class WordFilter(
    val forms: Boolean,
    val chapter: Chapter?,
    val atLeast: Int,
    val atMost: Int,
    val countInBook: Boolean,
    val names: Boolean,
)

/** One word or form that would get a card. */
data class WordPick(
    val front: String,         // the dictionary form, or the form in the text
    val word: VocabWord,
    val used: Int,             // of the dictionary word: in the library, or in this book
    val first: Token,
)

data class WordPicks(val new: List<WordPick>, val alreadyThere: Int)

/** The words of one book, by chapter. Reads each part once; call it off the main thread. */
class BookWords(private val library: Library, workId: Long, private val vocab: Vocab, private val dict: Dictionary) {

    val chapters: List<Chapter> = library.chapters(workId)
    private val words = HashMap<Long?, List<UsedWord>>()
    private val forms = HashMap<Long?, List<UsedForm>>()
    private val inBook by lazy { wordsOf(null).associate { it.word.lemma to it.count } }

    private fun tokens(chapter: Chapter?): Sequence<Token> =
        (if (chapter != null) listOf(chapter) else chapters).asSequence().flatMap { Vocab.tokens(it, library.paragraphs(it.id)) }

    private fun wordsOf(chapter: Chapter?) = words.getOrPut(chapter?.id) { vocab.wordsIn(tokens(chapter), dict) }
    private fun formsOf(chapter: Chapter?) = forms.getOrPut(chapter?.id) { vocab.formsIn(tokens(chapter), dict) }

    /** Dictionary forms come most used first, forms in the text in the order they first come. */
    @Synchronized
    fun pick(f: WordFilter, inAnki: AnkiFronts?): WordPicks {
        fun used(w: VocabWord) = if (f.countInBook) inBook[w.lemma] ?: 0 else w.used
        fun wanted(w: VocabWord) = used(w).let { it >= f.atLeast && (f.atMost == 0 || it <= f.atMost) } && (f.names || !w.isName)
        val all = if (f.forms) {
            formsOf(f.chapter).filter { wanted(it.word) }.map { WordPick(it.form, it.word, used(it.word), it.first) }
        } else {
            wordsOf(f.chapter).filter { wanted(it.word) }.map { WordPick(it.word.lemma, it.word, used(it.word), it.first) }
                .sortedByDescending { it.used }
        }
        val have = (if (f.forms) inAnki?.forms else inAnki?.lemmas).orEmpty()
        val new = all.filter { AnkiCards.key(it.front) !in have }
        return WordPicks(new, all.size - new.size)
    }
}
