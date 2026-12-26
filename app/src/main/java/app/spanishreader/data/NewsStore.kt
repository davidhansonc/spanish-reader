package app.spanishreader.data

import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * News articles, fetched straight from the sites' feeds ([NEWS_SOURCES]) and kept on the phone
 * (files/news.json), so they can be read offline. Refreshed every morning by [NewsWorker], and
 * when the app is opened with news older than [STALE_MS]. One instance per process: the worker
 * and the screens share it.
 */
class NewsStore private constructor(context: Context) {

    private val file = AtomicFile(File(context.filesDir, "news.json"))
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var loaded = false

    /** Newest first. */
    var articles by mutableStateOf<List<NewsArticle>>(emptyList()); private set
    /** Links of the articles already opened. */
    var read by mutableStateOf<Set<String>>(emptySet()); private set
    /** When a refresh last brought anything in (epoch ms, 0 = never). */
    var updatedAt by mutableStateOf(0L); private set
    var refreshing by mutableStateOf(false); private set
    /** Sources the last refresh couldn't reach, by name. */
    var failed by mutableStateOf<List<String>>(emptyList()); private set

    fun article(link: String): NewsArticle? = articles.firstOrNull { it.link == link }

    /** Shows the saved news, then refreshes it if it is old. */
    fun start() { io.launch { refresh(force = false) } }

    fun refreshNow() { io.launch { refresh(force = true) } }

    fun markRead(link: String) {
        io.launch {
            lock.withLock {
                load()
                if (link !in read) { read = read + link; save() }
            }
        }
    }

    /** Fetches every feed; returns false if none could be reached. */
    suspend fun refresh(force: Boolean): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            load()
            if (!force && System.currentTimeMillis() - updatedAt in 0 until STALE_MS) return@withLock true
            refreshing = true
            try {
                val results = coroutineScope {
                    NEWS_SOURCES.map { s -> async { s to fetchSource(s) } }.awaitAll()
                }
                failed = results.filter { (_, found) -> found.isEmpty() }.map { (s, _) -> s.name }
                val fresh = results.flatMap { (_, found) -> found }
                if (fresh.isEmpty()) return@withLock false
                // Older articles that have left a feed stay until newer ones push them out.
                // One article can be in several feeds of a site, each adding its topics.
                articles = (fresh + articles).groupBy { it.link }.values
                    .map { same -> same.first().copy(topics = withInternational(same.flatMap { it.topics }.toSet())) }
                    .distinctBy { it.title }        // SINC reprints some of The Conversation's
                    .sortedByDescending { it.published }
                    .groupBy { it.source }.values.flatMap { it.take(KEEP_PER_SOURCE) }
                    .sortedByDescending { it.published }
                read = read intersect articles.map { it.link }.toSet()
                updatedAt = System.currentTimeMillis()
                save()
                true
            } finally {
                refreshing = false
            }
        }
    }

    private fun load() {
        if (loaded) return
        loaded = true
        try {
            val j = JSONObject(file.readFully().decodeToString())
            val known = NEWS_SOURCES.map { it.id }.toSet()
            articles = j.getJSONArray("articles").objects().map(::readArticle).filter { it.source in known }
            read = j.getJSONArray("read").let { a -> (0 until a.length()).map(a::getString).toSet() }
            // Saved before the sources or topics last changed: fetch again right away.
            if (j.optInt("version") == VERSION) updatedAt = j.getLong("updated_at")
        } catch (e: Exception) {
            // Nothing saved yet, or unreadable: the next refresh fetches it again.
        }
    }

    private fun save() {
        val j = JSONObject()
            .put("version", VERSION)
            .put("updated_at", updatedAt)
            .put("read", JSONArray(read.toList()))
            .put("articles", JSONArray(articles.map(::writeArticle)))
        val out = file.startWrite()
        try {
            out.write(j.toString().toByteArray())
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
        }
    }

    private fun writeArticle(a: NewsArticle) = JSONObject()
        .put("source", a.source).put("link", a.link).put("title", a.title).put("author", a.author)
        .put("published", a.published).put("summary", a.summary)
        .put("topics", JSONArray(a.topics.map { it.id }))
        .put("paragraphs", JSONArray(a.paragraphs.map { JSONObject().put("kind", it.kind.toString()).put("text", it.text) }))

    private fun readArticle(j: JSONObject) = NewsArticle(
        source = j.getString("source"), link = j.getString("link"), title = j.getString("title"),
        author = j.getString("author"), published = j.getLong("published"), summary = j.getString("summary"),
        paragraphs = j.getJSONArray("paragraphs").objects().mapIndexed { i, p ->
            Paragraph(i + 1L, i + 1, p.getString("kind").first(), p.getString("text"))
        },
        topics = j.optJSONArray("topics")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty()
            .mapNotNull { id -> NewsTopic.entries.firstOrNull { it.id == id } }.toSet(),
    )

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map(::getJSONObject)

    /** Everything a site's feeds offer now; a feed that fails is left out. */
    private fun fetchSource(s: NewsSource): List<NewsArticle> = s.feeds.flatMap { feed ->
        runCatching {
            val text = fetch(feed.url)
            if (s.id == DEMOCRACY_NOW) {
                democracyNowDays(text, count = 3).flatMap { day ->
                    runCatching { parseDemocracyNow(fetch(democracyNowUrl(day)), day, s.id) }.getOrDefault(emptyList())
                }
            } else {
                parseFeed(text, s.id).map { it.copy(topics = it.topics + feed.topics) }
            }
        }.getOrDefault(emptyList())
    }

    private fun fetch(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "SpanishReader/0.1 (Android feed reader)")
            conn.setRequestProperty("Accept", "application/rss+xml, application/atom+xml, application/xml;q=0.9, */*;q=0.5")
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_FEED_BYTES) throw IOException("The feed is too large")
                }
            }
            return out.toByteArray().decodeToString()     // all the sites use UTF-8
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val STALE_MS = 6 * 60 * 60 * 1000L
        private const val KEEP_PER_SOURCE = 200
        /** Raise this when the sources or topics change. */
        private const val VERSION = 2
        private const val MAX_FEED_BYTES = 10_000_000
        private const val WORK_NAME = "daily-news"
        private val MORNING: LocalTime = LocalTime.of(6, 0)

        @Volatile private var instance: NewsStore? = null

        fun get(context: Context): NewsStore = instance ?: synchronized(this) {
            instance ?: NewsStore(context.applicationContext).also { instance = it }
        }

        /** Fetches the news once a day, around 6 in the morning, or when the phone is next online. */
        fun scheduleDaily(context: Context) {
            val now = ZonedDateTime.now()
            val today = now.with(MORNING)
            val next = if (today.isAfter(now)) today else today.plusDays(1)
            val request = PeriodicWorkRequestBuilder<NewsWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(Duration.between(now, next).toMillis(), TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

/** The daily background refresh. */
class NewsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = when {
        NewsStore.get(applicationContext).refresh(force = true) -> Result.success()
        runAttemptCount < 3 -> Result.retry()
        else -> Result.failure()
    }
}
