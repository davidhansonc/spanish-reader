package app.spanishreader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import app.spanishreader.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import app.spanishreader.data.DictEntry
import app.spanishreader.data.Dictionary
import app.spanishreader.data.LookupResult
import app.spanishreader.data.Sense

/**
 * Offline Look up: what each selected word is (its parse: lemma, part of speech,
 * tense/mood/person/number or gender/number) and its Wiktionary entry. No network
 * or API key needed once the dictionary is downloaded. The search field looks up
 * any word; tapping a lemma looks that word up; Back returns.
 * [selection] is "" when opened from the dictionary button.
 */
/** The two offline views of a selection. */
enum class LookupTab(val label: String) { Dictionary("Dictionary"), Parsing("Parsing") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DictionarySheet(
    selection: String,
    vm: LibraryViewModel,
    onAskAi: ((String) -> Unit)?,
    onDismiss: () -> Unit,
    initialTab: LookupTab = LookupTab.Dictionary,
) {
    var tab by remember(selection, initialTab) { mutableStateOf(initialTab) }
    // The words being shown; the last is on screen. Starts with the selection.
    val stack = remember(selection) {
        mutableStateListOf<String>().apply { if (selection.isNotBlank()) add(selection) }
    }
    var field by remember(selection) { mutableStateOf("") }
    val dict = vm.dictionary
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    fun search() {
        val q = field.trim()
        if (q.isNotEmpty() && q != stack.lastOrNull()) stack.add(q)
        keyboard?.hide()
    }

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
            OutlinedTextField(
                value = field,
                onValueChange = { field = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus),
                singleLine = true,
                placeholder = { Text("Look up a Spanish word") },
                leadingIcon = { Icon(painterResource(R.drawable.ic_dictionary), contentDescription = null) },
                trailingIcon = {
                    if (field.isNotEmpty()) {
                        IconButton(onClick = { field = "" }) { Icon(Icons.Filled.Clear, contentDescription = "Clear") }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { search() }),
            )
            if (stack.isEmpty() && dict != null) {
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
            TabRow(selectedTabIndex = tab.ordinal) {
                LookupTab.entries.forEach { t ->
                    Tab(selected = t == tab, onClick = { tab = t }, text = { Text(t.label) })
                }
            }
            if (stack.size > 1) {
                TextButton(onClick = { stack.removeAt(stack.lastIndex) }) { Text("← ${stack[stack.lastIndex - 1].take(24)}") }
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (dict == null) {
                    MissingDictionary(vm)
                } else if (stack.isEmpty()) {
                    Text(
                        "Type a word in any form (dijo, casas, dímelo) to see its dictionary form, " +
                            "its parsing and its meanings. In the text, select a word and tap Dictionary or Parsing.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val query = stack.last()
                    val results = rememberQuery(dict, query) { lookUpWords(dict, query) }
                    results?.forEachIndexed { i, r ->
                        if (i > 0) HorizontalDivider()
                        WordResult(r, tab, onLookup = { stack.add(it) })
                    }
                }
            }
            val query = stack.lastOrNull()
            if (onAskAi != null && query != null) {
                OutlinedButton(onClick = { onAskAi(query) }) { Text("Ask AI: define, translate, explain") }
            }
            Text(
                "Wiktionary, CC BY-SA. Parsing is worked out offline and can be wrong.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The top-bar button that opens the dictionary. */
@Composable
fun DictionaryButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(painterResource(R.drawable.ic_dictionary), contentDescription = "Dictionary")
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
    Text("Dictionary and Parsing use an offline Spanish–English dictionary built from Wiktionary. It needs to be downloaded once.")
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
private fun WordResult(r: LookupResult, tab: LookupTab, onLookup: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(r.word, fontFamily = ReaderFont, style = MaterialTheme.typography.titleLarge)
        if (r.isEmpty) {
            Text(
                "Not in the dictionary. Try Ask AI, or select a shorter part of the word.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }
        if (tab == LookupTab.Parsing) {
            // Every way to read the word, one line each, with a short gloss for each lemma.
            ParsingBlock(r, onLookup)
            return@Column
        }
        // Dictionary: each entry once; a word that is its own lemma (casa) appears as a headword.
        val shown = HashSet<Pair<String, String>>()
        r.analyses.forEach { a ->
            a.entries.forEach { e ->
                if (shown.add(e.word to e.pos)) EntryBlock(e, showWord = true)
            }
        }
        r.headwords.forEach { e ->
            if (shown.add(e.word to e.pos)) EntryBlock(e, showWord = r.analyses.isNotEmpty())
        }
    }
}

/** One reading of the word: "decir · verb · preterite indicative, 3rd person singular". */
private data class ParseLine(
    val lemma: String,
    val pos: String,
    val detail: String,
    val note: String?,
    val gloss: String? = null,   // first sense of the lemma, as a reminder
)

private fun parseLines(r: LookupResult): List<ParseLine> {
    val lines = ArrayList<ParseLine>()
    r.analyses.forEach { a ->
        val gender = a.entries.firstOrNull { it.pos == a.pos }?.gender
        val details = a.tags.split("; ").filter { it.isNotEmpty() }.ifEmpty { listOf("") }
        val notes = listOfNotNull(
            a.via.takeIf { it.isNotEmpty() && it != a.lemma }?.let { "as $it" },
            a.clitics.takeIf { it.isNotEmpty() }?.let { cl ->
                "+ " + cl.joinToString(" + ") { c -> CLITIC_LABELS[c]?.let { "$c ($it)" } ?: c }
            },
        ).joinToString("; ").ifEmpty { null }
        val gloss = a.entries.firstOrNull { it.pos == a.pos }?.senses?.firstOrNull()?.gloss
        details.forEach { d -> lines += ParseLine(a.lemma, a.pos, withGender(a.pos, d, gender), notes, gloss) }
    }
    r.headwords.forEach { h ->
        if (lines.none { it.lemma == h.word && it.pos == h.pos }) {
            lines += ParseLine(h.word, h.pos, headwordParse(h), null, h.senses.firstOrNull()?.gloss)
        }
    }
    return lines.distinct()
}

/** casas: "plural" -> "feminine plural" from the noun's gender. */
private fun withGender(pos: String, detail: String, gender: String?): String {
    if (pos != "n") return detail
    val g = when (gender) { "m" -> "masculine"; "f" -> "feminine"; else -> null } ?: return detail
    return when (detail) {
        "plural" -> "$g plural"
        "" -> "$g singular"
        else -> detail
    }
}

/** Parsing of a word that is its own dictionary form (casa, bueno, hablar, yo). */
private fun headwordParse(h: DictEntry): String {
    PRONOUN_PARSE[h.word.lowercase()]?.let { if (h.pos in setOf("pron", "art", "determiner", "contraction")) return it }
    return when (h.pos) {
        "v" -> if (h.word.endsWith("se")) "infinitive (reflexive)" else "infinitive"
        "n" -> when (h.gender) {
            "m" -> "masculine singular"
            "f" -> "feminine singular"
            "mf", "mfbysense" -> "masculine or feminine, singular"
            "m-p" -> "masculine plural"
            "f-p" -> "feminine plural"
            else -> "singular"
        }
        "adj" -> when {
            h.word.endsWith("o") -> "masculine singular"
            else -> "singular"
        }
        else -> ""
    }
}

@Composable
private fun ParsingBlock(r: LookupResult, onLookup: (String) -> Unit) {
    val lines = parseLines(r)
    if (lines.isEmpty()) return
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Parsing", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
            lines.forEach { l ->
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)) {
                            append(l.lemma)
                        }
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append("  ${posLabel(l.pos)}") }
                        if (l.detail.isNotEmpty()) append(" · ${l.detail}")
                        l.note?.let {
                            withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append("  ($it)") }
                        }
                        l.gloss?.let { append("\n“$it”") }
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.clickable { onLookup(l.lemma) },
                )
            }
        }
    }
}

private val CLITIC_LABELS = mapOf(
    "me" to "me, 1st sg.", "te" to "you, 2nd sg.", "se" to "reflexive / to him, her, them",
    "nos" to "us, 1st pl.", "os" to "you, 2nd pl.",
    "lo" to "him, it, m. direct object", "la" to "her, it, f. direct object",
    "los" to "them, m. direct object", "las" to "them, f. direct object",
    "le" to "to him, her, you, indirect object", "les" to "to them, indirect object",
)

/** Person, number and case of the pronouns and articles (their headwords have no forms table rows). */
private val PRONOUN_PARSE = mapOf(
    "yo" to "1st person singular, subject",
    "tú" to "2nd person singular, subject",
    "vos" to "2nd person singular (vos), subject or after a preposition",
    "él" to "3rd person masculine singular, subject or after a preposition",
    "ella" to "3rd person feminine singular, subject or after a preposition",
    "ello" to "3rd person neuter singular",
    "usted" to "2nd person singular, formal (with 3rd person verb)",
    "nosotros" to "1st person masculine plural", "nosotras" to "1st person feminine plural",
    "vosotros" to "2nd person masculine plural", "vosotras" to "2nd person feminine plural",
    "ellos" to "3rd person masculine plural", "ellas" to "3rd person feminine plural",
    "ustedes" to "2nd person plural, formal (with 3rd person verb)",
    "me" to "1st person singular, object (direct or indirect)",
    "te" to "2nd person singular, object (direct or indirect)",
    "se" to "3rd person reflexive, or indirect object before lo/la/los/las",
    "nos" to "1st person plural, object", "os" to "2nd person plural, object",
    "lo" to "3rd person masculine or neuter singular, direct object",
    "la" to "3rd person feminine singular, direct object",
    "los" to "3rd person masculine plural, direct object",
    "las" to "3rd person feminine plural, direct object",
    "le" to "3rd person singular, indirect object",
    "les" to "3rd person plural, indirect object",
    "mí" to "1st person singular, after a preposition",
    "ti" to "2nd person singular, after a preposition",
    "sí" to "3rd person reflexive, after a preposition",
    "conmigo" to "1st person singular, with con", "contigo" to "2nd person singular, with con",
    "consigo" to "3rd person reflexive, with con",
    "el" to "definite article, masculine singular",
    "un" to "indefinite article, masculine singular",
    "al" to "a + el (to the, masculine singular)",
    "del" to "de + el (of the, masculine singular)",
)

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
