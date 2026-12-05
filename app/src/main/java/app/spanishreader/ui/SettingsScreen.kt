package app.spanishreader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.spanishreader.data.AiClient
import app.spanishreader.data.AiSettings
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    ai: AiSettings,
    correctionCount: Int,
    onCorrections: () -> Unit,
    onBack: () -> Unit,
) {
    var key by remember { mutableStateOf(ai.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(ai.model) }
    var status by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun save() {
        ai.apiKey = key
        ai.model = model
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
            Text("AI help (Translate, Parse, Define)", style = MaterialTheme.typography.titleMedium)
            Text(
                "Select text in the reader to translate, parse or define it with Claude. " +
                    "This uses your own Anthropic API key and is billed to your account. " +
                    "Create a key in the Claude Console at platform.claude.com.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                value = key,
                onValueChange = { key = it.trim(); status = null },
                label = { Text("Anthropic API key") },
                placeholder = { Text("sk-ant-…") },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                trailingIcon = {
                    TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Hide" else "Show") }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "The key is stored only on this device, in the app's private storage, and is not included in backups.",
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
                Button(onClick = { save(); status = "Saved." }) { Text("Save") }
                OutlinedButton(
                    enabled = key.isNotBlank(),
                    onClick = {
                        save()
                        status = "Testing…"
                        scope.launch {
                            status = try {
                                AiClient(key, model).test()
                                "Key works with $model."
                            } catch (e: Exception) {
                                e.message ?: e.toString()
                            }
                        }
                    },
                ) { Text("Test key") }
                if (key.isNotBlank()) {
                    TextButton(onClick = { key = ""; ai.apiKey = ""; status = "Key removed." }) { Text("Remove") }
                }
            }
            status?.let { Text(it) }

            HorizontalDivider()
            Text(
                "When you use these actions, the selected text, the paragraph around it and the work's title are " +
                    "sent to Anthropic. Nothing else from the app is sent.",
                style = MaterialTheme.typography.bodySmall,
            )

            HorizontalDivider()
            Text("Library downloads", style = MaterialTheme.typography.titleMedium)
            GitHubTokenField(ai)

            HorizontalDivider()
            Text("Text corrections", style = MaterialTheme.typography.titleMedium)
            Text(
                "Select wrong text in the reader and choose Fix. Your fixes show on top of the library text. " +
                    "Export them to add to the project's corrections file.",
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedButton(onClick = onCorrections) {
                Text(if (correctionCount == 0) "View corrections" else "View corrections ($correctionCount)")
            }
        }
    }
}

/**
 * Token for downloading the library from a private GitHub repository. Saved as you type.
 * A fine-grained token limited to that one repository with read-only Contents access is enough.
 */
@Composable
fun GitHubTokenField(ai: AiSettings) {
    var token by remember { mutableStateOf(ai.githubToken) }
    var show by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = token,
            onValueChange = { token = it.trim(); ai.githubToken = token },
            label = { Text("GitHub token (private repository)") },
            placeholder = { Text("github_pat_…") },
            singleLine = true,
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            trailingIcon = { TextButton(onClick = { show = !show }) { Text(if (show) "Hide" else "Show") } },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "Needed only while the repository is private. On GitHub: Settings → Developer settings → " +
                "Fine-grained tokens, limit it to the spanish-reader repository with read-only Contents access. " +
                "Stored only on this device and not included in backups.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
