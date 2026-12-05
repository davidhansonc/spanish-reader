package app.spanishreader.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.spanishreader.data.Correction
import app.spanishreader.data.CorrectionStore
import app.spanishreader.data.Library
import app.spanishreader.data.PatchState
import app.spanishreader.data.Patcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Every saved correction, newest first, with whether it still applies to the
 * current library. "Save file" writes them all as corrections.json (Downloads, Drive, ...)
 * for pipeline/corrections_tool.py merge; "Share" sends the same JSON as text.
 */
@Composable
fun CorrectionsScreen(library: Library, store: CorrectionStore, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val list = store.all.sortedByDescending { it.createdAt }
    val states = rememberQuery(library, store.all) { stateOf(library, store.all) }
    val builtIn = states?.filterValues { it == PatchState.BUILT_IN }?.keys.orEmpty()
    var saveResult by remember { mutableStateOf<String?>(null) }

    // System "Save as" screen: the user picks Downloads, Drive, etc.
    val saveFile = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val json = store.exportJson()
        scope.launch {
            saveResult = try {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray()) }
                }
                "Saved ${store.all.size} corrections."
            } catch (e: Exception) {
                "Couldn't save: ${e.message ?: e}"
            }
        }
    }

    ScreenScaffold(
        title = "Text corrections",
        subtitle = saveResult ?: "${list.size} saved",
        onBack = onBack,
        actions = {
            TextButton(enabled = list.isNotEmpty(), onClick = { saveFile.launch("corrections.json") }) {
                Text("Save file")
            }
            TextButton(enabled = list.isNotEmpty(), onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_SUBJECT, "corrections.json")
                    putExtra(Intent.EXTRA_TEXT, store.exportJson())
                }
                context.startActivity(Intent.createChooser(send, "Export corrections"))
            }) { Text("Share") }
        },
    ) { padding ->
        if (list.isEmpty()) {
            Text(
                "No corrections yet. In the reader, select the wrong text and choose Fix.",
                Modifier.padding(padding).padding(16.dp),
            )
            return@ScreenScaffold
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
        ) {
            if (builtIn.isNotEmpty()) item {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${builtIn.size} already in the library text.",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = { scope.launch { store.delete(builtIn) } }) { Text("Remove those") }
                }
                HorizontalDivider()
            }
            items(list, key = { it.id }) { c ->
                CorrectionRow(c, states?.get(c.id)) { scope.launch { store.delete(setOf(c.id)) } }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun CorrectionRow(c: Correction, state: PatchState?, onDelete: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${c.label} · ${c.citation}",
                Modifier.weight(1f),
                fontFamily = ReaderFont,
                style = MaterialTheme.typography.titleSmall,
            )
            TextButton(onClick = onDelete) { Text("Delete") }
        }
        Text("${c.original}  →  ${c.corrected.ifEmpty { "(deleted)" }}", fontFamily = ReaderFont)
        val status = when (state) {
            PatchState.APPLIED -> "applied"
            PatchState.BUILT_IN -> "already in library"
            PatchState.STALE -> "no longer matches the text"
            null -> "paragraph not in this library"
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(c.kind.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Text(
                status,
                style = MaterialTheme.typography.labelSmall,
                color = if (state == PatchState.APPLIED) MaterialTheme.colorScheme.secondary
                else MaterialTheme.colorScheme.error,
            )
        }
        c.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    }
}

/** Check each correction against the current spanish.db. Missing paragraph -> no entry. */
private fun stateOf(library: Library, all: List<Correction>): Map<String, PatchState> {
    val out = mutableMapOf<String, PatchState>()
    all.groupBy { it.workKey to it.chapterRef }.forEach { (key, cs) ->
        val chapterId = library.findChapter(key.first, key.second) ?: return@forEach
        val paragraphs = library.paragraphs(chapterId).associateBy { it.n }
        cs.groupBy { it.n }.forEach { (pk, group) ->
            val p = paragraphs[pk] ?: return@forEach
            out += Patcher.apply(p.text, group).states
        }
    }
    return out
}
