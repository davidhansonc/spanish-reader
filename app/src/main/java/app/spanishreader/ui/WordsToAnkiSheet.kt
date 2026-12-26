package app.spanishreader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.spanishreader.LibraryViewModel
import app.spanishreader.data.AiClient
import app.spanishreader.data.Anki
import app.spanishreader.data.AnkiCards
import app.spanishreader.data.AnkiFronts
import app.spanishreader.data.AnkiNote
import app.spanishreader.data.BookWords
import app.spanishreader.data.Chapter
import app.spanishreader.data.ChapterContext
import app.spanishreader.data.Dictionary
import app.spanishreader.data.InSentence
import app.spanishreader.data.Library
import app.spanishreader.data.PlaceLink
import app.spanishreader.data.Vocab
import app.spanishreader.data.WordCardAi
import app.spanishreader.data.WordFilter
import app.spanishreader.data.WordPick
import app.spanishreader.data.WordPicks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Forms sent to the AI at one press, so that a whole book isn't by accident. */
private const val TRANSLATE_AT_ONCE = 400

/**
 * Words to Anki, as in the Greek Bible app: cards for the words of a chapter or the whole book that are used no more,
 * and no less, than so many times. Either the dictionary forms with their meaning, or the forms in the text,
 * each with its sentence and the AI's translation of it there (the dictionary's meaning without an API key).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WordsToAnkiSheet(
    library: Library,
    ctx: ChapterContext,
    vm: LibraryViewModel,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val prefs = vm.ankiPrefs
    val dict = vm.dictionary
    val anki = rememberAnki()
    val scope = rememberCoroutineScope()
    val deck = remember { DeckChoice(prefs, ctx.work.key, ctx.work.displayTitle) }

    var filter by remember {
        mutableStateOf(
            WordFilter(prefs.forms, ctx.chapter, prefs.atLeast, prefs.atMost, prefs.countInBook, prefs.names),
        )
    }
    val vocab = rememberQuery(Unit) { vm.vocab() }
    val book = rememberQuery(dict, vocab) { if (dict != null && vocab != null) BookWords(library, ctx.work.id, vocab, dict) else null }
    var inAnki by remember { mutableStateOf<AnkiFronts?>(null) }
    var picks by remember { mutableStateOf<WordPicks?>(null) }
    var showList by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val translations = remember { mutableStateMapOf<String, String>() }      // of the forms, by form

    LaunchedEffect(anki.access) {
        if (anki.access == AnkiAccess.Ready) {
            inAnki = withContext(Dispatchers.IO) { runCatching { anki.anki.fronts() }.getOrNull() }
        }
    }
    LaunchedEffect(book, filter, inAnki) {
        val b = book ?: return@LaunchedEffect
        picks = null
        delay(150)                              // numbers come a digit at a time
        picks = withContext(Dispatchers.IO) { b.pick(filter, inAnki) }
    }

    val hasAi = vm.ai.hasKey
    val new = picks?.new.orEmpty()
    val untranslated = if (filter.forms && hasAi) new.filter { it.front !in translations } else emptyList()
    val ready = if (filter.forms && hasAi) new.filter { !translations[it.front].isNullOrBlank() } else new

    fun sourceOf(p: WordPick) = listOfNotNull(
        ctx.authorName.takeIf { it.isNotEmpty() },
        ctx.work.displayTitle,
        p.first.chapter.labelIn(ctx.work).takeIf { ctx.work.chapterCount > 1 },
    ).joinToString(", ")

    fun translate() {
        busy = "Translating…"
        error = null
        scope.launch {
            val some = untranslated.take(TRANSLATE_AT_ONCE)
            var done = 0
            try {
                val ai = WordCardAi(AiClient(vm.ai.apiKey, vm.ai.model))
                val three = Semaphore(3)
                coroutineScope {
                    some.chunked(WordCardAi.LOT).map { lot ->
                        async {
                            three.withPermit {
                                val list = withContext(Dispatchers.IO) {
                                    lot.map { WordCardAi.Item(it.inSentence(), it.word.lemma, it.parsing(dict!!)) }
                                }
                                ai.forms(list, "${ctx.authorName}, ${ctx.work.displayTitle}").forEachIndexed { i, t ->
                                    translations.putIfAbsent(lot[i].front, t)
                                }
                                done += lot.size
                                busy = "Translating… $done of ${some.size}"
                            }
                        }
                    }.awaitAll()
                }
                showList = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            } finally {
                busy = null
            }
        }
    }

    fun add() {
        val to = deck.name
        if (to.isEmpty()) { error = "Name the new deck first."; return }
        if (anki.access == AnkiAccess.NoPermission) { anki.ask(); return }
        val d = dict ?: return
        error = null
        busy = "Adding…"
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val notes = ready.mapNotNull { p ->
                        note(p, if (filter.forms && hasAi) translations[p.front] else null, filter.forms, sourceOf(p), ctx.work.key, d)
                    }
                    anki.anki.add(notes, to)
                }
                if (result.error != null) {
                    error = ankiMessage(result, "word")
                    inAnki = withContext(Dispatchers.IO) { runCatching { anki.anki.fronts() }.getOrNull() }
                } else {
                    prefs.forms = filter.forms
                    prefs.atLeast = filter.atLeast
                    prefs.atMost = filter.atMost
                    prefs.countInBook = filter.countInBook
                    prefs.names = filter.names
                    deck.save()
                    onMessage(ankiMessage(result, if (filter.forms) "form" else "word"))
                    onDismiss()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = Anki.message(e)
            } finally {
                busy = null
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(
            Modifier.fillMaxWidth().imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "title") { Text("Words to Anki", style = MaterialTheme.typography.titleLarge) }
            if (dict == null) {
                item(key = "dict") { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { MissingDictionary(vm) } }
                return@LazyColumn
            }
            item(key = "filters") {
                Filters(filter, { filter = it }, book?.chapters.orEmpty(), ctx, vocab, enabled = busy == null)
            }
            item(key = "count") {
                val p = picks
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (p == null) CircularProgressIndicator() else Text(countLine(p, filter.forms, inAnki != null))
                    if (filter.forms) {
                        Note(
                            if (hasAi) "Each form with its sentence and the AI’s translation of it there. The number of uses is the dictionary word’s."
                            else "Each form with its sentence and the dictionary’s meaning. With an API key in Settings, the AI translates each form as it is used there.",
                        )
                    }
                    val blank = if (filter.forms && hasAi) new.count { translations[it.front]?.isBlank() == true } else 0
                    if (blank > 0) Note("$blank without a translation: left out unless you type one.")
                }
            }
            item(key = "deck") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider()
                    AnkiAccessNote(anki)
                    DeckField(deck, anki.decks)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    val lot = minOf(untranslated.size, TRANSLATE_AT_ONCE)
                    val translateLabel = "Translate " + (if (lot < untranslated.size) "$lot of ${untranslated.size}" else "$lot") + " with AI"
                    val toAdd = ready.isNotEmpty() || untranslated.isEmpty()
                    if (toAdd) {
                        Button(
                            enabled = busy == null && ready.isNotEmpty() && anki.access != AnkiAccess.NotInstalled,
                            onClick = ::add,
                        ) { Text(busy ?: if (ready.isEmpty()) "Nothing to add" else "Add ${counted(ready.size, filter.forms)} to Anki") }
                        if (untranslated.isNotEmpty() && busy == null) {
                            OutlinedButton(onClick = ::translate) { Text(translateLabel) }
                        }
                    } else {
                        Button(enabled = busy == null, onClick = ::translate) { Text(busy ?: translateLabel) }
                    }
                }
            }
            if (new.isNotEmpty()) {
                item(key = "show") {
                    TextButton(onClick = { showList = !showList }) {
                        Text((if (showList) "Hide the " else "Show the ") + if (filter.forms) "forms" else "words")
                    }
                }
            }
            if (showList) {
                items(new, key = { "w|${it.front}" }) { p ->
                    PickRow(p, filter.forms, dict, translations[p.front]) { translations[p.front] = it }
                }
            }
        }
    }
}

@Composable
private fun Filters(
    f: WordFilter,
    onChange: (WordFilter) -> Unit,
    chapters: List<Chapter>,
    ctx: ChapterContext,
    vocab: Vocab?,
    enabled: Boolean,
) {
    val set = { new: WordFilter -> if (enabled) onChange(new) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Cards for", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!f.forms, { set(f.copy(forms = false)) }, { Text("Dictionary forms") })
            FilterChip(f.forms, { set(f.copy(forms = true)) }, { Text("Forms in the text") })
        }
        if (ctx.work.chapterCount > 1) {
            Text("Words of", style = MaterialTheme.typography.labelLarge)
            Dropdown(
                text = f.chapter?.labelIn(ctx.work) ?: "The whole book",
                options = listOf<Chapter?>(null) + chapters,
                label = { it?.labelIn(ctx.work) ?: "The whole book" },
                onPick = { set(f.copy(chapter = it)) },
            )
        }
        Text("Used this many times", style = MaterialTheme.typography.labelLarge)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NumberField("At least", f.atLeast.takeIf { it > 1 }, "1", Modifier.weight(1f)) { set(f.copy(atLeast = it ?: 1)) }
            NumberField("At most", f.atMost.takeIf { it > 0 }, "any", Modifier.weight(1f)) { set(f.copy(atMost = it ?: 0)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!f.countInBook, { set(f.copy(countInBook = false)) }, { Text("In the whole library") })
            FilterChip(f.countInBook, { set(f.copy(countInBook = true)) }, { Text("In this book") })
        }
        if (!f.countInBook && f.atMost > 0 && vocab != null) {
            Note("Leaves out the ${"%,d".format(vocab.commonerThan(f.atMost))} most common words of the library.")
        }
        CheckLine(f.names, { set(f.copy(names = it)) }, "Include names")
    }
}

@Composable
private fun NumberField(label: String, value: Int?, empty: String, modifier: Modifier, onChange: (Int?) -> Unit) {
    var text by remember { mutableStateOf(value?.toString().orEmpty()) }
    OutlinedTextField(
        value = text,
        onValueChange = { t ->
            text = t.filter { it.isDigit() }.take(8)
            onChange(text.toIntOrNull()?.takeIf { it > 0 })
        },
        label = { Text(label) },
        placeholder = { Text(empty) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
private fun PickRow(p: WordPick, forms: Boolean, dict: Dictionary, translation: String?, onTranslation: (String) -> Unit) {
    val detail = rememberQuery(p, forms) {
        if (forms) "${p.word.lemma} · ${p.parsing(dict)}" else CardText.gloss(p.word, dict)
    }
    Column(Modifier.fillMaxWidth()) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontFamily = ReaderFont)) { append(p.front) }
                append("  ")
                append(detail.orEmpty())
                if (!forms) append(" · ${"%,d".format(p.used)}×")
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        if (forms && translation != null) {
            OutlinedTextField(translation, onTranslation, singleLine = true, modifier = Modifier.fillMaxWidth(), label = { Text("Translation") })
        }
    }
}

private fun counted(n: Int, forms: Boolean) = "%,d ".format(n) + (if (forms) "form" else "word") + if (n == 1) "" else "s"

private fun countLine(p: WordPicks, forms: Boolean, checked: Boolean): String {
    val n = p.new.size
    return "New: ${counted(n, forms)}" + (if (n > 0) " (%,d cards)".format(2 * n) else "") + when {
        !checked -> ". Couldn’t check which are already in Anki."
        p.alreadyThere > 0 -> ". Already in Anki: %,d.".format(p.alreadyThere)
        else -> "."
    }
}

private fun WordPick.inSentence(): InSentence = Vocab.sentenceAround(first.paragraph.text, first.start, first.end)

private fun WordPick.parsing(dict: Dictionary) = CardText.parsing(front, word.lemma, word.pos, dict)

/** The note for a word, or null when there is no meaning to put on it. */
private fun note(p: WordPick, translation: String?, form: Boolean, source: String, workKey: String, dict: Dictionary): AnkiNote? {
    val meaning = (translation ?: CardText.gloss(p.word, dict)).trim().ifEmpty { return null }
    val link = PlaceLink(workKey, p.first.chapter.ref, p.first.paragraph.n).toString()
    if (!form) return AnkiCards.lemma(p.front, meaning, CardText.grammar(p.word.lemma, p.word.pos, dict), source, link)
    val parsing = p.parsing(dict) + if (p.front.equals(p.word.lemma, ignoreCase = true)) "" else " of ${p.word.lemma}"
    return AnkiCards.form(p.front, p.inSentence(), meaning, parsing, source, link)
}
