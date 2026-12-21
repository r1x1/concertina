package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal enum class CreationKind(val title: String) { SESSION("New session"), TAB("New tab"), SPLIT("New pane") }

internal data class CreationTarget(
    val kind: CreationKind,
    val server: ServerProfile,
    val connection: Long,
    val session: String = "",
    val anchor: String = "",
    val host: String = "",
    val afterTab: String? = null,
)

internal fun CreationTarget.valid(state: AppState) = state.connected && !state.creating &&
    !state.restoringStream && connection == state.connectionEpoch &&
    (kind == CreationKind.SESSION || session == state.selectedSession && state.windows.let { windows ->
        (afterTab == null || windows.any { it.id == afterTab }) &&
            (kind != CreationKind.SPLIT || windows.any { w -> w.blocks.any { it.id == anchor } })
    })

@Composable internal fun BlockLaunchDialog(
    target: CreationTarget,
    state: AppState,
    onLaunch: (String, BlockLaunch) -> Boolean,
    onClose: () -> Unit,
) {
    val catalog = state.catalog
    var name by remember(target) { mutableStateOf("") }
    var host by remember(target) { mutableStateOf(target.host) }
    var selected by remember(target) { mutableStateOf(ShellFlavor) }
    var values by remember(target, selected, host) { mutableStateOf(emptyMap<String, String>()) }
    var rejected by remember(target) { mutableStateOf(false) }
    val flavor = catalog.choices.find { it.id == selected }
    val options = remember(flavor, values) { runCatching { flavor?.options(values) }.getOrNull() }
    val valid = target.valid(state)
    val hostExists = host.isEmpty() || catalog.hosts.any { it.id == host }
    val nameError = optionalSessionNameError(name)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(target.kind.title, style = SettingsType.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (target.kind == CreationKind.SESSION) {
                    OutlinedTextField(name, { name = it; rejected = false }, Modifier.fillMaxWidth(),
                        label = { Text("Name (optional)") }, singleLine = true, isError = nameError != null)
                }
                if (!state.serverInfo.paneHostsKnown && target.kind!=CreationKind.SESSION) {
                    Text("Rex can’t identify the current pane’s host. This pane starts on the session server without inheriting a directory.",
                        style = SettingsType.detail)
                }
                BlockLaunchFields(catalog, target.server.label, host, selected, values,
                    onHost = { host = it; rejected = false },
                    onFlavor = { selected = it; rejected = false },
                    onOption = { key, value -> values = values + (key to value); rejected = false })
                val problem = when {
                    !valid || rejected -> "The workspace changed. Reopen this dialog to try again."
                    !hostExists -> "This host is no longer available. Choose another host."
                    flavor == null -> "This pane type is no longer installed."
                    flavor.unavailable.isNotEmpty() -> flavor.unavailable
                    else -> nameError
                }
                if (problem != null) Text(problem, style = SettingsType.detail, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            Button(enabled = valid && nameError == null && options != null && hostExists,
                onClick = {
                    val launch = BlockLaunch(target.connection, host, selected, options ?: return@Button)
                    if (onLaunch(name.trim(), launch)) onClose() else rejected = true
                }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable internal fun BlockLaunchFields(
    catalog: RexCatalog,
    server: String,
    host: String,
    selected: String,
    values: Map<String, String>,
    onHost: (String) -> Unit,
    onFlavor: (String) -> Unit,
    onOption: (String, String) -> Unit,
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    if (catalog.hosts.isNotEmpty() || host.isNotBlank()) {
        LaunchSelector("Run on", host, listOf("" to "$server · session server") +
            catalog.hosts.map { it.id to it.label }, onHost)
    } else {
        Text("On $server", style = SettingsType.detail, color = quiet)
    }
    val choices = catalog.choices
    val flavor = choices.find { it.id == selected }
    if (choices.size > 1) LaunchSelector("Pane type", selected, choices.map { entry ->
        val title = if (choices.count { it.title == entry.title } > 1) "${entry.title} · ${entry.id}" else entry.title
        entry.id to if (entry.unavailable.isBlank()) title else "$title · Unavailable"
    }, onFlavor)
    if (catalog.loadError) Text("Some pane types or hosts couldn’t be loaded. Refresh Workspace to try again.",
        style = SettingsType.detail, color = quiet)
    if (flavor == null || flavor.unavailable.isNotBlank()) return
    if (selected == FileBrowserFlavor) {
        Text("Browse with the arrow keys and Enter. Press y to copy a path or r to rename.",
            style = SettingsType.detail, color = quiet)
    } else if (selected != ShellFlavor && flavor.description.isNotBlank()) {
        Text(flavor.description, style = SettingsType.detail, color = quiet)
    }
    for (field in flavor.fields) key(field.name) {
        val value = values[field.name].orEmpty()
        val directory = field.name == "cwd" || field.name == "working_dir"
        val title = if (directory) "Working directory" else field.name.replace('_', ' ').replaceFirstChar { it.titlecase() }
        val label = if (field.required) title else "$title (optional)"
        if (field.choices.isNotEmpty()) {
            val choices = if (field.required) emptyList() else listOf("" to "Default")
            LaunchSelector(label, value, choices + field.choices.map { it to it }) { onOption(field.name, it) }
        } else {
            val invalid = value.isNotEmpty() && runCatching { field.parse(value) }.isFailure
            val hint = when {
                invalid -> "Enter a valid ${field.type}."
                directory && selected == FileBrowserFlavor -> "Leave blank for the home directory."
                directory -> "Leave blank to inherit a folder on the same host."
                field.type in listOf("array", "object") -> "Enter a JSON ${field.type}."
                else -> field.description
            }
            OutlinedTextField(value, { onOption(field.name, it) }, Modifier.fillMaxWidth(),
                singleLine = field.type !in listOf("object", "array"), maxLines = 4,
                label = { Text(label) }, textStyle = SettingsType.row, isError = invalid,
                supportingText = hint.takeIf(String::isNotBlank)?.let { { Text(it, style = SettingsType.detail) } })
        }
    }
}

@Composable internal fun LaunchSelector(
    label: String, selected: String, choices: List<Pair<String,String>>, onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = SettingsType.detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            OutlinedButton({ open = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(choices.find { it.first == selected }?.second ?: "Choose…", Modifier.weight(1f),
                    maxLines = 2, overflow = TextOverflow.Ellipsis, style = SettingsType.row)
                ChromeSymbol(ChromeIcon.CHEVRON, Modifier.size(18.dp))
            }
            DropdownMenu(open, onDismissRequest = { open = false }) {
                for ((id, title) in choices) DropdownMenuItem(text = { Text(title, style = SettingsType.row) },
                    onClick = { open = false; onSelect(id) })
            }
        }
    }
}

@Composable internal fun PaneActionDialog(
    target: AppState,
    onRun: (RexPaneAction) -> Boolean,
    onClose: () -> Unit,
) {
    val block = target.activeBlock ?: return
    var selected by remember(target) { mutableStateOf<RexPaneAction?>(null) }
    var rejected by remember(target) { mutableStateOf(false) }
    val action = selected
    AlertDialog(onDismissRequest = onClose,
        title = { Text(action?.title ?: "Pane actions", style = SettingsType.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(block.label, style = SettingsType.row)
                if (action == null) {
                    for (choice in target.catalog.forBlock(block.details)) {
                        OutlinedButton(onClick = { selected = choice }, enabled = target.controlled || choice.restart.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth()) { Text(choice.title) }
                    }
                    if (!target.controlled && block.details.renderable)
                        Text("Take control to use pane actions.", style = SettingsType.detail)
                } else {
                    if (action.description.isNotBlank()) Text(action.description)
                    Text(if (action.restart.isBlank()) "${action.creator}.${action.method}" else action.restart,
                        style = SettingsType.detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (rejected) Text("The pane changed. Open its actions again.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            if (action != null) Button({ if (onRun(action)) onClose() else rejected = true }) {
                Text(if (action.restart.isBlank()) "Run" else "Restart")
            }
        },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
    )
}
