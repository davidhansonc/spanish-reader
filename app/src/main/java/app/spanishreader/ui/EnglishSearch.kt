package app.spanishreader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.spanishreader.LibraryViewModel
import app.spanishreader.UpdateState
import app.spanishreader.data.EnglishMatch
import app.spanishreader.data.posLabel

private const val FIRST_SHOWN = 12
private const val IN_CARD = 5

/** The Spanish words for an English one (house > casa, hogar ...), best first; tap one for its entries. */
@Composable
internal fun EnglishMatches(word: String, matches: List<EnglishMatch>, onLookup: (String) -> Unit) {
    var all by rememberSaveable(word) { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Spanish for “$word”", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        // "left" is a word of its own and a form of "leave": those of each under their own heading.
        matches.groupBy { it.english }.forEach { (english, group) ->
            if (!english.equals(word, ignoreCase = true)) {
                Text(
                    english,
                    style = MaterialTheme.typography.labelLarge.copy(fontStyle = FontStyle.Italic),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            (if (all) group else group.take(FIRST_SHOWN)).forEach { MatchRow(it, onLookup) }
        }
        val hidden = matches.groupBy { it.english }.values.sumOf { (it.size - FIRST_SHOWN).coerceAtLeast(0) }
        if (!all && hidden > 0) TextButton(onClick = { all = true }) { Text("Show $hidden more") }
    }
}

@Composable
private fun MatchRow(m: EnglishMatch, onLookup: (String) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().clickable { onLookup(m.entry.word) }.padding(vertical = 6.dp)) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) { append(m.entry.word) }
                withStyle(MaterialTheme.typography.labelLarge.toSpanStyle().copy(fontStyle = FontStyle.Italic, color = muted)) {
                    append("  " + listOfNotNull(posLabel(m.entry.pos), genderLabel(m.entry.gender)).joinToString(", "))
                }
            },
            fontFamily = ReaderFont,
            style = MaterialTheme.typography.titleMedium,
        )
        m.senses.take(3).forEach { s ->
            Text(
                buildAnnotatedString {
                    s.qualifier?.let { withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append("($it) ") } }
                    append(s.gloss)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** For a word that is Spanish too (red, once, pan): its Spanish meaning is on the page, and this says what it is in English. */
@Composable
internal fun EnglishCard(word: String, matches: List<EnglishMatch>, onLookup: (String) -> Unit) {
    // A borrowed word (house, the music) is more likely meant as English: its meanings are open from the start.
    var open by rememberSaveable(word) { mutableStateOf(matches.any { it.entry.word.equals(word, ignoreCase = true) }) }
    val link = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary))
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (open) {
                EnglishMatches(word, matches, onLookup)
            } else {
                Text(
                    buildAnnotatedString {
                        append("English “$word”:  ")
                        matches.map { it.entry.word }.distinct().take(IN_CARD).forEachIndexed { i, w ->
                            if (i > 0) append(", ")
                            withLink(LinkAnnotation.Clickable(w, link) { onLookup(w) }) { append(w) }
                        }
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            TextButton(onClick = { open = !open }) { Text(if (open) "Show less" else "Show meanings") }
        }
    }
}

/** The installed dictionary.db is from before the English search, and the word isn't Spanish. */
@Composable
internal fun EnglishNeedsUpdate(vm: LibraryViewModel) {
    LaunchedEffect(Unit) {
        if (vm.dictUpdate == UpdateState.Idle || vm.dictUpdate == UpdateState.UpToDate) vm.checkDictionary()
    }
    Text("If this is an English word: finding the Spanish for it comes with the dictionary update.")
    UpdateControls(
        state = vm.dictUpdate,
        what = "dictionary",
        firstInstall = false,
        onCheck = vm::checkDictionary,
        onDownload = vm::downloadDictionary,
        onCancel = vm::cancelDictionaryDownload,
    )
}
