package app.spanishreader.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant

/**
 * A file on the phone (Documents, Downloads, ...) holding the Anthropic and Google API keys, model and GitHub
 * token, as in the Greek reader. The app's own storage is erased on uninstall; this file is not.
 * Save it once: the app keeps write access and rewrites it whenever the keys change. After a
 * reinstall, Restore reads it back (and keeps it up to date again).
 *
 * Restore also takes the Greek reader's backup file ("app": "greek-reader") for its API key, model
 * and GitHub token, but never writes to that file: it belongs to the other app.
 *
 * The file is plain JSON: the token and key are in clear text.
 */
class KeysBackup(private val context: Context, private val ai: AiSettings) {

    private val prefs = context.getSharedPreferences(AiSettings.PREFS, Context.MODE_PRIVATE)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The file being kept up to date, if any. */
    val uri: Uri? get() = prefs.getString(URI, null)?.let(Uri::parse)

    /** The file's name as the file picker shows it ("spanish-reader-keys.json"). */
    fun fileName(u: Uri? = uri): String? {
        u ?: return null
        return try {
            context.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: u.lastPathSegment
        } catch (e: Exception) {
            u.lastPathSegment
        }
    }

    fun json(): String = JSONObject()
        .put("app", APP)
        .put("saved", Instant.now().toString())
        .put(
            "settings",
            JSONObject()
                .put("apiKey", ai.apiKey)
                .put("model", ai.model)
                .put("ghToken", ai.githubToken)
                .put("googleKey", ai.googleKey),
        )
        .toString(1)

    /** Write the keys to a file just chosen with the system's "create document" picker, and keep it. */
    suspend fun saveTo(u: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            write(u)
            keep(u)
            fileName(u) ?: "the file"
        }
    }

    /** Rewrite the kept file, if there is one (call after the keys change). Runs in the background. */
    fun updateLater() {
        val u = uri ?: return
        io.launch { runCatching { write(u) } }
    }

    /** Read a backup file (this app's or the Greek reader's) and apply what it holds. */
    suspend fun restoreFrom(u: Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val text = context.contentResolver.openInputStream(u)?.use { it.readBytes().decodeToString() }
                ?: error("Couldn't open the file.")
            val o = try { JSONObject(text) } catch (e: Exception) { null }
            val s = o?.optJSONObject("settings") ?: error("That isn't a backup file from this app or the Greek reader.")
            val app = o.optString("app")
            val got = mutableListOf<String>()
            s.optString("apiKey").trim().takeIf { it.isNotEmpty() }?.let { ai.apiKey = it; got += "API key" }
            s.optString("model").trim().takeIf { m -> AiSettings.MODELS.any { it.first == m } }?.let { ai.model = it }
            s.optString("ghToken").trim().takeIf { it.isNotEmpty() }?.let { ai.githubToken = it; got += "GitHub token" }
            s.optString("googleKey").trim().takeIf { it.isNotEmpty() }?.let { ai.googleKey = it; got += "Google key" }
            val name = fileName(u) ?: "the file"
            if (app == APP) keep(u)            // our own file: keep it up to date from now on
            when {
                got.isEmpty() -> "$name has no API key or token in it."
                app == APP -> "Restored the ${got.joinToString(", ")} from $name."
                else -> "Restored the ${got.joinToString(", ")} from the Greek reader's $name. " +
                    "Use \"Save backup file\" to make this app's own file."
            }
        }
    }

    /** Stop updating the file (the file itself is left alone). */
    fun forget() {
        uri?.let { u ->
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        prefs.edit().remove(URI).apply()
    }

    private fun write(u: Uri) {
        val out = context.contentResolver.openOutputStream(u, "wt") ?: error("Couldn't open the file for writing.")
        out.use { it.write(json().toByteArray()) }
    }

    private fun keep(u: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        prefs.edit().putString(URI, u.toString()).apply()
    }

    companion object {
        const val APP = "spanish-reader"
        const val SUGGESTED_NAME = "spanish-reader-keys.json"
        private const val URI = "backup_uri"
    }
}
