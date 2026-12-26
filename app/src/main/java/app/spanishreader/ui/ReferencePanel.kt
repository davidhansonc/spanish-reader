package app.spanishreader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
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
import app.spanishreader.data.Reading
import app.spanishreader.data.Sense
import app.spanishreader.data.posLabel

/**
 * The Reference panel (the reading screen's book icon, or "Look up" in the selection menu), as in the Greek
 * reader: what each word is (lemma and grammatical form) and its Wiktionary entry, offline. It sits over the
 * bottom of the text without blocking it: tapping a word in the text looks that word up, and a word can be
 * typed. Tapping a lemma looks it up (← returns). Drag the handle to resize (far down closes); Back closes.
 */
@Composable
fun ReferencePanel(
    query: String,
    vm: LibraryViewModel,
    onQuery: (String) -> Unit,
    onAskAi: ((AiAction) -> Unit)?,
    onDismiss: () -> Unit,
    /** The reading the tap card gave [query] where it stands in the text: shown first and marked "here". */
    here: Reading? = null,
    onAnki: ((String) -> Unit)? = null,       // make cards of the word shown
) {
    // Words reached by tapping lemmas; the last is on screen. Starts again with each new query.
    val stack = remember(query) { mutableStateListOf(query) }
    val dict = vm.dictionary
    val prefs = vm.prefs
    val colors = MaterialTheme.colorScheme
    BackHandler(onBack = onDismiss)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val full = maxHeight
        var share by remember { mutableFloatStateOf(prefs.referenceHeight.coerceIn(0.3f, 1f)) }
        val density = LocalDensity.current
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(full * share),
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            color = colors.surfaceContainerLow,
            tonalElevation = 2.dp,
            shadowElevation = 12.dp,
        ) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // The handle and title line: drag to resize.
                Column(
                    Modifier.fillMaxWidth().draggable(
                        orientation = Orientation.Vertical,
                        state = rememberDraggableState { dy ->
                            share = (share - with(density) { dy.toDp() } / full).coerceIn(0.15f, 1f)
                        },
                        onDragStopped = {
                            if (share < 0.25f) { share = prefs.referenceHeight; onDismiss() }
                            else { if (share > 0.9f) share = 1f; prefs.referenceHeight = share }
                        },
                    ),
                ) {
                    Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 2.dp), Alignment.Center) {
                        Box(Modifier.width(40.dp).height(4.dp).background(colors.outlineVariant, RoundedCornerShape(2.dp)))
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "REFERENCE",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, contentDescription = "Close") }
                    }
                }
                WordInput(query, onQuery)
                if (stack.size > 1) {
                    TextButton(onClick = { stack.removeAt(stack.lastIndex) }) { Text("← ${stack[stack.lastIndex - 1].take(24)}") }
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val shown = stack.last()
                    when {
                        dict == null -> MissingDictionary(vm)
                        shown.isBlank() -> Text(
                            "Tap a word in the text to see its parsing and dictionary entry, or type a Spanish word above.",
                            color = colors.onSurfaceVariant,
                        )
                        else -> {
                            val results = rememberQuery(dict, shown) { lookUpWords(dict, shown) }
                            if (results == null) {
                                Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator() }
                            }
                            results?.forEachIndexed { i, r ->
                                if (i > 0) HorizontalDivider()
                                WordResult(r, showWord = true, onLookup = { stack.add(it) }, here = here.takeIf { stack.size == 1 })
                            }
                        }
                    }
                }
                if (stack.last().isNotBlank()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val word = stack.last().trim()
                        if (onAnki != null && dict != null && word.all { it.isLetter() }) {
                            OutlinedButton(onClick = { onAnki(word) }) { Text("+ Anki") }
                        }
                        if (onAskAi != null) {
                            OutlinedButton(onClick = { onAskAi(AiAction.Parse) }) { Text("Parse with AI") }
                            OutlinedButton(onClick = { onAskAi(AiAction.Translate) }) { Text("Translate with AI") }
                        }
                    }
                }
                Text(
                    "Wiktionary, CC BY-SA. Parsing is worked out offline and can be wrong.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

/** The word box: type a Spanish word (or a few) and look it up. */
@Composable
private fun WordInput(query: String, onQuery: (String) -> Unit) {
    var text by remember(query) { mutableStateOf(query.trim()) }
    val keyboard = LocalSoftwareKeyboardController.current
    fun go() { if (text.isNotBlank()) { keyboard?.hide(); onQuery(text.trim()) } }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            placeholder = { Text("Spanish word") },
            textStyle = MaterialTheme.typography.titleMedium.copy(fontFamily = ReaderFont),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search,
            ),
            keyboardActions = KeyboardActions(onSearch = { go() }),
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = { go() }) { Text("Look up") }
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
internal fun MissingDictionary(vm: LibraryViewModel) {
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
private fun WordResult(r: LookupResult, showWord: Boolean, onLookup: (String) -> Unit, here: Reading? = null) {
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
        fun meant(lemma: String, pos: String) = here != null && lemma == here.lemma && pos == here.pos
        // The word as its own headword (casa) is the one meant: it goes before what else the form can be (casar).
        val headword = r.headwords.firstOrNull { meant(it.word, it.pos) }
            ?.takeIf { r.analyses.none { a -> meant(a.lemma, a.pos) } }
        if (headword != null) {
            shown.add(headword.word to headword.pos)
            EntryBlock(headword, showWord = true, here = true)
        }
        r.analyses.sortedByDescending { meant(it.lemma, it.pos) }.forEach { a ->
            AnalysisBlock(a, onLookup, hereTag = here?.tag?.takeIf { meant(a.lemma, a.pos) })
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
private fun AnalysisBlock(a: Analysis, onLookup: (String) -> Unit, hereTag: String? = null) {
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
                Text(
                    buildAnnotatedString {
                        if (tag == hereTag) hereMark()
                        append(tag)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
        }
    }
}

/** Marks the reading that fits the place the word was tapped in. */
@Composable
private fun AnnotatedString.Builder.hereMark() {
    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)) { append("here ") }
}

@Composable
private fun EntryBlock(e: DictEntry, showWord: Boolean, here: Boolean = false) {
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(start = 8.dp)) {
            Text(
                buildAnnotatedString {
                    if (here) hereMark()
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

internal fun genderLabel(g: String?): String? = when (g) {
    null, "" -> null
    "m" -> "masculine"
    "f" -> "feminine"
    "mf", "mfbysense" -> "masculine or feminine"
    "m-p" -> "masculine plural"
    "f-p" -> "feminine plural"
    else -> g
}
