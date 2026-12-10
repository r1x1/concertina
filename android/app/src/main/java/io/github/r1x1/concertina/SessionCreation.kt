package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable internal fun NewSessionDialog(
    serverLabel: String,
    enabled: Boolean,
    onCreate: (String) -> Boolean,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var rejected by rememberSaveable { mutableStateOf(false) }
    val error = optionalSessionNameError(name)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("New session", style = SettingsType.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("On $serverLabel", style = SettingsType.detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    name,
                    { name = it; rejected = false },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    isError = error != null || rejected,
                    textStyle = SettingsType.row,
                    label = { Text("Name (optional)", style = SettingsType.detail) },
                    supportingText = {
                        Text(
                            error ?: if (rejected) "Couldn’t create the session. Reconnect and try again."
                            else "Leave blank for a name from Rex.",
                            style = SettingsType.detail,
                        )
                    },
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (onCreate(name.trim())) onDismiss() else rejected = true },
                enabled = enabled && error == null,
            ) { Text("Create", style = SettingsType.row) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", style = SettingsType.row) } },
    )
}
