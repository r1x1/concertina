package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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

@Composable internal fun EmptySessionContent(
    serverLabel: String,
    enabled: Boolean,
    onNew: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(colors.surfaceContainer)
            .border(1.dp, colors.outline.copy(alpha = 0.45f), shape)
            .padding(horizontal = 24.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(colors.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            ChromeSymbol(ChromeIcon.TAB, Modifier.size(20.dp), colors.onSurfaceVariant)
        }
        Spacer(Modifier.height(2.dp))
        Text("No sessions yet", style = SettingsType.paneTitle.copy(fontSize = 17.sp, lineHeight = 22.sp))
        Text(
            "Start a session on $serverLabel.",
            style = SettingsType.detail,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        FilledTonalButton(
            onClick = onNew,
            enabled = enabled,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
            modifier = Modifier.semantics { contentDescription = "New session on $serverLabel" },
        ) {
            ChromeSymbol(ChromeIcon.ADD, Modifier.size(17.dp), LocalContentColor.current)
            Spacer(Modifier.width(8.dp))
            Text("New session", style = SettingsType.paneTitle.copy(fontSize = 15.sp, lineHeight = 20.sp))
        }
    }
}
