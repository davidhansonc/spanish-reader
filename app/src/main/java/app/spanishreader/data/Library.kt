package app.spanishreader.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File

data class Author(
    val id: Long,
    val key: String,           // Gutenberg agent id, e.g. "505" (Cervantes)
    val name: String,          // display form, "Miguel de Cervantes Saavedra"
    val years: String?,        // "1547–1616"
    val workCount: Int,
)

data class Work(
    val id: Long,
    val authorId: Long,
    val key: String,           // source:id, e.g. "gutenberg:2000" (Don Quijote)
    val title: String,
    val subtitle: String?,
    val source: String,        // "gutenberg" (more sources later)
    val chapterCount: Int,
    val firstChapterId: Long,
    val authorName: String,
    val collection: String,    // "library" (written in Spanish) or "learners" (graded readers, school editions)
) {
    val displayTitle: String get() = title
}

data class Chapter(
    val id: Long,
    val workId: Long,
    val ref: String?,          // "1", "2", ... (position in the work)
    val part: String?,         // e.g. "Segunda parte"
    val label: String,         // e.g. "Capítulo II"
    val title: String?,        // e.g. "Que trata de la condición..."
    val ord: Int,
    val paragraphCount: Int,
) {
    /** "Segunda parte · Capítulo II": tells chapters of the same name apart. */
    val fullLabel: String get() = listOfNotNull(part, label).joinToString(" · ")

    /** [fullLabel] beside the title of [work], which some books repeat as the name of the part. */
    fun labelIn(work: Work): String = if (part == work.title) label else fullLabel
}

data class Paragraph(
    val id: Long,
    val n: Int,                // 1, 2, ... within the chapter
    val kind: Char,            // 'p' prose, 'v' verse (keeps line breaks), 'h' subheading
    val text: String,
) {
    val isVerse: Boolean get() = kind == 'v'
    val isHeading: Boolean get() = kind == 'h'
}

/** A chapter plus what the reader screen needs around it. */
data class ChapterContext(
    val chapter: Chapter,
    val work: Work,
    val authorName: String,
    val prevChapterId: Long?,
    val nextChapterId: Long?,
)

/**
 * Read-only access to spanish.db (built by pipeline/build_db.py).
 * Row ids change on every rebuild, so anything saved across launches
 * (bookmarks, reading position) is keyed by work key + chapter ref + paragraph number instead.
 */
class Library private constructor(private val db: SQLiteDatabase) {

    fun close() = db.close()

    fun meta(key: String): String? =
        query("SELECT value FROM meta WHERE key = ?", arrayOf(key)) { it.getString(0) }.firstOrNull()

    /** Authors of the main library; learner books are listed separately. */
    fun authors(): List<Author> = query(
        "$AUTHOR_SELECT WHERE w.collection = 'library' GROUP BY a.id ORDER BY a.sort_key",
        map = ::readAuthor,
    )

    fun author(id: Long): Author? = query(
        "$AUTHOR_SELECT WHERE a.id = ? GROUP BY a.id",
        arrayOf(id.toString()),
        ::readAuthor,
    ).firstOrNull()

    fun works(authorId: Long): List<Work> = query(
        "$WORK_SELECT WHERE w.author_id = ? AND w.collection = 'library' ORDER BY w.sort_key",
        arrayOf(authorId.toString()),
        ::readWork,
    )

    /** Graded readers and school editions, by title. */
    fun learnerWorks(): List<Work> =
        query("$WORK_SELECT WHERE w.collection = 'learners' ORDER BY w.sort_key", map = ::readWork)

    /** Every work, both collections, by title: for searching titles from the home screen. */
    fun allWorks(): List<Work> =
        query("$WORK_SELECT ORDER BY w.sort_key", map = ::readWork)

    fun work(id: Long): Work? =
        query("$WORK_SELECT WHERE w.id = ?", arrayOf(id.toString()), ::readWork).firstOrNull()

    fun chapters(workId: Long): List<Chapter> = query(
        """SELECT c.id, c.work_id, c.ref, c.part, c.label, c.title, c.ord,
                  (SELECT COUNT(*) FROM paragraphs p WHERE p.chapter_id = c.id)
           FROM chapters c WHERE c.work_id = ? ORDER BY c.ord""",
        arrayOf(workId.toString()),
        ::readChapter,
    )

    fun chapterContext(chapterId: Long): ChapterContext? {
        val chapter = query(
            "SELECT id, work_id, ref, part, label, title, ord, 0 FROM chapters WHERE id = ?",
            arrayOf(chapterId.toString()),
            ::readChapter,
        ).firstOrNull() ?: return null
        val work = work(chapter.workId) ?: return null
        val author = author(work.authorId)
        fun sibling(ord: Int): Long? = query(
            "SELECT id FROM chapters WHERE work_id = ? AND ord = ?",
            arrayOf(chapter.workId.toString(), ord.toString()),
        ) { it.getLong(0) }.firstOrNull()
        return ChapterContext(
            chapter = chapter,
            work = work,
            authorName = author?.name ?: "",
            prevChapterId = sibling(chapter.ord - 1),
            nextChapterId = sibling(chapter.ord + 1),
        )
    }

    fun paragraphs(chapterId: Long): List<Paragraph> = query(
        "SELECT id, n, kind, text FROM paragraphs WHERE chapter_id = ? ORDER BY n",
        arrayOf(chapterId.toString()),
    ) { Paragraph(it.getLong(0), it.getInt(1), it.getString(2).firstOrNull() ?: 'p', it.getString(3)) }

    /** Find a chapter by its stable identity (work key + chapter ref). */
    fun findChapter(workKey: String, chapterRef: String?): Long? {
        val sql = "SELECT c.id FROM chapters c JOIN works w ON w.id = c.work_id WHERE $WORK_KEY = ? AND " +
            if (chapterRef == null) "c.ref IS NULL" else "c.ref = ?"
        val args = if (chapterRef == null) arrayOf(workKey) else arrayOf(workKey, chapterRef)
        return query(sql, args) { it.getLong(0) }.firstOrNull()
    }

    private fun <T> query(sql: String, args: Array<String>? = null, map: (Cursor) -> T): List<T> =
        db.rawQuery(sql, args).use { c ->
            buildList { while (c.moveToNext()) add(map(c)) }
        }

    private fun readAuthor(c: Cursor) = Author(
        id = c.getLong(0), key = c.getString(1), name = c.getString(2),
        years = years(c.getIntOrNull(3), c.getIntOrNull(4)), workCount = c.getInt(5),
    )

    private fun readWork(c: Cursor) = Work(
        id = c.getLong(0), authorId = c.getLong(1), key = c.getString(2),
        title = c.getString(3), subtitle = c.getStringOrNull(4), source = SOURCE,
        chapterCount = c.getInt(5), firstChapterId = c.getLong(6),
        authorName = c.getString(7), collection = c.getString(8),
    )

    private fun readChapter(c: Cursor) = Chapter(
        id = c.getLong(0), workId = c.getLong(1), ref = c.getStringOrNull(2), part = c.getStringOrNull(3),
        label = c.getString(4), title = c.getStringOrNull(5), ord = c.getInt(6), paragraphCount = c.getInt(7),
    )

    companion object {
        /** Only Project Gutenberg so far; works are keyed "gutenberg:<ebook number>". */
        private const val SOURCE = "gutenberg"
        private const val WORK_KEY = "('$SOURCE:' || w.pg_id)"

        private const val AUTHOR_SELECT = """
            SELECT a.id, a.pg_agent, a.name, a.birth, a.death, COUNT(w.id)
            FROM authors a JOIN works w ON w.author_id = a.id"""

        private const val WORK_SELECT = """
            SELECT w.id, w.author_id, $WORK_KEY, w.title, w.subtitle,
                   (SELECT COUNT(*) FROM chapters c WHERE c.work_id = w.id),
                   (SELECT c.id FROM chapters c WHERE c.work_id = w.id ORDER BY c.ord LIMIT 1),
                   (SELECT a.name FROM authors a WHERE a.id = w.author_id), w.collection
            FROM works w"""

        private fun years(born: Int?, died: Int?): String? = when {
            born == null && died == null -> null
            else -> "${born ?: "?"}–${died ?: ""}"
        }

        fun open(file: File): Library = Library(
            SQLiteDatabase.openDatabase(
                file.path, null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            ),
        )
    }
}

private fun Cursor.getStringOrNull(i: Int): String? = if (isNull(i)) null else getString(i)
private fun Cursor.getIntOrNull(i: Int): Int? = if (isNull(i)) null else getInt(i)
