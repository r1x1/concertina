package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal data class TerminalRenameTarget(val window: String,val id: String,val tab: Boolean,val label: String)
/** A change to a tab or pane in a session other than the open one. */
internal data class TerminalEdit(val action: String,val window: String,val id: String,val title: String,val label: String="",
    val destination: String="",val before: String="",val blocks: List<String> = emptyList()) {
    val verb get()=when(action) {"close_tab","close_pane"->"close";"move_tab"->"move";else->"rename"}
}
/** What a tab row can do in another session: where its tabs can go, and how to send a change. */
internal class SessionTabActions(val session: String,val destinations: List<SessionItem>,val tabs: List<PaneCatalogTab>,
    val server: ServerProfile,val edit: (TerminalEdit)->Boolean)
internal fun terminalLabelError(value: String): String? = when {
    value.codePointCount(0,value.length)>128->"Use at most 128 characters"
    value.any {it.isISOControl()}->"Use a single-line name"
    else->null
}
private fun editableTerminalLabel(label: String)=label.takeUnless {
    it.lowercase() in listOf("shell","terminal","window") || Regex("(?i)(?:window|tab|block)[ _:-]+[0-9a-f-]+|Terminal \\d+").matches(it)
}.orEmpty()

@Composable internal fun TerminalRenameDialog(target: TerminalRenameTarget,enabled: Boolean,onSave: (String)->Boolean,onClose: ()->Unit) {
    var label by remember(target) {mutableStateOf(editableTerminalLabel(target.label))}
    var rejected by remember {mutableStateOf(false)}
    val error=terminalLabelError(label)
    AlertDialog(onDismissRequest=onClose,title={Text(if(target.tab) "Rename tab" else "Rename pane")},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(label,{label=it;rejected=false},Modifier.fillMaxWidth(),label={Text("Name")},singleLine=true,isError=error!=null)
            Text(error ?: if(rejected) "This terminal changed. Review it and try again." else "Leave empty to use the automatic title.",style=SettingsType.detail,
                color=if(error!=null || rejected) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    },confirmButton={TextButton(enabled=enabled && error==null,onClick={if(onSave(label.trim())) onClose() else rejected=true}) {Text("Save")}},
        dismissButton={TextButton(onClick=onClose) {Text("Cancel")}})
}

@Composable internal fun DockPaneSheet(window: WindowItem?,programs: Map<String,ProgramIdentity>,titles: Map<String,String>,enabled: Boolean,
    onDock: (String,PaneSplit)->Boolean,onClose: ()->Unit) {
    val anchors=window?.tiledPanes().orEmpty()
    val ids=anchors.map {it.id}
    val placements=window?.layout.orEmpty().filter {!it.floating && it.id in ids}
    val map=window?.takeIf {ids.isNotEmpty() && ids.all {id->placements.any {it.id==id}}}
        ?.copy(blocks=anchors,layout=placements)
    var anchor by remember {mutableStateOf(anchors.firstOrNull()?.id.orEmpty())}
    var picker by remember {mutableStateOf(false)}
    var rejected by remember {mutableStateOf(false)}
    LaunchedEffect(ids) {if(anchor !in ids) anchor=ids.firstOrNull().orEmpty()}
    val selected=anchors.firstOrNull {it.id==anchor}
    fun title(block: BlockItem)=(programs[block.id] ?: ProgramIdentity.Loading).paneTitle(block.label,titles[block.id].orEmpty())
    fun choose(id: String) {anchor=id;picker=false;rejected=false}
    SettingsDrawer("Dock pane","Close dock pane",onClose,surfaceColor=MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.weight(1f,fill=false).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal=16.dp).padding(bottom=12.dp),
            verticalArrangement=Arrangement.spacedBy(6.dp),
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val mapWidth=minOf(maxWidth,176.dp)
                val mapHeight=mapWidth*.75f
                val showPicker=map==null || placements.any {!it.isSelectableInPaneMap(mapWidth,mapHeight)}
                Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,
                    verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    if(map!=null) Box(Modifier.width(mapWidth)) {
                        PaneLayoutMap(map,anchor,programs,titles,enabled,mapHeight,onSelect=::choose)
                    }
                    if(showPicker) Box {
                        OutlinedButton(onClick={picker=true},enabled=enabled && anchors.isNotEmpty()) {
                            Text(selected?.let(::title) ?: "No docked pane in this tab",style=SettingsType.detail,maxLines=1,overflow=TextOverflow.Ellipsis)
                        }
                        RaisedDropdownMenu(picker, { picker = false }) {
                            anchors.forEach {block->DropdownMenuItem(text={Text(title(block),style=SettingsType.detail)},onClick={choose(block.id)})}
                        }
                    } else if(selected!=null) {
                        Text("Dock next to ${title(selected)}",style=SettingsType.detail,maxLines=1,overflow=TextOverflow.Ellipsis,
                            color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(Modifier.align(Alignment.CenterHorizontally).widthIn(max=320.dp).fillMaxWidth(),
                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                PaneSplit.entries.forEach {direction->
                    val right=direction==PaneSplit.RIGHT
                    FilledTonalButton(
                        onClick={if(onDock(anchor,direction)) onClose() else rejected=true},
                        enabled=enabled && selected!=null,modifier=Modifier.weight(1f),
                        contentPadding=PaddingValues(horizontal=8.dp,vertical=8.dp),
                    ) {
                        ChromeSymbol(if(right) ChromeIcon.SPLIT_RIGHT else ChromeIcon.SPLIT_BELOW,
                            Modifier.size(16.dp),LocalContentColor.current)
                        Spacer(Modifier.width(6.dp))
                        Text(if(right) "Dock right" else "Dock below",style=SettingsType.row)
                    }
                }
            }
            if(rejected) Text("The layout changed. Review it and try again.",style=SettingsType.detail,color=MaterialTheme.colorScheme.error)
        }
    }
}

internal fun AppState.tabDestinations(tab: String): List<SessionItem> {
    if (!connected || !supportsTabTransfer || creating || restoringStream ||
        selectedSession.isBlank() || windows.none { it.id == tab }) return emptyList()
    return sessions.filter { it.id.isNotBlank() && it.id != selectedSession }
}

internal fun AppState.canInsertTab(destination: String, before: String?): Boolean =
    before == null || paneCatalog?.tabs.orEmpty().any { it.session == destination && it.id == before }

@Composable internal fun MoveTabDialog(
    title: String,
    destinations: List<SessionItem>,
    active: Boolean,
    enabled: Boolean,
    tabs: List<PaneCatalogTab>,
    onMove: (String, String?) -> Boolean,
    onClose: () -> Unit,
) {
    var choice by remember { mutableStateOf<String?>(null) }
    var rejected by remember { mutableStateOf(false) }
    val destination = destinations.find { it.id == choice }
    val placements = tabs.filter { it.session == choice }
    var before by remember(choice) { mutableStateOf<String?>(null) }
    val valid = before == null || placements.any { it.id == before }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Move to session") },
        text = {
            MoveTabChoices(title, destinations, active, choice, rejected || !valid,
                placements, before, onBefore = { before = it }) {
                choice = it
                rejected = false
            }
        },
        confirmButton = {
            Button(enabled = enabled && valid && destination != null, onClick = {
                if (destination != null && onMove(destination.id, before)) onClose() else rejected = true
            }) { Text("Move") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable internal fun MoveTabChoices(
    title: String,
    destinations: List<SessionItem>,
    active: Boolean,
    choice: String?,
    rejected: Boolean,
    placements: List<PaneCatalogTab> = emptyList(),
    before: String? = null,
    onBefore: (String?) -> Unit = {},
    onSelect: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("“$title”", style = SettingsType.row, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(if (active) "The tab will keep running. You’ll switch to the new session."
            else "The tab will keep running. You’ll stay in this session.",
            style = SettingsType.detail, color = colors.onSurfaceVariant)
        val labels = destinations.groupingBy { it.label }.eachCount()
        Column(Modifier.selectableGroup()) {
            for (session in destinations) {
                val selected = choice == session.id
                Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton,
                    onClick = { onSelect(session.id) }).heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RadioButton(selected, onClick = null)
                    Column(Modifier.weight(1f)) {
                        Text(session.label.ifBlank { "Session" }, style = SettingsType.row,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (session.label.isBlank() || labels.getValue(session.label) > 1) {
                            Text(session.id, style = SettingsType.detail, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (placements.isNotEmpty() || before != null) {
            var expanded by remember(choice) { mutableStateOf(false) }
            fun position(tab: PaneCatalogTab?) = if (tab == null) "At the end" else {
                val number = placements.indexOf(tab) + 1
                "Before $number · ${tab.label.ifBlank { "Tab" }}"
            }
            Box {
                OutlinedButton(onClick = { expanded = true }) {
                    Text(position(placements.find { it.id == before }), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                    for (tab in listOf(null) + placements) {
                        DropdownMenuItem(text = { Text(position(tab), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            onClick = { expanded = false; onBefore(tab?.id) })
                    }
                }
            }
        }
        if (destinations.isEmpty() || rejected) {
            Text("The workspace changed. Review the tab and try again.",
                style = SettingsType.detail, color = colors.error)
        }
    }
}
