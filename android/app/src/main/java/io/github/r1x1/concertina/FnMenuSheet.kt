package io.github.r1x1.concertina

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.UUID

@Composable internal fun FnMenuSheet(
    sections: List<FnMenuSection>,
    buttons: Map<String, ToolbarButton>,
    onSave: (List<FnMenuSection>) -> Unit,
    onClose: () -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val section = sections.firstOrNull { it.id == editing }
    val overview = rememberLazyListState()
    val detail = key(editing) { rememberLazyListState() }
    fun replace(updated: FnMenuSection) = onSave(sections.map { if (it.id == updated.id) updated else it })

    if (section != null && picking) {
        FnButtonPicker(sections, section, buttons, onSave) { picking = false }
        return
    }

    val ids = section?.buttons ?: sections.map { it.id }
    val list = if (section == null) overview else detail
    val byId = sections.associateBy { it.id }
    val order = rememberInlineReorder(list, ids) { id, before ->
        val moved = moveTabBefore(ids, id, before) ?: return@rememberInlineReorder false
        if (section == null) onSave(moved.map(byId::getValue)) else replace(section.copy(buttons = moved))
        true
    }
    SettingsDrawer(
        section?.title ?: "Fn menu",
        if (section == null) "Close Fn menu" else "Back to Fn menu",
        onClose = { if (section == null) onClose() else editing = null },
        depth = if (section == null) 0 else 1,
        headerActions = {
            if (section == null) {
                TextButton(onClick = { naming = true }) { Text("Add section") }
                ChromeButton(ChromeIcon.REFRESH, "Reset Fn menu", enabled = sections != FnMenuLayout.defaults) {
                    confirming = true
                }
            } else {
                ChromeButton(ChromeIcon.EDIT, "Rename section") { naming = true }
                ChromeButton(ChromeIcon.DELETE, "Delete section") { confirming = true }
            }
        },
    ) {
        if (section != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(buttonCount(ids.size), Modifier.weight(1f), style = SettingsType.detail,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilledTonalButton(onClick = { picking = true }) { Text("Choose buttons") }
            }
        }
        LazyColumn(Modifier.fillMaxSize().inlineReorderGestures(order), state = list) {
            if (section == null || ids.isEmpty()) item {
                val hint = when {
                    section != null -> "Choose buttons to show this section in the Fn menu."
                    ids.isEmpty() -> "Add a section to start your Fn menu."
                    else -> "Tap a section to edit its buttons. Drag the handles to change the order."
                }
                Text(hint, Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                    style = SettingsType.detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(order?.drag?.displayOrder(ids) ?: ids, key = { it }) { id ->
                if (section == null) {
                    val group = byId.getValue(id)
                    InlineReorderRow(order, id, group.title) {
                        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { editing = id }
                            .padding(start = 24.dp, end = 8.dp, top = 14.dp, bottom = 14.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(group.title, style = SettingsType.paneTitle, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                val preview = group.buttons.joinToString(" · ", limit = 6, truncated = "…") { buttons.getValue(it).label }
                                Text(preview.ifEmpty { "Empty · hidden from menu" }, style = SettingsType.detail,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(group.buttons.size.toString(), style = SettingsType.section, color = MaterialTheme.colorScheme.primary)
                            ChromeSymbol(ChromeIcon.RIGHT, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                } else {
                    val button = buttons.getValue(id)
                    InlineReorderRow(order, id, button.label) {
                        Row(Modifier.fillMaxWidth().padding(start = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                            FnButtonLabel(button, Modifier.weight(1f))
                            ChromeButton(ChromeIcon.CLOSE, "Remove ${button.label}") {
                                replace(section.copy(buttons = section.buttons - id))
                            }
                        }
                    }
                }
                SettingsDivider(indented = false)
            }
        }
    }
    if (naming) {
        var name by rememberSaveable { mutableStateOf(section?.title.orEmpty()) }
        val duplicate = sections.any { it.id != editing && it.title.equals(name.trim(), ignoreCase = true) }
        val valid = name.isNotBlank() && !duplicate
        fun saveName() {
            if (!valid) return
            naming = false
            if (section != null) replace(section.copy(title = name.trim()))
            else {
                val created = FnMenuSection(UUID.randomUUID().toString(), name.trim())
                onSave(sections + created)
                overview.requestScrollToItem(sections.size + 1)
                editing = created.id
                picking = true
            }
        }
        AlertDialog(onDismissRequest = { naming = false },
            title = { Text(if (section == null) "New section" else "Rename section") },
            text = {
                OutlinedTextField(name, { name = it }, label = { Text("Section name") }, singleLine = true,
                    isError = duplicate, supportingText = { if (duplicate) Text("Name already in use") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { saveName() }))
            },
            confirmButton = { TextButton(enabled = valid, onClick = ::saveName) { Text(if (section == null) "Create" else "Save") } },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } })
    }
    if (confirming) {
        AlertDialog(onDismissRequest = { confirming = false },
            title = { Text(if (section == null) "Reset Fn menu?" else "Delete section?") },
            text = {
                Text(if (section == null) "Replace all sections with Navigation and Function keys?"
                    else "Remove “${section.title}” and its buttons from the Fn menu? Your macros and shortcuts will be kept.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onSave(if (section == null) FnMenuLayout.defaults else sections - section)
                    editing = null
                }) { Text(if (section == null) "Reset" else "Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } })
    }
}

private fun buttonCount(size: Int) = if (size == 1) "1 button" else "$size buttons"

@Composable private fun FnButtonLabel(button: ToolbarButton, modifier: Modifier, detail: String? = null) {
    Row(modifier.heightIn(min = 56.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        val icon = when (button) {
            is ToolbarButton.Macro -> ChromeIcon.PLAY
            is ToolbarButton.Shortcut -> ChromeIcon.CONTROL
            is ToolbarKey -> button.icon ?: ChromeIcon.KEYBOARD
        }
        ChromeSymbol(icon, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        Column {
            Text(button.label, style = SettingsType.row, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = SettingsType.detail, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable private fun FnButtonPicker(
    sections: List<FnMenuSection>,
    section: FnMenuSection,
    buttons: Map<String, ToolbarButton>,
    onSave: (List<FnMenuSection>) -> Unit,
    onBack: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val owners = remember(sections) {
        buildMap { sections.forEach { group -> group.buttons.forEach { put(it, group) } } }
    }
    val groups = remember(buttons, query) {
        val term = query.trim()
        ToolbarPalette.entries.associateWith { palette ->
            buttons.values.filter { palette.includes(it) && (it.label.contains(term, true) ||
                it.keyCap.contains(term, true) || palette.label.contains(term, true)) }
        }.filterValues { it.isNotEmpty() }
    }
    SettingsDrawer("Choose buttons", "Back to section", onBack, depth = 2,
        subtitle = "${section.title} · ${buttonCount(section.buttons.size)}",
        headerActions = { TextButton(onClick = onBack) { Text("Done") } }) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            singleLine = true, placeholder = { Text("Search buttons") },
            leadingIcon = { ChromeSymbol(ChromeIcon.SEARCH) },
            trailingIcon = { if (query.isNotEmpty()) ChromeButton(ChromeIcon.CLOSE, "Clear search") { query = "" } })
        val list = rememberLazyListState()
        LaunchedEffect(query) { list.scrollToItem(0) }
        LazyColumn(Modifier.fillMaxSize(), state = list) {
            if (groups.isEmpty()) item { Text("No matching buttons", Modifier.padding(24.dp), style = SettingsType.body) }
            groups.forEach { (palette, choices) ->
                item {
                    Text(palette.label, Modifier.padding(start = 24.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
                        style = SettingsType.section, color = MaterialTheme.colorScheme.primary)
                }
                items(choices, key = { it.id }) { button ->
                    val owner = owners[button.id]
                    val checked = owner?.id == section.id
                    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) { add ->
                        onSave(FnMenuLayout.place(sections, button.id, if (add) section.id else null))
                    }.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                        FnButtonLabel(button, Modifier.weight(1f),
                            if (owner != null && !checked) "Move from ${owner.title}" else null)
                        Checkbox(checked, onCheckedChange = null)
                    }
                }
            }
        }
    }
}
