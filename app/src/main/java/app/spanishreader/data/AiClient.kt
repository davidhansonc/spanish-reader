package app.spanishreader.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class AiAction(val label: String) {
    Translate("Translate"),
    Simplify("Simplify"),   // the passage again in easier Spanish
    Parse("Parse"),
    Define("Define"),
}

/** What the reader selected, plus enough of the text around it to read it in context. */
data class AiRequest(
    val action: AiAction,
    val selection: String,
    val context: String,   // nearby paragraphs
    val source: String,    // e.g. "Cervantes, Don Quijote, Capítulo I"
)

/** API keys, model choice and GitHub token. Stored in app-private prefs that are excluded from backups. */
class AiSettings(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var apiKey: String
        get() = prefs.getString("api_key", "") ?: ""
        set(v) = prefs.edit().putString("api_key", v.trim()).apply()

    var model: String
        get() = prefs.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) = prefs.edit().putString("model", v.trim()).apply()

    val hasKey: Boolean get() = apiKey.isNotBlank()

    /** GitHub token (Contents) for downloading the library from a private repository and syncing bookmarks. */
    var githubToken: String
        get() = prefs.getString("github_token", "") ?: ""
        set(v) = prefs.edit().putString("github_token", v.trim()).apply()

    /** Google Cloud API key, for Google Translate in the Reference section. */
    var googleKey: String
        get() = prefs.getString("google_key", "") ?: ""
        set(v) = prefs.edit().putString("google_key", v.trim()).apply()

    companion object {
        const val PREFS = "ai"   // keep in sync with res/xml backup rules
        const val DEFAULT_MODEL = "claude-sonnet-5-5"
        val MODELS = listOf(
            "claude-sonnet-5-5" to "Sonnet 5.5: good balance (default)",
            "claude-haiku-5-5" to "Haiku 5.5: fastest and cheapest",
            "claude-opus-5-5" to "Opus 5.5: most capable, slower",
        )
    }
}

class AiException(message: String) : IOException(message)

/** Minimal client for the Anthropic Messages API. */
class AiClient(private val apiKey: String, private val model: String) {

    suspend fun run(req: AiRequest): String = complete(system(req.action), userPrompt(req), maxTokens = MAX_TOKENS)

    /** Cheap request used by the Settings screen's "Test key" button. */
    suspend fun test(): String = complete("Reply with the single word: ok", "Test", maxTokens = 5)

    suspend fun complete(system: String, user: String, maxTokens: Int): String =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("model", model)
                .put("max_tokens", maxTokens)
                .put("system", system)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))

            val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 15_000
                conn.readTimeout = 180_000   // a long passage takes a while to rewrite
                conn.doOutput = true
                conn.setRequestProperty("x-api-key", apiKey)
                conn.setRequestProperty("anthropic-version", API_VERSION)
                conn.setRequestProperty("content-type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }

                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                if (code !in 200..299) throw AiException(errorMessage(code, text))

                val json = JSONObject(text)
                val content = json.optJSONArray("content") ?: JSONArray()
                val out = buildString {
                    for (i in 0 until content.length()) {
                        val block = content.getJSONObject(i)
                        if (block.optString("type") == "text") append(block.optString("text"))
                    }
                }.trim()
                if (out.isEmpty()) throw AiException("The model returned no text (${json.optString("stop_reason")}).")
                if (json.optString("stop_reason") == "max_tokens") "$out\n\n[Answer cut off: try a shorter selection.]" else out
            } finally {
                conn.disconnect()
            }
        }

    private fun errorMessage(code: Int, body: String): String {
        val apiMsg = runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrNull()
        val hint = when (code) {
            401 -> "The API key was rejected. Check it in Settings."
            403 -> "This API key isn't allowed to use that model."
            404 -> "Model not found. Check the model name in Settings."
            429 -> "Rate limit reached. Wait a moment and try again."
            529, 503 -> "The AI service is busy. Try again shortly."
            else -> "Request failed (HTTP $code)."
        }
        return if (apiMsg != null) "$hint\n$apiMsg" else hint
    }

    private fun userPrompt(r: AiRequest) = """
        |Text: ${r.source}
        |
        |Surrounding paragraph:
        |${r.context}
        |
        |Selected: ${r.selection}
        |
        |Task: ${task(r.action)}
    """.trimMargin()

    private fun task(a: AiAction) = when (a) {
        AiAction.Translate ->
            "Translate the selected Spanish into clear English as it is used in this paragraph. " +
                "For a phrase or sentence, give a natural translation, then a more literal one if it differs noticeably. " +
                "For a single word, give its meaning here in a few words."
        AiAction.Simplify ->
            "Rewrite the selected passage in simple, present-day Spanish that an intermediate learner (level A2 to B1) " +
                "can read without help. Keep the whole meaning, in the same order, and leave nothing out; keep the names, " +
                "the point of view and who is speaking. Use short sentences, common words and today's spelling, and say " +
                "plainly what an idiom, an archaic word or a figure of speech means here. Where the original leaves it " +
                "unclear who does what, name the person. Put a blank line between paragraphs if it is long. " +
                "If the selection is a single word or short phrase, give an easier Spanish equivalent for it here, or " +
                "explain it in one simple Spanish sentence. Write only the simpler Spanish: no introduction, no notes, no English."
        AiAction.Parse ->
            "Parse each word of the selection in order, one line per word: the form as written, then the lemma, " +
                "part of speech and morphology (tense, mood, person and number for verbs; gender and number for nouns, " +
                "adjectives and articles; what each clitic pronoun refers to). Choose the parsing that fits this " +
                "paragraph and note archaic or regional forms (vos, -ades/-edes, enclitics like 'díjole') briefly. " +
                "If the selection has more than 15 words, parse only the first 15 and say so."
        AiAction.Define ->
            "For each distinct content word in the selection, give the lemma, a concise dictionary definition in the " +
                "manner of the RAE's Diccionario (main senses, briefly), and say which sense applies here, noting " +
                "senses that are archaic or have shifted since the text was written. Skip articles and common " +
                "prepositions unless they are the whole selection. One short paragraph per lemma."
    }

    companion object {
        private const val ENDPOINT = "https://api.anthropic.com/v1/messages"
        private const val API_VERSION = "2026-10-21"
        /** Includes the model's thinking, so it is well above the length of an answer. */
        private const val MAX_TOKENS = 8000

        private fun system(a: AiAction) = """
            You are an expert philologist of Spanish in every period: medieval Castilian, the Siglo de Oro,
            and modern Spanish of Spain and the Americas.
            A reader of a Spanish text has selected some words and wants help understanding them.
            Answer in ${if (a == AiAction.Simplify) "Spanish" else "English"}, accurately and concisely.
            Use plain text only: no Markdown, asterisks, bullets or headings.
            If the selection looks cut off, corrupt, or is not Spanish, say so briefly and do what you can.
        """.trimIndent().replace("\n", " ")
    }
}
