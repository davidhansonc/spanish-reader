package app.spanishreader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.spanishreader.LibraryViewModel
import app.spanishreader.UpdateState
import app.spanishreader.data.Library
import app.spanishreader.data.LibraryManifest
import app.spanishreader.data.NEWS_SOURCES

/** Shown when no library is installed yet. */
@Composable
fun SetupScreen(vm: LibraryViewModel, error: String?) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Spanish Reader", style = MaterialTheme.typography.headlineMedium, fontFamily = ReaderFont)
        Text(
            "The library of public domain Spanish texts (Project Gutenberg) needs to be downloaded once. " +
                "Wi-Fi is recommended.",
            textAlign = TextAlign.Center,
        )
        if (error != null) Text(error, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        UpdateControls(vm, firstInstall = true)
        // A key on the field resets it after a restore fills in the token.
        var restored by remember { mutableIntStateOf(0) }
        key(restored) { GitHubTokenField(vm.ai, onChange = vm.keysBackup::updateLater) }
        KeysBackupControls(vm.keysBackup, onRestored = { restored++ }, compact = true)
    }
}

/** Library info, update check and attribution. */
@Composable
fun AboutScreen(library: Library, vm: LibraryViewModel, onBack: () -> Unit) {
    val meta = rememberQuery(library) {
        listOf("built_at", "corpus_versions").associateWith { library.meta(it) }
    }
    ScreenScaffold(title = "About", onBack = onBack) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Library", style = MaterialTheme.typography.titleMedium)
            Text("Built: ${meta?.get("built_at") ?: "—"}")
            meta?.get("corpus_versions")?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            UpdateControls(vm, firstInstall = false)

            HorizontalDivider()
            Text("Dictionaries and thesauruses", style = MaterialTheme.typography.titleMedium)
            val dict = vm.dictionary
            if (dict == null) {
                Text(
                    "The Reference section and Look up work without the internet once the " +
                        "dictionaries are downloaded.",
                )
            } else {
                val dictMeta = rememberQuery(dict) {
                    listOf("built_at", "entries", "forms").associateWith { dict.meta(it) }
                }
                Text("Built: ${dictMeta?.get("built_at") ?: "—"}")
                Text(
                    "${dictMeta?.get("entries") ?: "—"} entries, ${dictMeta?.get("forms") ?: "—"} inflected forms",
                    style = MaterialTheme.typography.bodySmall,
                )
                val sources = rememberQuery(dict) { dict.sources }.orEmpty()
                sources.forEach {
                    Text("${it.name}: ${"%,d".format(it.entries)} entries. ${it.license}.", style = MaterialTheme.typography.bodySmall)
                }
            }
            UpdateControls(
                state = vm.dictUpdate,
                what = "dictionary",
                firstInstall = dict == null,
                onCheck = vm::checkDictionary,
                onDownload = vm::downloadDictionary,
                onCancel = vm::cancelDictionaryDownload,
                centered = false,
            )

            HorizontalDivider()
            Text("Texts and licenses", style = MaterialTheme.typography.titleMedium)
            Text(
                "Spanish texts from Project Gutenberg (gutenberg.org), public domain in the USA. " +
                    "Check the laws of your country before using them elsewhere.",
            )
            Text(
                "The texts have been split into chapters and paragraphs, and the Project Gutenberg " +
                    "header, footer and license text removed. This app is not affiliated with Project Gutenberg.",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "News articles come straight from the feeds of " +
                    NEWS_SOURCES.joinToString(", ") { "${it.name} (${it.license})" } +
                    ", shown as text without their pictures. A few are reprints from agencies with their own terms.",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                "Dictionary definitions and word forms from Wiktionary (en.wiktionary.org), " +
                    "CC BY-SA 4.0, as extracted by the spanish_data project (github.com/doozan/spanish_data). " +
                    "Definitions in Spanish from Wikcionario (es.wiktionary.org), CC BY-SA 3.0. " +
                    "Synonyms from OpenThesaurus-es, LGPL 2.1, and from the Spanish WordNet of the Multilingual " +
                    "Central Repository 3.0, CC BY 3.0, with glosses from Princeton WordNet 3.0, " +
                    "© 2006 Princeton University. The Academy's 1899 dictionary is in the public domain; its text " +
                    "was read by machine from the Internet Archive's scan. " +
                    "The grammatical analyses are worked out by this app's own rules and can be wrong.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun UpdateControls(vm: LibraryViewModel, firstInstall: Boolean) = UpdateControls(
    state = vm.update,
    what = "library",
    firstInstall = firstInstall,
    onCheck = vm::checkForUpdate,
    onDownload = vm::download,
    onCancel = vm::cancelDownload,
)

/** Check / download / progress controls for the library or the offline dictionary. */
@Composable
fun UpdateControls(
    state: UpdateState,
    what: String,                 // "library", "dictionary"
    firstInstall: Boolean,
    onCheck: () -> Unit,
    onDownload: (LibraryManifest) -> Unit,
    onCancel: () -> Unit,
    centered: Boolean = firstInstall,
) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        when (val u = state) {
            UpdateState.Idle ->
                OutlinedButton(onClick = onCheck) {
                    Text(if (firstInstall) "Check for the $what" else "Check for updates")
                }
            UpdateState.Checking -> CircularProgressIndicator()
            UpdateState.UpToDate -> {
                Text("The $what is up to date.")
                OutlinedButton(onClick = onCheck) { Text("Check again") }
            }
            is UpdateState.Available -> {
                Text(
                    if (firstInstall) "${what.replaceFirstChar { it.uppercase() }}: ${u.manifest.sizeMb} MB"
                    else "A new $what is available (${u.manifest.sizeMb} MB).",
                )
                Button(onClick = { onDownload(u.manifest) }) { Text("Download") }
            }
            is UpdateState.AppTooOld ->
                Text("A newer $what is available, but it needs a newer version of the app.")
            is UpdateState.Downloading -> {
                LinearProgressIndicator(progress = { u.progress }, modifier = Modifier.fillMaxWidth())
                Text(if (u.progress >= 1f) "Unpacking…" else "${(u.progress * 100).toInt()}%")
                OutlinedButton(onClick = onCancel) { Text("Cancel") }
            }
            is UpdateState.Failed -> {
                Text(u.message, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onCheck) { Text("Try again") }
            }
        }
    }
}
