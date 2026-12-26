package app.spanishreader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.spanishreader.LibraryViewModel
import app.spanishreader.UpdateState
import app.spanishreader.data.Article
import app.spanishreader.data.DictEntry
import app.spanishreader.data.Dictionary
import app.spanishreader.data.LookupResult
import app.spanishreader.data.ONLINE_SOURCES
import app.spanishreader.data.Reading
import app.spanishreader.data.RefSense
import app.spanishreader.data.Sense
import app.spanishreader.data.academyScanUrl
import app.spanishreader.data.posLabel

/** The Reference section's views of a word. */
enum class ReferenceTab(val label: String) {
    English("English"),
    Spanish("Español"),
    Academy("Academia 1899"),
    Thesaurus("Thesaurus"),
    Online("Online"),
}

/** The Reference section on a screen of its own, from the home screen: type a word, follow words from entry to entry. */
@Composable
fun ReferenceScreen(vm: LibraryViewModel, onBack: () -> Unit) {
    // Every word visited, the current one last; Back goes through them.
    val visited = rememberSaveable(saver = listSaver({ it.toList() }, { it.toMutableStateList() })) {
        mutableListOf<String>().toMutableStateList()
    }
    var typed by remember { mutableStateOf("") }
    val dict = vm.dictionary
    val query = visited.lastOrNull().orEmpty()
    fun open(word: String) {
        typed = ""
        if (word != query) visited.add(word)
    }
    BackHandler(enabled = visited.isNotEmpty()) { visited.removeAt(visited.lastIndex); typed = "" }

    ScreenScaffold(title = "Reference", onBack = onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WordInput(query, onType = { typed = it }, onQuery = ::open)
            val suggestions = rememberQuery(dict, typed) {
                if (typed.isBlank() || dict == null) emptyList() else dict.suggest(typed)
            }.orEmpty()
            val english = rememberQuery(dict, typed) {
                if (typed.isBlank() || dict == null) emptyList() else dict.suggestEnglish(typed)
            }.orEmpty()
            if (typed.isNotBlank() && typed.trim() != query && (suggestions.isNotEmpty() || english.isNotEmpty())) {
                // The English word typed in full comes first; others follow the Spanish ones.
                val (whole, longer) = english.partition { it.equals(typed.trim(), ignoreCase = true) }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    whole.forEach { SuggestionRow(it, english = true) { open(it) } }
                    suggestions.forEach { SuggestionRow(it, english = false) { open(it) } }
                    longer.forEach { SuggestionRow(it, english = true) { open(it) } }
                }
            } else {
                if (visited.size > 1) {
                    TextButton(onClick = { visited.removeAt(visited.lastIndex) }) {
                        Text("← ${visited[visited.lastIndex - 1].take(24)}")
                    }
                }
                ReferenceBody(dict, vm, query, onLookup = ::open, modifier = Modifier.weight(1f), maybeEnglish = true) { SourceList(dict) }
            }
        }
    }
}

@Composable
private fun SuggestionRow(word: String, english: Boolean, onClick: () -> Unit) {
    Text(
        buildAnnotatedString {
            append(word)
            if (english) {
                withStyle(
                    MaterialTheme.typography.labelMedium.toSpanStyle().copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                ) { append("   English") }
            }
        },
        fontFamily = ReaderFont,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
    )
}

/** What there is to look in, shown before a word is chosen. */
@Composable
private fun SourceList(dict: Dictionary?) {
    val context = LocalContext.current
    val sources = dict?.let { d -> rememberQuery(d) { d.sources } }.orEmpty()
    Column {
        SectionTitle("On this phone")
        SourceRow("Wiktionary", "Spanish to English, with every form of each word, and English to Spanish")
        sources.forEach { s ->
            val kind = if (s.kind == "thesaurus") "Thesaurus" else "Definitions in Spanish"
            SourceRow(s.name, "$kind, ${"%,d".format(s.entries)} entries") { context.openWeb(s.url) }
        }
        SectionTitle("Online")
        SourceRow("Google Translate", "Type more than one word, in Spanish or English")
        ONLINE_SOURCES.forEach { SourceRow(it.name, it.note) }
    }
}

@Composable
private fun SourceRow(name: String, note: String, onClick: (() -> Unit)? = null) {
    ListItem(
        headlineContent = { Text(name) },
        supportingContent = { Text(note) },
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
    )
}

/** A word looked up in every source. */
private class Found(val result: LookupResult, val articles: List<Article>) {
    fun from(source: String) = articles.filter { it.source == source }
    /** The dictionary form, for the online dictionaries. */
    val lemma: String get() =
        if (result.headwords.isNotEmpty()) result.headwords.first().word
        else result.analyses.firstOrNull()?.lemma ?: result.word.lowercase()
}

/**
 * The tabs and, under them, what each source says of [query]; more than one word, in Spanish or English, is also
 * translated by Google, and for English the words looked up are those of the Spanish translation. Shared by the reader's panel and [ReferenceScreen].
 */
@Composable
fun ReferenceBody(
    dict: Dictionary?,
    vm: LibraryViewModel,
    query: String,
    onLookup: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** The reading the tap card gave [query]: marked "here" in the English tab, which then opens first. */
    here: Reading? = null,
    /** [query] was typed, so a word that is Spanish may be meant as English (red, once): say what it is in Spanish too. */
    maybeEnglish: Boolean = false,
    whenBlank: @Composable () -> Unit,
) {
    var tab by remember {
        val last = ReferenceTab.entries.firstOrNull { it.name == vm.prefs.referenceTab }
        mutableStateOf(if (here != null || last == null) ReferenceTab.English else last)
    }
    val translation = rememberTranslation(query, vm.ai.googleKey)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (dict != null && query.isNotBlank()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReferenceTab.entries.forEach { t ->
                    FilterChip(
                        selected = t == tab,
                        onClick = { tab = t; vm.prefs.referenceTab = t.name },
                        label = { Text(t.label) },
                    )
                }
            }
        }
        // A new word or tab starts at the top.
        key(query, tab) {
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                translation?.let { TranslationCard(it) }
                when {
                    dict == null -> MissingDictionary(vm)
                    query.isBlank() -> whenBlank()
                    else -> FoundWords(dict, vm, translation?.spanish ?: query, tab, onLookup, here, query.trim(), maybeEnglish)
                }
            }
        }
    }
}

@Composable
private fun FoundWords(
    dict: Dictionary,
    vm: LibraryViewModel,
    query: String,
    tab: ReferenceTab,
    onLookup: (String) -> Unit,
    here: Reading?,
    /** What was asked for, looked up as an English word if it is one word. */
    asked: String,
    maybeEnglish: Boolean,
) {
    val hasSources = rememberQuery(dict) { dict.sources.isNotEmpty() } ?: return
    if (!hasSources && tab in listOf(ReferenceTab.Spanish, ReferenceTab.Academy, ReferenceTab.Thesaurus)) {
        return OldDictionary(vm)
    }
    val english = rememberQuery(dict, asked) {
        if (asked.any { it.isWhitespace() }) emptyList() else dict.english(asked)
    } ?: return
    val found = rememberQuery(dict, query) {
        val phrase = query.trim()
        val whole = if (phrase.any { it.isWhitespace() }) dict.articlesFor(phrase) else emptyList()
        listOfNotNull(
            if (whole.isEmpty()) null else Found(LookupResult(phrase, emptyList(), emptyList()), whole),
        ) + lookUpWords(dict, query).map { Found(it, dict.articles(it)) }
    }
    if (found == null) {
        Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator() }
        return
    }
    if (found.all { it.result.isEmpty && it.articles.isEmpty() }) {
        // Not Spanish: every tab gives the Spanish words for it.
        if (english.isNotEmpty()) {
            EnglishMatches(asked, english, onLookup)
            SourceNote("Wiktionary, CC BY-SA. Tap a word for its entries.")
            return
        }
        if (asked.none { it.isWhitespace() } && !rememberHasEnglish(dict)) EnglishNeedsUpdate(vm)
    } else if (maybeEnglish && english.isNotEmpty()) {
        EnglishCard(asked, english, onLookup)
    }
    // The English dictionary has no phrases of its own, so there only the words are shown.
    val shown = if (tab == ReferenceTab.English) found.filter { !it.result.isEmpty || it.articles.isEmpty() } else found
    shown.forEachIndexed { i, f ->
        if (i > 0) HorizontalDivider()
        when (tab) {
            ReferenceTab.English -> WordResult(f.result, showWord = true, onLookup = onLookup, here = here)
            ReferenceTab.Spanish -> Articles(f, f.from(Article.WIKCIONARIO)) { WikcionarioArticle(it, onLookup) }
            ReferenceTab.Academy -> {
                val entries = f.from(Article.ACADEMY_1899)
                if (entries.isEmpty()) AcademyMissing(dict, f) else Articles(f, entries) { AcademyArticle(it) }
            }
            ReferenceTab.Thesaurus -> Thesaurus(f, onLookup)
            ReferenceTab.Online -> OnlineLinks(f)
        }
    }
    SourceNote(
        when (tab) {
            ReferenceTab.English -> "Wiktionary, CC BY-SA. Parsing is worked out offline and can be wrong."
            ReferenceTab.Spanish -> "Wikcionario, CC BY-SA."
            ReferenceTab.Academy -> "Real Academia Española, Diccionario de la lengua castellana, 13th edition (1899). " +
                "Read by machine from a scan, so expect misprints; the page link shows the original."
            ReferenceTab.Thesaurus -> "OpenThesaurus-es (LGPL), Spanish WordNet (CC BY), Wikcionario and Wiktionary (CC BY-SA)."
            ReferenceTab.Online -> "These open in your browser."
        },
    )
}

@Composable
private fun rememberHasEnglish(dict: Dictionary): Boolean = rememberQuery(dict) { dict.hasEnglish } ?: true

@Composable
private fun SourceNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The installed dictionary.db is from before the other sources were added. */
@Composable
private fun OldDictionary(vm: LibraryViewModel) {
    LaunchedEffect(Unit) {
        if (vm.dictUpdate == UpdateState.Idle || vm.dictUpdate == UpdateState.UpToDate) vm.checkDictionary()
    }
    Text("Definitions in Spanish, the Academy's 1899 dictionary and the thesauruses come with the dictionary update.")
    UpdateControls(
        state = vm.dictUpdate,
        what = "dictionary",
        firstInstall = false,
        onCheck = vm::checkDictionary,
        onDownload = vm::downloadDictionary,
        onCancel = vm::cancelDictionaryDownload,
    )
}

@Composable
private fun WordTitle(text: String) {
    Text(text, fontFamily = ReaderFont, style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun NotFound(f: Found) {
    WordTitle(f.result.word)
    Text("Not in this source.", color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Articles(f: Found, articles: List<Article>, show: @Composable (Article) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (articles.isEmpty()) NotFound(f) else articles.forEach { show(it) }
    }
}

@Composable
private fun WikcionarioArticle(a: Article, onLookup: (String) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ArticleTitle(a)
        a.etymology?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted) }
        a.senses.forEachIndexed { i, s ->
            SelectionContainer {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        buildAnnotatedString {
                            append("${i + 1}. ")
                            s.labels?.let { withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append("($it) ") } }
                            append(s.gloss)
                        },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    s.example?.let {
                        Text(
                            it,
                            fontFamily = ReaderFont,
                            style = MaterialTheme.typography.bodyMedium,
                            color = muted,
                            modifier = Modifier.padding(start = 16.dp),
                        )
                    }
                }
            }
            if (s.hasRelated) RelatedWords(s, onLookup, Modifier.padding(start = 16.dp))
        }
    }
}

@Composable
private fun ArticleTitle(a: Article) {
    Text(
        buildAnnotatedString {
            append(a.word)
            if (a.pos.isNotEmpty()) {
                withStyle(
                    MaterialTheme.typography.labelLarge.toSpanStyle()
                        .copy(fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant),
                ) { append("  ${posLabel(a.pos)}") }
            }
        },
        fontFamily = ReaderFont,
        style = MaterialTheme.typography.titleLarge,
    )
}

@Composable
private fun AcademyArticle(a: Article) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ArticleTitle(a)
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                a.text.forEach { Text(it, fontFamily = ReaderFont, style = MaterialTheme.typography.bodyLarge) }
            }
        }
        a.page?.let { p ->
            TextButton(onClick = { context.openWeb(academyScanUrl(p)) }) { Text("See the printed page") }
        }
    }
}

/** Not found in the 1899 dictionary, or its headword was misread: offer the page where it would be. */
@Composable
private fun AcademyMissing(dict: Dictionary, f: Found) {
    val context = LocalContext.current
    val page = rememberQuery(dict, f.lemma) { dict.academyPageNear(f.lemma) }
    Column {
        WordTitle(f.lemma)
        Text(
            "Not found. The scan may have been misread here, or the word is newer than 1899.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (page != null) {
            TextButton(onClick = { context.openWeb(academyScanUrl(page)) }) { Text("See the page where it would be") }
        }
    }
}

@Composable
private fun Thesaurus(f: Found, onLookup: (String) -> Unit) {
    val open = f.from(Article.OPENTHESAURUS)
    val net = f.from(Article.WORDNET)
    val wikc = f.from(Article.WIKCIONARIO).filter { a -> a.senses.any { it.hasRelated } }
    val wikt = (f.result.headwords + f.result.analyses.flatMap { it.entries })
        .distinctBy { it.word to it.pos }
        .mapNotNull { e -> wiktionarySynonyms(e).takeIf { it.isNotEmpty() }?.let { e to it } }
    if (open.isEmpty() && net.isEmpty() && wikc.isEmpty() && wikt.isEmpty()) {
        Column { NotFound(f) }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        WordTitle(f.lemma)
        if (open.isNotEmpty()) {
            SectionTitle("Synonyms by group (OpenThesaurus)")
            open.forEach { ThesaurusArticle(it, f.lemma, onLookup) }
        }
        if (wikc.isNotEmpty()) {
            SectionTitle("Wikcionario")
            wikc.forEach { ThesaurusArticle(it, f.lemma, onLookup) }
        }
        if (net.isNotEmpty()) {
            SectionTitle("By meaning (WordNet)")
            net.forEach { ThesaurusArticle(it, f.lemma, onLookup) }
        }
        if (wikt.isNotEmpty()) {
            SectionTitle("Wiktionary")
            wikt.forEach { (e, senses) ->
                senses.forEach { ThesaurusSense(it, "${e.word}, ${posLabel(e.pos)}", onLookup) }
            }
        }
    }
}

/** The synonyms noted in the Spanish-English entry ("alegre; contento"), one item per sense. */
private fun wiktionarySynonyms(e: DictEntry): List<RefSense> {
    fun all(s: Sense): List<Sense> = listOf(s) + s.sub.flatMap(::all)
    return e.senses.flatMap(::all).mapNotNull { s ->
        val words = s.synonyms?.split(Regex("[;,]"))?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        if (words.isEmpty()) null
        else RefSense(s.gloss, null, null, words, emptyList(), emptyList(), emptyList())
    }
}

@Composable
private fun ThesaurusArticle(a: Article, lemma: String, onLookup: (String) -> Unit) {
    // Only what isn't already plain from the title.
    val of = listOfNotNull(a.word.takeIf { it != lemma }, posLabel(a.pos).takeIf { it.isNotEmpty() }).joinToString(", ")
    a.senses.filter { it.hasRelated }.forEach { ThesaurusSense(it, of, onLookup) }
}

@Composable
private fun ThesaurusSense(s: RefSense, of: String, onLookup: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val note = buildAnnotatedString {
            if (of.isNotEmpty()) withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append("$of  ") }
            append(s.gloss)
        }
        if (note.isNotEmpty()) {
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        RelatedWords(s, onLookup)
    }
}

/** Synonyms, opposites, broader and narrower words; tap one to look it up. */
@Composable
private fun RelatedWords(s: RefSense, onLookup: (String) -> Unit, modifier: Modifier = Modifier) {
    val link = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary))
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(
            null to s.synonyms, "Opposite" to s.antonyms, "Broader" to s.broader, "Narrower" to s.narrower,
        ).forEach { (label, words) ->
            if (words.isEmpty()) return@forEach
            Text(
                buildAnnotatedString {
                    if (label != null) withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append("$label: ") }
                    words.forEachIndexed { i, w ->
                        if (i > 0) append(", ")
                        // "necio (fig.)": the note isn't part of the word.
                        withLink(LinkAnnotation.Clickable(w, link) { onLookup(w.substringBefore(" (").trim()) }) { append(w) }
                    }
                },
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun OnlineLinks(f: Found) {
    val context = LocalContext.current
    Column {
        WordTitle(f.lemma)
        ONLINE_SOURCES.forEach { s -> SourceRow(s.name, s.note) { context.openWeb(s.url(f.lemma)) } }
    }
}
