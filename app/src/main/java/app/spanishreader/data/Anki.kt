package app.spanishreader.data

import android.content.ContentProviderClient
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.DeadObjectException
import java.util.TreeMap

/** One note for Anki: two cards, front -> back and back -> front. Both sides are HTML. */
data class AnkiNote(val front: String, val back: String, val tags: String)

data class AnkiResult(val added: Int, val alreadyThere: Int, val error: String?)

/**
 * The words that already have a card: [lemmas] from cards of dictionary forms, [forms] every word with a
 * card of either kind, both as [AnkiCards.key] writes them.
 */
data class AnkiFronts(val lemmas: Set<String>, val forms: Set<String>)

/**
 * Adds cards to AnkiDroid through its content provider (FlashCardsContract, the one its AddContentApi uses),
 * as the Greek Bible app does. Needs AnkiDroid's permission, asked for once ([PERMISSION]).
 * All calls block: use them off the main thread.
 */
class Anki(private val context: Context) {

    val isInstalled: Boolean
        get() = try {
            context.packageManager.getPackageInfo(PACKAGE, 0); true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }

    val isPermitted: Boolean
        get() = context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Every deck's full name ("Spanish::Don Quijote"), in alphabetical order. */
    fun decks(): List<String> = provider { cp -> decks(cp).keys.sortedBy { it.lowercase() } }

    fun fronts(): AnkiFronts = provider { cp ->
        val lemmas = HashSet<String>()
        val forms = HashSet<String>()
        for (front in fronts(cp)) {
            val word = AnkiCards.wordOf(front)
            forms += word
            if (!AnkiCards.isForm(front)) lemmas += word
        }
        AnkiFronts(lemmas, forms)
    }

    /**
     * Adds [notes] to [deck], made if it isn't there. A note whose front is already in Anki is left out.
     * They go in with one bulkInsert straight into the deck, as AddContentApi does: one insert per note puts the
     * cards in the note type's remembered deck first, and AnkiDroid crashes if that deck no longer exists.
     */
    fun add(notes: List<AnkiNote>, deck: String): AnkiResult = provider { cp ->
        val model = model(cp) ?: makeModel(cp)
        val have = fronts(cp).mapTo(HashSet(), AnkiCards::plain)
        val new = notes.filter { have.add(AnkiCards.plain(it.front)) }
        val there = notes.size - new.size
        if (new.isEmpty()) return@provider AnkiResult(0, there, null)

        val deckId = decks(cp).entries.firstOrNull { it.key.equals(deck, ignoreCase = true) }?.value ?: makeDeck(cp, deck)
        val rows = new.map {
            ContentValues().apply {
                put("mid", model.id)
                put("flds", (listOf(it.front, it.back) + List((model.fields - 2).coerceAtLeast(0)) { "" }).joinToString("\u001f"))
                put("tags", it.tags)
            }
        }
        val into = uri("notes").buildUpon().appendQueryParameter("deckId", deckId.toString()).build()
        // In lots: a book's worth of cards at once is more than one call between apps can carry.
        var added = 0
        try {
            for (lot in rows.chunked(LOT)) added += cp.bulkInsert(into, lot.toTypedArray())
            AnkiResult(added, there, null)
        } catch (e: Exception) {
            AnkiResult(added, there, message(e))
        }
    }

    private fun <T> provider(block: (ContentProviderClient) -> T): T {
        // Held "unstable": if AnkiDroid stops, calls throw instead of Android closing this app along with it.
        val cp = context.contentResolver.acquireUnstableContentProviderClient(AUTHORITY)
            ?: throw IllegalStateException("AnkiDroid isn’t available")
        return cp.use(block)
    }

    private data class Model(val id: Long, val fields: Int)

    private fun model(cp: ContentProviderClient): Model? =
        cp.query(uri("models"), arrayOf("_id", "name", "field_names"), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == NOTE_TYPE) return@use Model(c.getLong(0), c.getString(2).split('\u001f').size)
            }
            null
        }

    /** The app's own note type, made the first time: the model with its fields, then its two card templates. */
    private fun makeModel(cp: ContentProviderClient): Model {
        val made = cp.insert(uri("models"), ContentValues().apply {
            put("name", NOTE_TYPE)
            put("field_names", "Front\u001fBack")
            put("num_cards", 1)                 // the second is added below: two that start out the same are refused
            put("css", AnkiCards.CSS)
        }) ?: throw IllegalStateException("Couldn’t make the note type $NOTE_TYPE")
        cp.update(
            made.buildUpon().appendPath("templates").appendPath("0").build(),
            template("Card 1", AnkiCards.QUESTION, AnkiCards.ANSWER), null, null,
        )
        val second = template("Card 2", AnkiCards.REVERSE_QUESTION, AnkiCards.REVERSE_ANSWER).apply {
            put("browser_question_format", "")  // AnkiDroid wants these two as well
            put("browser_answer_format", "")
        }
        cp.insert(made.buildUpon().appendPath("templates").build(), second)
            ?: throw IllegalStateException("Couldn’t add the second card to the note type")
        return Model(made.lastPathSegment!!.toLong(), 2)
    }

    private fun template(name: String, question: String, answer: String) = ContentValues().apply {
        put("card_template_name", name)
        put("question_format", question)
        put("answer_format", answer)
    }

    private fun decks(cp: ContentProviderClient): Map<String, Long> {
        val out = TreeMap<String, Long>()
        cp.query(uri("decks"), arrayOf("deck_id", "deck_name"), null, null, null)?.use { c ->
            while (c.moveToNext()) out[c.getString(1)] = c.getLong(0)
        }
        return out
    }

    private fun makeDeck(cp: ContentProviderClient, name: String): Long =
        cp.insert(uri("decks"), ContentValues().apply { put("deck_name", name) })?.lastPathSegment?.toLong()
            ?: throw IllegalStateException("Couldn’t make the deck $name")

    /** The first field of every note of the app's note type. */
    private fun fronts(cp: ContentProviderClient): List<String> =
        cp.query(uri("notes"), arrayOf("_id", "flds"), "\"note:$NOTE_TYPE\"", null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(c.getString(1).substringBefore('\u001f')) }
        }.orEmpty()

    private fun uri(path: String): Uri = Uri.parse("content://$AUTHORITY/$path")

    companion object {
        const val PERMISSION = "com.ichi2.anki.permission.READ_WRITE_DATABASE"
        const val NOTE_TYPE = "Spanish Reader word"
        private const val PACKAGE = "com.ichi2.anki"
        private const val AUTHORITY = "com.ichi2.anki.flashcards"
        private const val LOT = 100

        fun message(e: Throwable): String = when (e) {
            is SecurityException -> "AnkiDroid hasn’t given this app permission."
            is DeadObjectException -> "AnkiDroid stopped. Open AnkiDroid once, then add again."
            else -> e.message ?: e.javaClass.simpleName
        }
    }
}
