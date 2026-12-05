package app.spanishreader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.spanishreader.data.Correction
import app.spanishreader.data.CorrectionKind
import app.spanishreader.data.Paragraph

/** What the reader picked to fix: a selection inside one paragraph of the library text. */
data class FixTarget(
    val paragraph: Paragraph,       // unpatched, as stored in spanish.db
    val selection: String,
    val offsets: List<Int>,     // every place the selection occurs in the paragraph
    val citation: String,       // e.g. "12 ¶5"
)

/** New fix for a selection. Asks which occurrence when the selection appears more than once in the paragraph. */
@Composable
fun FixTextDialog(
    target: FixTarget,
    onDismiss: () -> Unit,
    onSave: (corrected: String, occurrence: Int, kind: CorrectionKind, note: String) -> Unit,
) = FixForm(
    title = "Fix text · ${target.citation}",
    original = target.selection,
    paragraphText = target.paragraph.text,
    offsets = target.offsets,
    initialCorrected = target.selection,
    initialKind = CorrectionKind.TYPO,
    initialNote = "",
    onDismiss = onDismiss,
    onSave = onSave,
    onDelete = null,
)

/** Edit or delete a saved correction. The anchor (original text and which occurrence) stays as it was. */
@Composable
fun EditFixDialog(
    correction: Correction,
    onDismiss: () -> Unit,
    onSave: (corrected: String, kind: CorrectionKind, note: String) -> Unit,
    onDelete: () -> Unit,
) {
    val c = correction
    FixForm(
        title = "Edit fix · ${c.citation}",
        original = c.original,
        paragraphText = null,
        offsets = emptyList(),
        initialCorrected = c.corrected,
        initialKind = c.kind,
        initialNote = c.note.orEmpty(),
        onDismiss = onDismiss,
        onSave = { corrected, _, kind, note -> onSave(corrected, kind, note) },
        onDelete = onDelete,
    )
}

@Composable
private fun FixForm(
    title: String,
    original: String,
    paragraphText: String?,
    offsets: List<Int>,
    initialCorrected: String,
    initialKind: CorrectionKind,
    initialNote: String,
    onDismiss: () -> Unit,
    onSave: (corrected: String, occurrence: Int, kind: CorrectionKind, note: String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var corrected by remember { mutableStateOf(initialCorrected) }
    var occurrence by remember { mutableIntStateOf(0) }
    var kind by remember { mutableStateOf(initialKind) }
    var note by remember { mutableStateOf(initialNote) }
    var confirmDelete by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Library text", style = MaterialTheme.typography.labelMedium)
                Text(original, fontFamily = ReaderFont, fontSize = 20.sp)

                if (paragraphText != null && offsets.size > 1) {
                    Text(
                        "This appears ${offsets.size} times in the paragraph. Which one?",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    offsets.forEachIndexed { i, at ->
                        Choice(selected = occurrence == i, onClick = { occurrence = i }) {
                            Text(snippet(paragraphText, at, original.length), fontFamily = ReaderFont)
                        }
                    }
                }

                OutlinedTextField(
                    value = corrected,
                    onValueChange = { corrected = it },
                    label = { Text("Corrected") },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = ReaderFont, fontSize = 20.sp),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("Kind", style = MaterialTheme.typography.labelMedium)
                CorrectionKind.entries.forEach { k ->
                    Choice(selected = kind == k, onClick = { kind = k }) {
                        Column {
                            Text(k.label)
                            Text(k.hint, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Note (optional)") },
                    placeholder = { Text("e.g. checked against the 1605 edition") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = corrected.trim() != original,
                onClick = { onSave(corrected.trim(), occurrence, kind, note) },
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (onDelete != null) {
                    TextButton(
                        onClick = { confirmDelete = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Delete") }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )

    if (confirmDelete && onDelete != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text("Delete this fix? The paragraph goes back to the library text.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; onDelete() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Keep") } },
        )
    }
}

@Composable
private fun Choice(selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 8.dp)) { content() }
    }
}

/** "…words before [selection] words after…" with the selection in bold. */
private fun snippet(text: String, at: Int, len: Int) = buildAnnotatedString {
    val from = (at - 20).coerceAtLeast(0)
    val to = (at + len + 20).coerceAtMost(text.length)
    if (from > 0) append("…")
    append(text.substring(from, at))
    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text.substring(at, at + len)) }
    append(text.substring(at + len, to))
    if (to < text.length) append("…")
}
