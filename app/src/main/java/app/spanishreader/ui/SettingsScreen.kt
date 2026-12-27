package app.spanishreader.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.spanishreader.data.AiClient
import app.spanishreader.data.AiSettings
import app.spanishreader.data.GoogleTranslate
import app.spanishreader.data.KeysBackup
import app.spanishreader.data.Lang
import app.spanishreader.data.ReadingPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    ai: AiSettings,
    backup: KeysBackup,
    prefs: ReadingPrefs,
    bookmarkSyncError: String? = null,
    onBack: () -> Unit,
) {
    var apiKeyText by remember { mutableStateOf(ai.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(ai.model) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    var restored by remember { mutableIntStateOf(0) }    // bumps to reload the token field after a restore

    fun save() {
        val changed = ai.apiKey != apiKeyText || ai.model != model
        ai.apiKey = apiKeyText
        ai.model = model
        if (changed) backup.updateLater()       // keep the backup file in step
    }
    // Also save when leaving by the system back gesture.
    DisposableEffect(Unit) { onDispose { save() } }

    ScreenScaffold(title = "Settings", onBack = { save(); onBack() }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = prefs.eInk, onValueChange = { prefs.eInk = it }, role = Role.Switch),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("E-ink mode")
                    Text(
                        "Plain black on white, with stronger outlines and no animations, for a black and white e-ink screen. " +
                            "This device only.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = prefs.eInk, onCheckedChange = null)
            }

            HorizontalDivider()
            Text("Reading", style = MaterialTheme.typography.titleMedium)
            var tapWords by remember { mutableStateOf(prefs.tapWords) }
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(value = tapWords, onValueChange = { tapWords = it; prefs.tapWords = it }, role = Role.Switch),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Tap a word for its meaning")
                    Text(
                        "Shows a small card with the word’s meaning and parsing. Tap the card for the full entry.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = tapWords, onCheckedChange = null)
            }

            HorizontalDivider()
            Text("AI help (Translate, Simplify, Parse, Define)", style = MaterialTheme.typography.titleMedium)
            Text(
                "Select text in the reader to translate it, put it in simpler Spanish, parse or define it with Claude. " +
                    "This uses your own Anthropic API key and is billed to your account. " +
                    "Create a key in the Claude Console at platform.claude.com.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                value = apiKeyText,
                onValueChange = { apiKeyText = it.trim(); status = null },
                label = { Text("Anthropic API key") },
                placeholder = { Hint("sk-ant-…") },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                trailingIcon = {
                    TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Hide" else "Show") }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "The key is stored only on this device, in the app's private storage, and is not included in Android's " +
                    "backups. To keep it through an uninstall, use the backup file below.",
                style = MaterialTheme.typography.bodySmall,
            )

            Text("Model", style = MaterialTheme.typography.titleSmall)
            AiSettings.MODELS.forEach { (id, label) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(selected = model == id, onClick = { model = id; status = null }, role = Role.RadioButton)
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = model == id, onClick = null)
                    Text(label, Modifier.padding(start = 12.dp))
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MainButton(onClick = { save(); status = "Saved." }) { Text("Save") }
                OutlinedButton(
                    enabled = apiKeyText.isNotBlank(),
                    onClick = {
                        save()
                        status = "Testing…"
                        scope.launch {
                            status = try {
                                AiClient(apiKeyText, model).test()
                                "Key works with $model."
                            } catch (e: Exception) {
                                e.message ?: e.toString()
                            }
                        }
                    },
                ) { Text("Test key") }
                if (apiKeyText.isNotBlank()) {
                    TextButton(onClick = { apiKeyText = ""; save(); status = "Key removed." }) { Text("Remove") }
                }
            }
            status?.let { Text(it) }

            HorizontalDivider()
            Text(
                "When you use these actions, the selected text, the paragraph around it and the work's title are " +
                    "sent to Anthropic, and nothing else.",
                style = MaterialTheme.typography.bodySmall,
            )

            HorizontalDivider()
            Text("Google Translate", style = MaterialTheme.typography.titleMedium)
            key(restored) { GoogleKeyField(ai, onChange = backup::updateLater) }

            HorizontalDivider()
            Text("GitHub", style = MaterialTheme.typography.titleMedium)
            key(restored) { GitHubTokenField(ai, onChange = backup::updateLater) }
            if (ai.githubToken.isNotBlank() && bookmarkSyncError != null) {
                Text("Bookmarks sync: $bookmarkSyncError", color = MaterialTheme.colorScheme.error)
            }

            HorizontalDivider()
            Text("Backup file", style = MaterialTheme.typography.titleMedium)
            KeysBackupControls(backup, onRestored = {
                apiKeyText = ai.apiKey; model = ai.model; restored++
            })

        }
    }
}

/** Google Cloud API key, for translating phrases in Reference. Saved as you type. */
@Composable
private fun GoogleKeyField(ai: AiSettings, onChange: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var googleKey by remember { mutableStateOf(ai.googleKey) }
    var show by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Look up more than one word in Reference, in Spanish or English, to have Google translate it. " +
                "This uses your own Google Cloud API key.",
            style = MaterialTheme.typography.bodyMedium,
        )
        OutlinedTextField(
            value = googleKey,
            onValueChange = { googleKey = it.trim(); ai.googleKey = googleKey; status = null; onChange() },
            label = { Text("Google Cloud API key") },
            placeholder = { Hint("AIza…") },
            singleLine = true,
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            trailingIcon = { TextButton(onClick = { show = !show }) { Text(if (show) "Hide" else "Show") } },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                enabled = googleKey.isNotBlank(),
                onClick = {
                    status = "Testing…"
                    scope.launch {
                        status = try {
                            "Key works: buenos días = " + GoogleTranslate(googleKey).translate("buenos días", Lang.Spanish).text
                        } catch (e: Exception) {
                            e.message ?: e.toString()
                        }
                    }
                },
            ) { Text("Test key") }
            TextButton(onClick = { context.openWeb("https://console.cloud.google.com/apis/library/translate.googleapis.com") }) {
                Text("Get a key")
            }
        }
        status?.let { Text(it) }
        Text(
            "In Google Cloud: enable the Cloud Translation API in a project with billing, then make a key under " +
                "Credentials and limit it to that API. Google's free allowance is 500,000 characters a month; past it, " +
                "Google charges your account. The phrase you look up is sent to Google, and nothing else. " +
                "The key is stored like the one above.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/**
 * Token for downloading the library from a private GitHub repository. Saved as you type.
 * A fine-grained token limited to that one repository with read-only Contents access is enough.
 */
@Composable
fun GitHubTokenField(ai: AiSettings, onChange: () -> Unit = {}) {
    var token by remember { mutableStateOf(ai.githubToken) }
    var show by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = token,
            onValueChange = { token = it.trim(); ai.githubToken = token; onChange() },
            label = { Text("GitHub token") },
            placeholder = { Hint("github_pat_…") },
            singleLine = true,
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            trailingIcon = { TextButton(onClick = { show = !show }) { Text(if (show) "Hide" else "Show") } },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "Downloads the library while the repository is private, and keeps your bookmarks in bookmarks.json " +
                "in the repository (each change is a commit marked [skip ci]), so a new install gets them back. " +
                "On GitHub: Settings → Developer settings → Fine-grained tokens, limit it to the spanish-reader " +
                "repository with Contents: read and write (read-only is enough for downloads, but bookmarks then " +
                "stay on this device). Stored only on this device and not included in backups.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/**
 * Save the API keys, model and GitHub token to a file on the phone (kept up to date from then on),
 * or restore them from one after a reinstall. Restore also reads the Greek reader's backup file.
 */
@Composable
fun KeysBackupControls(backup: KeysBackup, onRestored: () -> Unit, compact: Boolean = false) {
    val scope = rememberCoroutineScope()
    var backupName by remember { mutableStateOf<String?>(null) }
    var backupStatus by remember { mutableStateOf<Pair<String, Boolean>?>(null) }   // message, is error
    LaunchedEffect(Unit) { backupName = withContext(Dispatchers.IO) { backup.fileName() } }

    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u ->
        if (u == null) return@rememberLauncherForActivityResult
        scope.launch {
            backup.saveTo(u)
                .onSuccess { name -> backupName = name; backupStatus = "Saved to $name. It will be kept up to date." to false }
                .onFailure { backupStatus = (it.message ?: "Couldn't write the file.") to true }
        }
    }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u == null) return@rememberLauncherForActivityResult
        scope.launch {
            backup.restoreFrom(u)
                .onSuccess { msg ->
                    onRestored()
                    backup.updateLater()
                    backupName = withContext(Dispatchers.IO) { backup.fileName() }
                    backupStatus = msg to false
                }
                .onFailure { backupStatus = (it.message ?: "Couldn't read the file.") to true }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!compact) {
            Text(
                "The API keys and GitHub token are erased if the app is uninstalled. Save them to a file on the phone " +
                    "(e.g. Documents) and restore from it after reinstalling. Installing a new APK over the old one " +
                    "keeps them anyway. Restore also reads the Greek reader's backup file.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                backupName?.let { "Kept up to date in: $it" } ?: "No backup file yet.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!compact) {
                MainButton(onClick = { backupStatus = null; saveFile.launch(KeysBackup.SUGGESTED_NAME) }) {
                    Text("Save backup file…")
                }
            }
            OutlinedButton(onClick = { backupStatus = null; openFile.launch(arrayOf("application/json", "text/plain", "*/*")) }) {
                Text(if (compact) "Restore keys from backup file…" else "Restore…")
            }
        }
        if (!compact && backupName != null) {
            TextButton(onClick = {
                backup.forget(); backupName = null
                backupStatus = "The file is kept, but no longer updated." to false
            }) { Text("Stop updating the file") }
        }
        backupStatus?.let { (msg, bad) ->
            Text(msg, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        }
        if (!compact) {
            Text(
                "The file holds the keys and token in plain text: keep it on the phone, not in a shared or synced folder.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
