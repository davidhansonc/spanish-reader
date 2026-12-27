package app.spanishreader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.spanishreader.LibraryViewModel
import app.spanishreader.data.AiAction
import app.spanishreader.data.AiClient
import app.spanishreader.data.AiRequest
import app.spanishreader.data.Reading
import kotlinx.coroutines.CancellationException

/** One selection sent to the AI: the action picked first, the text, and its context. */
data class AiTarget(
    val action: AiAction,
    val selection: String,
    val context: String,
    val source: String,
)

/**
 * Bottom sheet with Translate / Simplify / Parse / Define tabs for a selection.
 * Each tab is requested the first time it's opened and kept while the sheet is open.
 * Simplify answers in Spanish, so its words can be tapped like those of the text (see [SimplerText]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiSheet(
    target: AiTarget,
    vm: LibraryViewModel,
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val settings = vm.ai
    var action by rememberSaveable(target) { mutableStateOf(target.action) }
    val results = remember(target) { mutableStateMapOf<AiAction, Result<String>>() }
    var attempt by remember { mutableIntStateOf(0) }
    val hasKey = settings.hasKey

    LaunchedEffect(target, action, attempt) {
        if (!hasKey || results[action] != null) return@LaunchedEffect
        val request = AiRequest(action, target.selection, target.context, target.source)
        results[action] = try {
            Result.success(AiClient(settings.apiKey, settings.model).run(request))
        } catch (e: CancellationException) {
            throw e   // user switched tabs or closed the sheet
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    AppSheet(onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                target.selection,
                fontFamily = ReaderFont,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            TabRow(selectedTabIndex = action.ordinal) {
                AiAction.entries.forEach { a ->
                    val inverted = LocalEInk.current && a == action
                    Tab(
                        selected = a == action,
                        onClick = { action = a },
                        text = { Text(a.label) },
                        modifier = if (inverted) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier,
                        selectedContentColor = with(MaterialTheme.colorScheme) { if (inverted) onSecondaryContainer else primary },
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            val result = results[action]
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 520.dp),
                contentAlignment = if (result == null) Alignment.Center else Alignment.TopStart,
            ) {
                when {
                    !hasKey -> Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("Add your Anthropic API key in Settings to use Translate, Simplify, Parse and Define.")
                        MainButton(onClick = onOpenSettings) { Text("Open Settings") }
                    }
                    result == null -> Busy()
                    result.isFailure -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            result.exceptionOrNull()?.message ?: "Something went wrong.",
                            color = MaterialTheme.colorScheme.error,
                        )
                        OutlinedButton(onClick = { results.remove(action); attempt++ }) { Text("Try again") }
                    }
                    action == AiAction.Simplify -> SimplerText(result.getOrDefault(""), vm)
                    else -> SelectionContainer {
                        Text(
                            result.getOrDefault(""),
                            fontFamily = ReaderFont,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                        )
                    }
                }
            }
            Text(
                "AI answers can contain mistakes. Model: ${settings.model}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * The passage in simpler Spanish. A tapped word shows its card, as in the text; tapping the card shows the word's
 * Reference entries in place of the passage, and ← or Back returns to it.
 */
@Composable
private fun SimplerText(text: String, vm: LibraryViewModel) {
    val taps = remember(text) { WordTapState() }
    // The words looked up: the one tapped, then any lemmas followed from it. Empty = the passage shows.
    val words = remember(text) { mutableStateListOf<String>() }
    var here by remember(text) { mutableStateOf<Reading?>(null) }
    val scroll = rememberScrollState()
    val toolbar = LocalTextToolbar.current

    if (words.isEmpty()) {
        WordTapArea(
            state = taps,
            dict = vm.dictionary,
            enabled = vm.prefs.tapWords,
            referenceOpen = false,
            selecting = { toolbar.status == TextToolbarStatus.Shown },
            onReference = { w, gloss -> taps.close(); here = gloss?.reading; words.add(w.word) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp),   // room for a card beside a short text
        ) {
            SelectionContainer {
                Box(Modifier.verticalScroll(scroll)) {
                    TapText(text, blockKey = "simpler", style = MaterialTheme.typography.bodyLarge.copy(fontFamily = ReaderFont))
                }
            }
        }
    } else {
        fun back() { words.removeAt(words.lastIndex) }
        BackHandler { back() }
        Column(Modifier.fillMaxWidth().height(480.dp)) {
            TextButton(onClick = ::back) {
                Text(if (words.size > 1) "← ${words[words.lastIndex - 1].take(24)}" else "← Simpler text")
            }
            ReferenceBody(
                dict = vm.dictionary,
                vm = vm,
                query = words.last(),
                onLookup = { words.add(it) },
                modifier = Modifier.weight(1f),
                here = here.takeIf { words.size == 1 },
            ) {}
        }
    }
}
