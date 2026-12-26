package app.spanishreader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.spanishreader.LibraryViewModel
import app.spanishreader.data.AiClient
import app.spanishreader.data.Anki
import app.spanishreader.data.AnkiCards
import app.spanishreader.data.AnkiNote
import app.spanishreader.data.Dictionary
import app.spanishreader.data.InSentence
import app.spanishreader.data.Vocab
import app.spanishreader.data.WordCardAi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A word to make cards of, and where it could be meant to stand: the place nearest what is on screen first. */
data class AnkiWordTarget(
    val word: String,
    val places: List<Place>,
    val workKey: String,       // what the deck is remembered for: a work, or "news"
    val workTitle: String,
    val source: String,        // "Miguel de Cervantes Saavedra, Don Quijote, Capítulo I"
) {
    data class Place(val at: InSentence, val link: String)
}

/** The dictionary words a form can be, the likeliest first. */
private data class Reading(val lemma: String, val pos: List<String>, val parsing: String, val gloss: String, val grammar: String)

private fun readings(word: String, vocab: Vocab, dict: Dictionary): List<Reading> {
    val r = dict.lookup(word)
    val pos = LinkedHashMap<String, MutableSet<String>>()
    val likely = vocab.wordOf(word, dict)
    if (likely != null) pos.getOrPut(likely.lemma) { linkedSetOf() } += likely.pos
    r.analyses.forEach { if (it.lemma != likely?.lemma) pos.getOrPut(it.lemma) { linkedSetOf() } += it.pos }
    r.headwords.forEach { if (it.word != likely?.lemma) pos.getOrPut(it.word) { linkedSetOf() } += it.pos }
    return pos.map { (lemma, p) ->
        val ps = p.toList()
        Reading(lemma, ps, CardText.parsing(word, lemma, ps, dict), CardText.gloss(lemma, ps, dict), CardText.grammar(lemma, ps, dict))
    }
}

/**
 * Cards of one word, as in the Greek Bible app: one for the form as it stands in the text (its sentence under it;
 * the translation it has there, its parsing, the reference) and one for the dictionary form. Both are shown to
 * edit first. The translation comes from the AI when there is an API key, otherwise it starts as the dictionary's.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AnkiWordSheet(target: AnkiWordTarget, vm: LibraryViewModel, onDismiss: () -> Unit, onMessage: (String) -> Unit) {
    val anki = rememberAnki()
    val scope = rememberCoroutineScope()
    val deck = remember(target) { DeckChoice(vm.ankiPrefs, target.workKey, target.workTitle) }
    val dict = vm.dictionary
    val readings = rememberQuery(target, dict) { dict?.let { readings(target.word, vm.vocab(), it) } ?: emptyList() }

    var place by remember(target) { mutableIntStateOf(0) }
    val here = target.places.getOrNull(place)
    var picked by remember(target) { mutableStateOf<String?>(null) }     // the lemma chosen, by hand or by the AI
    val reading = readings?.let { rs -> rs.firstOrNull { it.lemma == picked } ?: rs.firstOrNull() }
    var ai by remember(target, place) { mutableStateOf<WordCardAi.Answer?>(null) }
    var note by remember(target, place) { mutableStateOf("") }

    // What was typed; null = still what was looked up, which changes with the lemma and when the AI answers.
    var typedTranslation by remember(target, place) { mutableStateOf<String?>(null) }
    var typedParsing by remember(target, place) { mutableStateOf<String?>(null) }
    var typedGloss by remember(target, picked) { mutableStateOf<String?>(null) }
    var waiting by remember(target, place) { mutableStateOf(false) }
    val gloss = typedGloss ?: reading?.gloss.orEmpty()
    val aiReading = ai?.takeIf { picked == null || it.lemma.equals(picked, ignoreCase = true) }
    val translation = typedTranslation ?: ai?.translation ?: if (waiting) "" else reading?.gloss.orEmpty()
    val parsing = typedParsing ?: aiReading?.parsing?.ifEmpty { null } ?: reading?.parsing.orEmpty()

    var formCard by remember(target) { mutableStateOf(target.places.isNotEmpty()) }
    var lemmaCard by remember(target) { mutableStateOf(true) }
    var error by remember(target) { mutableStateOf<String?>(null) }
    var adding by remember(target) { mutableStateOf(false) }

    LaunchedEffect(target, place, readings != null) {
        if (here == null || readings == null) return@LaunchedEffect
        if (!vm.ai.hasKey) {
            note = "This is the dictionary’s meaning. With an API key in Settings, the AI translates the word as it is used here."
            return@LaunchedEffect
        }
        waiting = true
        note = "Translating…"
        try {
            val a = WordCardAi(AiClient(vm.ai.apiKey, vm.ai.model)).word(here.at, target.source)
            ai = a
            note = if (a == null) "The AI gave no translation; this is the dictionary’s meaning." else "Translated by AI from the context."
            // The dictionary word meant here, when the form could be several.
            if (a != null && picked == null) picked = readings.firstOrNull { it.lemma.equals(a.lemma, ignoreCase = true) }?.lemma
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            note = "${e.message} This is the dictionary’s meaning."
        } finally {
            waiting = false
        }
    }

    fun add() {
        val r = reading
        val lemma = r?.lemma ?: target.word
        val notes = ArrayList<AnkiNote>()
        if (formCard && here != null) {
            if (translation.isBlank()) { error = "Write the translation first."; return }
            val full = listOf(parsing.trim(), if (lemma.equals(target.word, ignoreCase = true)) "" else "of $lemma")
                .filter { it.isNotEmpty() }.joinToString(" ")
            notes += AnkiCards.form(target.word, here.at, translation.trim(), full, target.source, here.link)
        }
        if (lemmaCard) {
            if (gloss.isBlank()) { error = "Write the meaning first."; return }
            notes += AnkiCards.lemma(lemma, gloss.trim(), r?.grammar.orEmpty(), if (here == null) "" else target.source, here?.link)
        }
        if (notes.isEmpty()) { error = "Choose a card to add."; return }
        val to = deck.name
        if (to.isEmpty()) { error = "Name the new deck first."; return }
        if (anki.access == AnkiAccess.NoPermission) { anki.ask(); return }
        error = null
        adding = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { anki.anki.add(notes, to) }
                if (result.error != null) {
                    error = ankiMessage(result, "word card")
                } else {
                    deck.save()
                    onMessage(ankiMessage(result, "word card"))
                    onDismiss()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = Anki.message(e)
            } finally {
                adding = false
            }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Anki: ${target.word}", fontFamily = ReaderFont, style = MaterialTheme.typography.titleLarge)
            if (dict == null) {
                MissingDictionary(vm)
                return@Column
            }
            if (readings == null) {
                CircularProgressIndicator()
                return@Column
            }
            AnkiAccessNote(anki)
            if (here != null) {
                CheckLine(formCard, { formCard = it }, "The word as it stands here")
                if (formCard) {
                    Text(
                        buildAnnotatedString {
                            append(here.at.sentence)
                            addStyle(SpanStyle(fontWeight = FontWeight.Bold), here.at.start, here.at.end)
                        },
                        fontFamily = ReaderFont,
                    )
                    if (target.places.size > 1) {
                        TextButton(onClick = { place = (place + 1) % target.places.size }) {
                            Text("Another place (${place + 1} of ${target.places.size})")
                        }
                    }
                    Field("Translation here", translation) { typedTranslation = it }
                    if (note.isNotEmpty()) Note(note)
                    Field("Parsing", parsing) { typedParsing = it }
                }
            }
            CheckLine(lemmaCard, { lemmaCard = it }, "The dictionary form")
            if (readings.size > 1) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    readings.forEach { r ->
                        FilterChip(
                            selected = r == reading,
                            onClick = { picked = r.lemma },
                            label = { Text(r.lemma, fontFamily = ReaderFont) },
                        )
                    }
                }
            }
            if (lemmaCard) {
                if (readings.size <= 1) {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(reading?.lemma ?: target.word) }
                            reading?.grammar?.let { append("  $it") }
                        },
                        fontFamily = ReaderFont,
                    )
                }
                Field("Meaning", gloss) { typedGloss = it }
                if (reading == null) Note("Not in the dictionary: type your own meaning.")
            }
            HorizontalDivider()
            DeckField(deck, anki.decks)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(enabled = !adding && anki.access != AnkiAccess.NotInstalled, onClick = ::add) {
                Text(if (adding) "Adding…" else "Add to Anki")
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, modifier = Modifier.fillMaxWidth())
}

@Composable
internal fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
