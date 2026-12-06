package app.spanishreader.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

/** Contents of manifest.json published by .github/workflows/build-library.yml. */
data class LibraryManifest(
    val version: Long,
    val url: String,
    val sha256: String,
    val size: Long,           // bytes of spanish.db.gz
    val dbSize: Long,         // bytes of spanish.db once unpacked
    val schemaVersion: Int,
    val corpusVersions: String,
) {
    val sizeMb: Long get() = size / 1_000_000
}

/**
 * Puts a database (spanish.db, or dictionary.db for the offline dictionary) in
 * the app's files folder, either from a database bundled in assets (handy during
 * development) or by downloading the published release.
 * New databases are written beside the old one and renamed over it, so a
 * failed download never leaves a broken library.
 */
class LibraryInstaller(
    private val context: Context,
    private val dbName: String = DB_NAME,
    /** GitHub token for a private repository's release files; blank for a public one. */
    private val githubToken: () -> String = { "" },
) {

    val dbFile = File(context.filesDir, dbName)
    private val partFile = File(context.filesDir, "$dbName.gz.part")
    private val tmpFile = File(context.filesDir, "$dbName.tmp")

    fun isInstalled(): Boolean = dbFile.exists()

    fun hasBundledDb(): Boolean = try {
        context.assets.open(dbName).close(); true
    } catch (e: IOException) {
        false
    }

    suspend fun installBundled() = withContext(Dispatchers.IO) {
        context.assets.open(dbName).use { input ->
            tmpFile.outputStream().use { input.copyTo(it, BUFFER) }
        }
        commit()
    }

    suspend fun fetchManifest(url: String): LibraryManifest = withContext(Dispatchers.IO) {
        val text = open(url).inputStream.bufferedReader().use { it.readText() }
        val j = JSONObject(text)
        LibraryManifest(
            version = j.getLong("version"),
            url = j.getString("url"),
            sha256 = j.getString("sha256").lowercase(),
            size = j.getLong("size"),
            dbSize = j.optLong("db_size"),
            schemaVersion = j.optInt("schema_version", 1),
            corpusVersions = j.optString("corpus_versions"),
        )
    }

    /**
     * Downloads and unpacks the database to a temporary file. Call [commit]
     * afterwards (with the current Library closed) to swap it in.
     */
    suspend fun download(manifest: LibraryManifest, onProgress: (Float) -> Unit) =
        withContext(Dispatchers.IO) {
            val free = context.filesDir.usableSpace
            if (free < manifest.size + manifest.dbSize + SPACE_MARGIN) {
                throw IOException("Not enough storage: need about ${(manifest.size + manifest.dbSize) / 1_000_000} MB free")
            }
            val digest = MessageDigest.getInstance("SHA-256")
            val conn = open(manifest.url)
            try {
                DigestInputStream(conn.inputStream.buffered(BUFFER), digest).use { input ->
                    partFile.outputStream().use { out ->
                        val buf = ByteArray(BUFFER)
                        var done = 0L
                        while (true) {
                            ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            onProgress((done.toFloat() / manifest.size).coerceIn(0f, 1f))
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual != manifest.sha256) {
                partFile.delete()
                throw IOException("Download was corrupted (checksum mismatch). Please try again.")
            }
            GZIPInputStream(partFile.inputStream().buffered(BUFFER)).use { input ->
                tmpFile.outputStream().use { input.copyTo(it, BUFFER) }
            }
            partFile.delete()
        }

    /** Replace the database with the freshly written temp file. It must be closed. */
    fun commit() {
        if (!tmpFile.renameTo(dbFile)) {
            dbFile.delete()
            if (!tmpFile.renameTo(dbFile)) throw IOException("Could not install the library file")
        }
    }

    fun cleanUp() {
        partFile.delete()
        tmpFile.delete()
    }

    /**
     * Opens [url]. A github.com release-file URL is fetched through the GitHub API
     * with the token when one is set, since a private repository's release files
     * can't be downloaded without it.
     */
    private fun open(url: String): HttpURLConnection {
        val token = githubToken().trim()
        val m = RELEASE_FILE.matchEntire(url)
        if (token.isNotEmpty() && m != null) {
            val (owner, repo, tag, name) = m.destructured
            return openReleaseAsset(owner, repo, tag, name, token)
        }
        return connect(url, emptyMap(), followRedirects = true)
    }

    private fun openReleaseAsset(owner: String, repo: String, tag: String, name: String, token: String): HttpURLConnection {
        val auth = mapOf("Authorization" to "Bearer $token", "X-GitHub-Api-Version" to "2022-11-28")
        val release = connect(
            "$API/repos/$owner/$repo/releases/tags/$tag",
            auth + ("Accept" to "application/vnd.github+json"),
            followRedirects = true,
        ).let { c -> try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() } }
        val assets = JSONObject(release).getJSONArray("assets")
        val id = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.getString("name") == name }?.getLong("id")
            ?: throw IOException("The \"$tag\" release has no file named $name")
        // The API answers with a redirect to a signed storage URL, which must be
        // fetched without the GitHub token.
        val c = connect(
            "$API/repos/$owner/$repo/releases/assets/$id",
            auth + ("Accept" to "application/octet-stream"),
            followRedirects = false,
        )
        if (c.responseCode in 200..299) return c
        val location = c.getHeaderField("Location")
        c.disconnect()
        if (location.isNullOrEmpty()) throw IOException("GitHub gave no download address for $name")
        return connect(location, emptyMap(), followRedirects = true)
    }

    private fun connect(url: String, headers: Map<String, String>, followRedirects: Boolean): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = followRedirects
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        val code = conn.responseCode
        if (code !in 200..299 && !(code in 300..399 && !followRedirects)) {
            conn.disconnect()
            val hint = when (code) {
                401 -> " The GitHub token was rejected; check it in Settings."
                404 -> if (headers.isEmpty()) " If the repository is private, add a GitHub token." else
                    " Check that the token can read this repository."
                else -> ""
            }
            throw IOException("Server returned HTTP $code for ${url.substringBefore('?')}.$hint")
        }
        return conn
    }

    companion object {
        const val DB_NAME = "spanish.db"
        private const val API = "https://api.github.com"
        private val RELEASE_FILE = Regex("https://github\\.com/([^/]+)/([^/]+)/releases/download/([^/]+)/([^/?]+)")
        private const val BUFFER = 64 * 1024
        private const val SPACE_MARGIN = 50_000_000L
    }
}
