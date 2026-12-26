package app.spanishreader.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.spanishreader.data.Anki
import app.spanishreader.data.AnkiPrefs
import app.spanishreader.data.AnkiResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What stands in the way of adding cards. */
enum class AnkiAccess { Ready, NotInstalled, NoPermission }

/** AnkiDroid as an Anki sheet sees it: asks for its permission when the sheet opens, then lists its decks. */
class AnkiState(val anki: Anki) {
    var access by mutableStateOf(check())
    var decks by mutableStateOf<List<String>>(emptyList())
    var ask: () -> Unit = {}

    fun check() = when {
        !anki.isInstalled -> AnkiAccess.NotInstalled
        !anki.isPermitted -> AnkiAccess.NoPermission
        else -> AnkiAccess.Ready
    }
}

@Composable
fun rememberAnki(): AnkiState {
    val context = LocalContext.current
    val state = remember { AnkiState(Anki(context.applicationContext)) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { state.access = state.check() }
    state.ask = { launcher.launch(Anki.PERMISSION) }
    LaunchedEffect(Unit) { if (state.access == AnkiAccess.NoPermission) state.ask() }
    LaunchedEffect(state.access) {
        if (state.access == AnkiAccess.Ready) {
            state.decks = withContext(Dispatchers.IO) { runCatching { state.anki.decks() }.getOrDefault(emptyList()) }
        }
    }
    return state
}

@Composable
fun AnkiAccessNote(state: AnkiState) {
    when (state.access) {
        AnkiAccess.Ready -> Unit
        AnkiAccess.NotInstalled -> Text(
            "AnkiDroid isn’t installed. Install it to add cards.",
            color = MaterialTheme.colorScheme.error,
        )
        AnkiAccess.NoPermission -> Column {
            Text("AnkiDroid needs to let this app add cards.", color = MaterialTheme.colorScheme.error)
            OutlinedButton(onClick = state.ask) { Text("Allow") }
        }
    }
}

/** The deck chosen on an Anki sheet, remembered for the book or for every book once cards are added to it. */
class DeckChoice(private val prefs: AnkiPrefs, private val workKey: String, title: String) {
    var deck by mutableStateOf(prefs.deck(workKey, title))
    /** Not null while a new deck's name is being typed. */
    var newName by mutableStateOf<String?>(null)
    var everyBook by mutableStateOf(prefs.oneDeck)

    /** The deck to add to; "" while a new one has no name. */
    val name: String
        get() = newName?.split("::")?.map { it.trim() }?.filter { it.isNotEmpty() }?.joinToString("::") ?: deck

    fun save() = prefs.saveDeck(workKey, name, everyBook)
}

@Composable
fun DeckField(choice: DeckChoice, decks: List<String>) {
    val isNew = decks.isNotEmpty() && decks.none { it.equals(choice.deck, ignoreCase = true) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Deck", style = MaterialTheme.typography.labelLarge)
        Dropdown(
            text = if (choice.newName != null) "New deck…" else shownDeck(choice.deck) + if (isNew) " (new)" else "",
            options = (if (isNew || decks.isEmpty()) listOf(choice.deck) else emptyList()) + decks + null,
            label = { it?.let(::shownDeck) ?: "New deck…" },
            onPick = { if (it == null) choice.newName = "" else { choice.newName = null; choice.deck = it } },
        )
        choice.newName?.let { name ->
            OutlinedTextField(
                value = name,
                onValueChange = { choice.newName = it },
                singleLine = true,
                label = { Text("Name (:: makes a subdeck)") },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        CheckLine(choice.everyBook, { choice.everyBook = it }, "Use this deck for every book")
    }
}

private fun shownDeck(name: String) = name.replace("::", " › ")

@Composable
fun CheckLine(checked: Boolean, onChange: (Boolean) -> Unit, label: String) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked, onCheckedChange = null)
        Text(label)
    }
}

/** A button showing the choice made, opening the list of [options]. */
@Composable
fun <T> Dropdown(text: String, options: List<T>, label: (T) -> String, onPick: (T) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(text, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { o ->
                DropdownMenuItem(text = { Text(label(o)) }, onClick = { open = false; onPick(o) })
            }
        }
    }
}

/** "Added 12 words to Anki; 3 already there", or what went wrong. */
fun ankiMessage(r: AnkiResult, what: String): String {
    fun s(n: Int) = if (n == 1) "1 $what" else "$n ${what}s"
    val done = listOfNotNull(
        if (r.added > 0) "Added ${s(r.added)} to Anki" else null,
        if (r.alreadyThere > 0) (if (r.added > 0) "${r.alreadyThere} already there" else "Already in Anki") else null,
    ).joinToString("; ")
    return listOfNotNull(done.ifEmpty { null }, r.error).joinToString(". ").ifEmpty { "Nothing added" }
}
