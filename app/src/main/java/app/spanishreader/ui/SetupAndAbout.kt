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
        }
    }
}

@Composable
private fun UpdateControls(vm: LibraryViewModel, firstInstall: Boolean) {
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = if (firstInstall) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        when (val u = vm.update) {
            UpdateState.Idle ->
                OutlinedButton(onClick = vm::checkForUpdate) {
                    Text(if (firstInstall) "Check for library" else "Check for updates")
                }
            UpdateState.Checking -> CircularProgressIndicator()
            UpdateState.UpToDate -> {
                Text("The library is up to date.")
                OutlinedButton(onClick = vm::checkForUpdate) { Text("Check again") }
            }
            is UpdateState.Available -> {
                Text(if (firstInstall) "Library: ${u.manifest.sizeMb} MB" else "A new library is available (${u.manifest.sizeMb} MB).")
                Button(onClick = { vm.download(u.manifest) }) { Text("Download") }
            }
            is UpdateState.AppTooOld ->
                Text("A newer library is available, but it needs a newer version of the app.")
            is UpdateState.Downloading -> {
                LinearProgressIndicator(progress = { u.progress }, modifier = Modifier.fillMaxWidth())
                Text(if (u.progress >= 1f) "Unpacking…" else "${(u.progress * 100).toInt()}%")
                OutlinedButton(onClick = vm::cancelDownload) { Text("Cancel") }
            }
            is UpdateState.Failed -> {
                Text(u.message, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = vm::checkForUpdate) { Text("Try again") }
            }
        }
    }
}
