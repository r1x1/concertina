package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import java.util.UUID

@Composable internal fun FnMacrosSheet(macros: List<FnMacro>, onSave: (List<FnMacro>) -> Unit, onClose: () -> Unit) {
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val id = editingId
    if (id == null) {
        SettingsDrawer("Fn macros", "Back to keyboard", onClose, headerActions = {
            TextButton(onClick = { editingId = UUID.randomUUID().toString() }) { Text("Add macro") }
        }) {
            LazyColumn(Modifier.fillMaxSize()) {
                if (macros.isEmpty()) item {
                    Text("Add a macro to send text and keys from the Fn menu.",
                        Modifier.padding(24.dp), style = SettingsType.body)
                }
                items(macros, key = FnMacro::id) { macro ->
                    SettingsNavigationRow(macro.label, if (macro.enabled) "Enabled" else "Disabled") {
                        editingId = macro.id
                    }
                    SettingsDivider(indented = false)
                }
            }
        }
    } else {
        val existing = macros.firstOrNull { it.id == id }
        key(id) {
            FnMacroEditor(
                macro = existing ?: FnMacro(id, "", ""),
                onBack = { editingId = null },
                onSave = { updated ->
                    onSave(if (existing == null) macros + updated else macros.map { if (it.id == id) updated else it })
                    editingId = null
                },
                onDelete = if (existing == null) null else ({
                    onSave(macros.filterNot { it.id == id })
                    editingId = null
                }),
            )
        }
    }
}

@Composable private fun FnMacroEditor(
    macro: FnMacro,
    onBack: () -> Unit,
    onSave: (FnMacro) -> Unit,
    onDelete: (() -> Unit)?,
) {
    var label by rememberSaveable { mutableStateOf(macro.label) }
    var sequence by rememberSaveable { mutableStateOf(macro.sequence) }
    var enabled by rememberSaveable { mutableStateOf(macro.enabled) }
    val validSequence = remember(sequence) { FnMacroConfig.terminalInput(sequence) != null }
    val sequenceError = sequence.isNotEmpty() && !validSequence

    SettingsDrawer(if (onDelete == null) "Add macro" else "Edit macro", "Back to Fn macros", onBack,
        depth = 1, headerActions = {
            TextButton(
                enabled = FnMacroConfig.validLabel(label) && validSequence,
                onClick = { onSave(macro.copy(label = label.trim(), sequence = sequence, enabled = enabled)) },
            ) { Text("Save") }
        }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(label, { label = it }, Modifier.fillMaxWidth(), label = { Text("Name") },
                    singleLine = true, textStyle = SettingsType.body, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next))
                OutlinedTextField(
                    sequence, { sequence = it }, Modifier.fillMaxWidth(), label = { Text("Sequence") },
                    minLines = 2, maxLines = 5, textStyle = SettingsType.body.copy(fontFamily = MonoUi),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    isError = sequenceError, supportingText = {
                        Text(if (sequenceError) "Use <Enter> for line breaks and <Tab> for tabs."
                            else "Use <Enter>, <Tab>, <Esc>, or <F1> for keys. Type <<Enter> for literal <Enter>.",
                            style = SettingsType.detail)
                    },
                )
            }
            SettingsDivider(indented = false)
            SettingsToggleRow("Show in Fn menu", checked = enabled, onChange = { enabled = it })
            if (onDelete != null) {
                SettingsDivider(indented = false)
                TextButton(onClick = onDelete, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text("Delete macro", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
