package app.spanishreader.data

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class Lang(val code: String, val label: String) {
    Spanish("es", "Spanish"),
    English("en", "English");

    val other: Lang get() = if (this == Spanish) English else Spanish
}

/** [text] is in the other language than [from]. */
data class Translation(val from: Lang, val text: String)

/**
 * Google Translate between Spanish and English, through Google's Cloud Translation API (Basic, v2) with the
 * reader's own API key. [send] posts a request body and returns the answer's; the tests replace it.
 */
class GoogleTranslate(private val send: suspend (JSONObject) -> JSONObject) {

    constructor(apiKey: String) : this({ post(apiKey, it) })

    /** Translate [text] out of [from], or out of whichever of the two languages it is in when that is null. */
    suspend fun translate(text: String, from: Lang? = null): Translation {
        val q = text.trim().take(MAX_CHARS)
        if (from != null) return Translation(from, request(q, from, from.other).first)
        val (english, detected) = request(q, null, Lang.English)
        return when (detected) {
            Lang.Spanish.code -> Translation(Lang.Spanish, english)
            Lang.English.code -> translate(q, Lang.English)
            // A short Spanish phrase can pass for Portuguese, Galician, ...
            else -> translate(q, Lang.Spanish)
        }
    }

    /** The translated text and the language Google took [q] for (null when [from] is given). */
    private suspend fun request(q: String, from: Lang?, to: Lang): Pair<String, String?> {
        val body = JSONObject().put("q", q).put("target", to.code).put("format", "text")
        if (from != null) body.put("source", from.code)
        val t = send(body).optJSONObject("data")?.optJSONArray("translations")?.optJSONObject(0)
            ?: throw IOException("Google Translate sent an answer this app can't read.")
        return t.optString("translatedText") to t.optString("detectedSourceLanguage").ifEmpty { null }
    }

    companion object {
        private const val ENDPOINT = "https://translation.googleapis.com/language/translate/v2"
        /** Google's advice for one request. */
        private const val MAX_CHARS = 5000

        private val WORD = Regex("\\p{L}+(?:['’]\\p{L}+)*")

        /** More than one word: a phrase to translate rather than a word to look up. */
        fun isPhrase(text: String): Boolean = WORD.findAll(text).take(2).count() == 2

        /** Google Translate itself, in its app or the browser, with [text] filled in. */
        fun webUrl(text: String, from: Lang?): String =
            "https://translate.google.com/?sl=${from?.code ?: "auto"}&tl=${(from?.other ?: Lang.English).code}" +
                "&op=translate&text=${Uri.encode(text.trim().take(MAX_CHARS))}"

        private suspend fun post(apiKey: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
            val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 10_000
                conn.readTimeout = 20_000
                conn.doOutput = true
                conn.setRequestProperty("X-goog-api-key", apiKey)
                conn.setRequestProperty("content-type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                if (code !in 200..299) throw IOException(errorMessage(code, text))
                JSONObject(text)
            } finally {
                conn.disconnect()
            }
        }

        internal fun errorMessage(code: Int, body: String): String {
            val said = runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrNull()
            return if (said != null) "Google: $said" else "Google Translate didn't answer (HTTP $code)."
        }
    }
}
