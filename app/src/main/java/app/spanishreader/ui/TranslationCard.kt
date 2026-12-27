package app.spanishreader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.spanishreader.data.GoogleTranslate
import app.spanishreader.data.Lang
import app.spanishreader.data.Translation
import java.net.UnknownHostException
import kotlin.coroutines.cancellation.CancellationException

/** A phrase looked up in Reference and what Google Translate makes of it. */
@Stable
class PhraseTranslation(val phrase: String, val hasKey: Boolean) {
    /** The language the reader chose for the phrase; null leaves it to Google. */
    var from: Lang? by mutableStateOf(null)
    var result: Translation? by mutableStateOf(null)
    var error: String? by mutableStateOf(null)
    var attempt by mutableIntStateOf(0)

    /** The Spanish side, whose words the dictionaries can look up. */
    val spanish: String get() = result?.takeIf { it.from == Lang.English }?.text ?: phrase
}

/** Translates [query] if it is more than one word; null for a single word. */
@Composable
internal fun rememberTranslation(query: String, apiKey: String): PhraseTranslation? {
    val phrase = query.trim()
    if (!GoogleTranslate.isPhrase(phrase)) return null
    val t = remember(phrase, apiKey) { PhraseTranslation(phrase, apiKey.isNotBlank()) }
    LaunchedEffect(t, t.from, t.attempt) {
        if (!t.hasKey) return@LaunchedEffect
        t.error = null
        val cacheKey = Triple(apiKey, phrase, t.from)
        try {
            t.result = translated[cacheKey]
                ?: GoogleTranslate(apiKey).translate(phrase, t.from).also { translated[cacheKey] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: UnknownHostException) {
            t.error = "No connection. Google Translate works online only."
        } catch (e: Exception) {
            t.error = e.message ?: e.toString()
        }
    }
    return t
}

/** The last answers, so that going back to a phrase doesn't ask Google again. Used on the main thread only. */
private val translated = object : LinkedHashMap<Triple<String, String, Lang?>, Translation>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: Map.Entry<Triple<String, String, Lang?>, Translation>) = size > 50
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TranslationCard(t: PhraseTranslation) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val result = t.result
    val from = t.from ?: result?.from
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerHigh, border = eInkBorder()) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "Google Translate" + if (from != null) ", ${from.label} to ${from.other.label}" else "",
                style = MaterialTheme.typography.labelLarge,
                color = colors.primary,
            )
            val error = t.error
            when {
                !t.hasKey -> Text("To see the translation here, add a Google Cloud API key in Settings.")
                error != null -> Text(error, color = colors.error)
                // While the other direction is on its way, the old answer would be wrong.
                result == null || result.from != from ->
                    if (LocalEInk.current) Text("Translating…")
                    else LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp))
                else -> SelectionContainer {
                    Text(result.text, fontFamily = ReaderFont, style = MaterialTheme.typography.titleLarge)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (error != null) TextButton(onClick = { t.attempt++ }) { Text("Try again") }
                if (t.hasKey && from != null) {
                    TextButton(onClick = { t.from = from.other }) { Text("Swap languages") }
                }
                TextButton(onClick = { context.openWeb(GoogleTranslate.webUrl(t.phrase, from)) }) {
                    Text("Open Google Translate")
                }
            }
        }
    }
}
