package app.spanishreader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.spanishreader.LibraryViewModel
import app.spanishreader.UpdateState
import app.spanishreader.data.AiAction
import app.spanishreader.data.Analysis
import app.spanishreader.data.DictEntry
import app.spanishreader.data.Dictionary
import app.spanishreader.data.LookupResult
import app.spanishreader.data.Sense

/**
 * Offline Look up: what each selected word is (lemma and grammatical form) and
 * its Wiktionary entry. No network or API key needed once the dictionary is
 * downloaded. Tapping a lemma looks that word up; Back returns.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DictionarySheet(
    selection: String,
    vm: LibraryViewModel,
    onAskAi: (AiAction) -> Unit,
    onDismiss: () -> Unit,
) {
    // The words being shown; the last is on screen. Starts with the selection.
    val stack = remember(selection) { mutableStateListOf(selection) }
    val dict = vm.dictionary

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row {
                if (stack.size > 1) {
                    TextButton(onClick = { stack.removeAt(stack.lastIndex) }) { Text("← ${stack[stack.lastIndex - 1].take(24)}") }
                }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (dict == null) {
                    MissingDictionary(vm)
                } else {
                    val query = stack.last()
                    val results = rememberQuery(dict, query) { lookUpWords(dict, query) }
                    results?.forEachIndexed { i, r ->
                        if (i > 0) HorizontalDivider()
                        WordResult(r, showWord = true, onLookup = { stack.add(it) })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onAskAi(AiAction.Parse) }) { Text("Parse with AI") }
                OutlinedButton(onClick = { onAskAi(AiAction.Translate) }) { Text("Translate with AI") }
            }
            Text(
                "Wiktionary, CC BY-SA. Parsing is worked out offline and can be wrong.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val MAX_WORDS = 8

/** Each distinct word of the selection, looked up (a single word for a tap). */
private fun lookUpWords(dict: Dictionary, text: String): List<LookupResult> =
    Regex("\\p{L}+(?:\\.(?=\\s|$))?").findAll(text).map { it.value }
        .distinctBy { Dictionary.fold(it) }
        .take(MAX_WORDS)
        .map { dict.lookup(it) }
        .toList()

@Composable
private fun MissingDictionary(vm: LibraryViewModel) {
    LaunchedEffect(Unit) {
        if (vm.dictUpdate == UpdateState.Idle) vm.checkDictionary()
    }
    Text("Look up uses an offline Spanish–English dictionary built from Wiktionary. It needs to be downloaded once.")
    UpdateControls(
        state = vm.dictUpdate,
        what = "dictionary",
        firstInstall = true,
        onCheck = vm::checkDictionary,
        onDownload = vm::downloadDictionary,
        onCancel = vm::cancelDictionaryDownload,
    )
}

@Composable
private fun WordResult(r: LookupResult, showWord: Boolean, onLookup: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showWord) {
            Text(r.word, fontFamily = ReaderFont, style = MaterialTheme.typography.titleLarge)
        }
        if (r.isEmpty) {
            Text(
                "Not in the dictionary. Try Parse with AI, or select a shorter part of the word.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }
        // Show each entry once: a word that is its own lemma (casa) appears as a headword.
        val shown = HashSet<Pair<String, String>>()
        r.analyses.forEach { a ->
            AnalysisBlock(a, onLookup)
            a.entries.forEach { e ->
                if (shown.add(e.word to e.pos)) EntryBlock(e, showWord = false)
            }
        }
        r.headwords.forEach { e ->
            if (shown.add(e.word to e.pos)) EntryBlock(e, showWord = r.analyses.isNotEmpty())
        }
    }
}

@Composable
private fun AnalysisBlock(a: Analysis, onLookup: (String) -> Unit) {
    val text = buildAnnotatedString {
        val written = if (a.clitics.isEmpty()) a.form else (listOf(a.form) + a.clitics).joinToString(" + ")
        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(written) }
        append("  →  ")
        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)) { append(a.lemma) }
        append("  ")
        append(posLabel(a.pos))
        if (a.via.isNotEmpty() && a.via != a.lemma) append("  (as ${a.via})")
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text,
            fontFamily = ReaderFont,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.clickable { onLookup(a.lemma) },
        )
        if (a.tags.isNotEmpty()) {
            a.tags.split("; ").forEach { tag ->
                Text(tag, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary)
            }
        }
    }
}

@Composable
private fun EntryBlock(e: DictEntry, showWord: Boolean) {
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(start = 8.dp)) {
            Text(
                buildAnnotatedString {
                    if (showWord) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(e.word) }
                        append("  ")
                    }
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(posLabel(e.pos))
                        genderLabel(e.gender)?.let { append(", $it") }
                    }
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            e.senses.forEachIndexed { i, s -> SenseText("${i + 1}.", s) }
            e.usage?.let {
                Text("Usage: $it", style = MaterialTheme.typography.bodySmall)
            }
            e.etymology?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun SenseText(number: String, s: Sense, indent: Int = 0) {
    Text(
        buildAnnotatedString {
            append("$number ")
            s.qualifier?.let { withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append("($it) ") } }
            append(s.gloss)
            s.synonyms?.let {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append("  — Syn.: $it") }
            }
        },
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.padding(start = (indent * 16).dp),
    )
    s.sub.forEachIndexed { i, sub -> SenseText("${'a' + i})", sub, indent + 1) }
}

private fun posLabel(pos: String): String = when (pos) {
    "n" -> "noun"
    "v" -> "verb"
    "adj" -> "adjective"
    "adv" -> "adverb"
    "prop" -> "proper noun"
    "prep" -> "preposition"
    "pron" -> "pronoun"
    "conj" -> "conjunction"
    "interj" -> "interjection"
    "art" -> "article"
    "num" -> "numeral"
    "part", "particle" -> "particle"
    else -> pos
}

private fun genderLabel(g: String?): String? = when (g) {
    null, "" -> null
    "m" -> "masculine"
    "f" -> "feminine"
    "mf", "mfbysense" -> "masculine or feminine"
    "m-p" -> "masculine plural"
    "f-p" -> "feminine plural"
    else -> g
}
