package app.spanishreader.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * A bookmarked paragraph. Keyed by work key + chapter ref + paragraph number (row ids change with
 * every library build), like reading positions.
 */
data class Bookmark(
    val workKey: String,      // "gutenberg:2000"
    val chapterRef: String?,
    val n: Int,               // paragraph number within the chapter
    val title: String,        // as the reader's title bar shows it: "Don Quijote · Capítulo II"
    val author: String,
    val at: Long,
) {
    fun same(o: Bookmark) = workKey == o.workKey && chapterRef == o.chapterRef && n == o.n
    val label: String get() = if (n <= 1) title else "$title, ¶ $n"
}

/**
 * Bookmarks, as in the Greek reader and Greek Bible app: kept on the phone (files/bookmarks.json) and,
 * with a GitHub token that can write Contents, in bookmarks.json at the top of [REPO], so a new
 * install gets them back.
 * Every change is committed with [skip ci] (no APK build); a newer copy in the repo replaces the
 * phone's when the phone has nothing unsaved.
 */
class BookmarkStore(context: Context, private val ai: AiSettings) {

    private val file = File(context.filesDir, "bookmarks.json")
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    /** Newest first. */
    var all by mutableStateOf<List<Bookmark>>(emptyList()); private set
    /** Last sync problem, for Settings (null = fine or not tried). */
    var syncError by mutableStateOf<String?>(null); private set

    private var updated = 0L          // when the list last changed (here or in the repo)
    private var dirty = false         // changed here since the last push

    init {
        io.launch {
            lock.withLock { load() }
            sync()
        }
    }

    fun find(workKey: String, chapterRef: String?, n: Int): Bookmark? =
        all.firstOrNull { it.workKey == workKey && it.chapterRef == chapterRef && it.n == n }

    fun add(b: Bookmark, index: Int = 0) {
        if (all.any { it.same(b) }) return
        change(all.toMutableList().apply { add(index.coerceIn(0, size), b) })
    }

    /** Remove; returns where it was, for Undo. */
    fun remove(b: Bookmark): Int {
        val i = all.indexOfFirst { it.same(b) }
        if (i >= 0) change(all.toMutableList().apply { removeAt(i) })
        return i
    }

    private fun change(list: List<Bookmark>) {
        all = list
        updated = System.currentTimeMillis()
        dirty = true
        io.launch { lock.withLock { save() } }
        syncSoon()
    }

    // ---- GitHub ----

    private var pending: Job? = null

    /** Sync after a short pause (changes come in bursts: add, undo, ...). */
    fun syncSoon() {
        pending?.cancel()
        pending = io.launch { delay(1500); sync() }
    }

    suspend fun sync() {
        val token = ai.githubToken
        if (token.isBlank()) return
        val url = "https://api.github.com/repos/$REPO/contents/bookmarks.json"
        lock.withLock {
            try {
                repeat(3) {
                    val (sha, data) = fetch(url, token)
                    if (!dirty) {
                        val theirs = data?.optLong("updated") ?: 0L
                        if (data != null && theirs > updated) {
                            val list = parse(data)
                            withContext(Dispatchers.Main) { all = list }
                            updated = theirs
                            save()
                        }
                        syncError = null
                        return@withLock
                    }
                    val at = updated
                    val code = put(url, token, sha, fileText(at, all))
                    if (code in 200..299) {
                        if (updated == at) { dirty = false; save() }
                        syncError = null
                        return@withLock
                    }
                    if (code != 409 && code != 422) error(httpMessage(code))
                }
            } catch (e: Exception) {
                syncError = e.message ?: e.toString()       // kept on the phone; tried again next time
            }
        }
    }

    private fun httpMessage(code: Int) = when (code) {
        401 -> "GitHub rejected the token."
        403 -> "The token isn't allowed to write to $REPO (it needs Contents: read and write)."
        404 -> "GitHub can't find $REPO with this token."
        else -> "GitHub error $code."
    }

    private fun fetch(url: String, token: String): Pair<String?, JSONObject?> {
        val c = open("$url?t=${System.currentTimeMillis()}", token)
        try {
            val code = c.responseCode
            if (code == 404) return null to null
            if (code !in 200..299) error(httpMessage(code))
            val j = JSONObject(c.inputStream.use { it.readBytes().decodeToString() })
            val text = Base64.getMimeDecoder().decode(j.optString("content")).decodeToString()
            val data = try { JSONObject(text) } catch (e: Exception) { null }
            return j.optString("sha").ifEmpty { null } to data
        } finally {
            c.disconnect()
        }
    }

    private fun put(url: String, token: String, sha: String?, text: String): Int {
        val body = JSONObject()
            .put("message", "Bookmarks (${all.size}) [skip ci]")
            .put("content", Base64.getEncoder().encodeToString(text.toByteArray()))
        if (sha != null) body.put("sha", sha)
        val c = open(url, token)
        try {
            c.requestMethod = "PUT"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            return c.responseCode
        } finally {
            c.disconnect()
        }
    }

    private fun open(url: String, token: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 20_000
        useCaches = false
        setRequestProperty("Authorization", "Bearer $token")
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
    }

    // ---- files ----

    /** The repo file: one bookmark per line, so its history diffs cleanly. */
    private fun fileText(at: Long, list: List<Bookmark>): String =
        "{\"updated\": $at, \"bookmarks\": [\n" +
            list.joinToString(",\n") { "  " + toJson(it).toString() } +
            (if (list.isEmpty()) "" else "\n") + "]}\n"

    private fun toJson(b: Bookmark) = JSONObject()
        .put("w", b.workKey).put("c", b.chapterRef ?: JSONObject.NULL).put("n", b.n)
        .put("t", b.title).put("a", b.author).put("at", b.at)

    private fun parse(o: JSONObject): List<Bookmark> {
        val arr = o.optJSONArray("bookmarks") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val j = arr.optJSONObject(i) ?: return@mapNotNull null
            val w = j.optString("w").ifEmpty { return@mapNotNull null }
            Bookmark(
                workKey = w,
                chapterRef = if (j.isNull("c")) null else j.optString("c"),
                n = j.optInt("n"),
                title = j.optString("t"),
                author = j.optString("a"),
                at = j.optLong("at"),
            )
        }
    }

    private suspend fun load() {
        if (!file.exists()) return
        val o = try { JSONObject(file.readText()) } catch (e: Exception) { return }
        val list = parse(o)
        updated = o.optLong("updated")
        dirty = o.optBoolean("dirty")
        withContext(Dispatchers.Main) { all = list }
    }

    private fun save() {
        val o = JSONObject(fileText(updated, all)).put("dirty", dirty)
        val tmp = File(file.path + ".tmp")
        tmp.writeText(o.toString(1))
        tmp.renameTo(file)
    }

    companion object {
        /** Where bookmarks.json is kept (the library is downloaded from the same repo). */
        const val REPO = "davidhansonc/spanish-reader"
    }
}
