package app.spanishreader.data

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File

data class Author(
    val id: Long,
    val key: String,           // e.g. "gutenberg:505" (Cervantes)
    val name: String,          // "Cervantes Saavedra, Miguel de" → shown as written in the db
    val years: String?,        // "1547–1616"
    val workCount: Int,
)

data class Work(
    val id: Long,
    val authorId: Long,
    val key: String,           // source:id, e.g. "gutenberg:2000" (Don Quijote)
    val title: String,
    val source: String,        // "gutenberg" (more sources later)
    val form: String,          // "prose", "verse" or "drama"
    val chapterCount: Int,
    val firstChapterId: Long,
) {
    val displayTitle: String get() = title
    /** Verse keeps every line break; prose flows. */
    val isVerse: Boolean get() = form == "verse"
}

data class Chapter(
    val id: Long,
    val workId: Long,
    val ref: String?,          // null when the whole work is one chapter
    val label: String,         // heading as printed, e.g. "Capítulo primero"
    val ord: Int,
    val paragraphCount: Int,
)

data class Paragraph(
    val id: Long,
    val n: Int,                // 1, 2, ... within the chapter
    val text: String,
)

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

    fun authors(): List<Author> = query(
        "$AUTHOR_SELECT GROUP BY a.id ORDER BY a.sort_key",
        map = ::readAuthor,
    )

    fun author(id: Long): Author? = query(
        "$AUTHOR_SELECT WHERE a.id = ? GROUP BY a.id",
        arrayOf(id.toString()),
        ::readAuthor,
    ).firstOrNull()

    fun works(authorId: Long): List<Work> =
        query("$WORK_SELECT WHERE w.author_id = ? ORDER BY w.sort_key", arrayOf(authorId.toString()), ::readWork)

    fun work(id: Long): Work? =
        query("$WORK_SELECT WHERE w.id = ?", arrayOf(id.toString()), ::readWork).firstOrNull()

    fun chapters(workId: Long): List<Chapter> = query(
        """SELECT c.id, c.work_id, c.ref, c.label, c.ord,
                  (SELECT COUNT(*) FROM paragraphs p WHERE p.chapter_id = c.id)
           FROM chapters c WHERE c.work_id = ? ORDER BY c.ord""",
        arrayOf(workId.toString()),
    ) { Chapter(it.getLong(0), it.getLong(1), it.getStringOrNull(2), it.getString(3), it.getInt(4), it.getInt(5)) }

    fun chapterContext(chapterId: Long): ChapterContext? {
        val chapter = query(
            "SELECT id, work_id, ref, label, ord FROM chapters WHERE id = ?",
            arrayOf(chapterId.toString()),
        ) { Chapter(it.getLong(0), it.getLong(1), it.getStringOrNull(2), it.getString(3), it.getInt(4), 0) }
            .firstOrNull() ?: return null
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
        "SELECT id, n, text FROM paragraphs WHERE chapter_id = ? ORDER BY n",
        arrayOf(chapterId.toString()),
    ) { Paragraph(it.getLong(0), it.getInt(1), it.getString(2)) }

    /** Find a chapter by its stable identity (work key + chapter ref). */
    fun findChapter(workKey: String, chapterRef: String?): Long? {
        val sql = "SELECT c.id FROM chapters c JOIN works w ON w.id = c.work_id WHERE w.key = ? AND " +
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
        title = c.getString(3), source = c.getString(4), form = c.getString(5),
        chapterCount = c.getInt(6), firstChapterId = c.getLong(7),
    )

    companion object {
        private const val AUTHOR_SELECT = """
            SELECT a.id, a.key, a.name, a.birth_year, a.death_year, COUNT(w.id)
            FROM authors a JOIN works w ON w.author_id = a.id"""

        private const val WORK_SELECT = """
            SELECT w.id, w.author_id, w.key, w.title, w.source, w.form,
                   (SELECT COUNT(*) FROM chapters c WHERE c.work_id = w.id),
                   (SELECT c.id FROM chapters c WHERE c.work_id = w.id ORDER BY c.ord LIMIT 1)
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
