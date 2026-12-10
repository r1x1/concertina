package io.github.r1x1.concertina

import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay

private data class NeovimEditorRow(val id: String,val node: NeovimEditNode,val child: Int?=null) {
    val shortcut get()=node.shortcuts.getOrNull(child ?: 0)
    val group get()=child==null && node.group!=null
}

@Composable internal fun NeovimShortcutsSheet(items: List<NeovimShortcut>,onSave: (String)->String?,onClose: ()->Unit,
    enabled: Boolean=true,onEnabled: (Boolean)->Unit={},layout: NeovimShortcutLayout=NeovimShortcutLayout.GRID,onLayout: (NeovimShortcutLayout)->Unit={},
    effect: NeovimShortcutEffect=NeovimShortcutEffect.EXPAND,onEffect: (NeovimShortcutEffect)->Unit={},
    hapticsEnabled: Boolean=true,onHaptics: (Boolean)->Unit={}) {
    var document by rememberSaveable {mutableStateOf(NeovimShortcutEditor.encode(NeovimShortcutEditor.fromItems(items)))}
    val nodes=NeovimShortcutEditor.decode(document)
    val latestNodes by rememberUpdatedState(nodes)
    var ungroupedExpanded by rememberSaveable {mutableStateOf(true)}
    var draggingGroups by remember {mutableStateOf(false)}
    var groupId by rememberSaveable {mutableStateOf<String?>(null)}
    var editing by rememberSaveable {mutableStateOf(false)}
    var sourceId by rememberSaveable {mutableStateOf<String?>(null)}
    var sourceChild by rememberSaveable {mutableStateOf<Int?>(null)}
    var options by rememberSaveable {mutableStateOf(false)}
    var groupDialog by remember {mutableStateOf(false)}
    var renameId by remember {mutableStateOf<String?>(null)}
    var error by remember {mutableStateOf<String?>(null)}
    val list=rememberLazyListState()
    val drag=remember {TabDrag()}
    LaunchedEffect(groupId) {list.scrollToItem(0);drag.cancel()}
    val current=nodes.firstOrNull {it.id==groupId}
    fun update(next: List<NeovimEditNode>) {document=NeovimShortcutEditor.encode(next);error=null}
    fun save() {
        error=runCatching {
            NeovimShortcutEditor.validate(nodes,populated=true)
            onSave(NeovimShortcuts.editorText(NeovimShortcutEditor.flatten(nodes)))
        }.fold(onSuccess={it},onFailure={it.message})
        if(error==null) onClose()
    }
    if(editing) {
        val original=nodes.firstOrNull {it.id==sourceId}?.let {node->node.shortcuts.getOrNull(sourceChild ?: 0)?.copy(group=node.group.orEmpty())}
        key(sourceId,sourceChild) {NeovimShortcutForm(original,current?.group.orEmpty(),nodes.mapNotNull {it.group},
            depth=if(current==null) 1 else 2,onCancel={editing=false},onDone={item->
            runCatching {NeovimShortcutEditor.upsert(nodes,sourceId,sourceChild,item)}.fold(onSuccess={update(it);editing=false;null},onFailure={it.message})
        })}
        return
    }
    if(options) {
        SettingsDrawer("Neovim menu","Close Neovim menu settings",{options=false},
            backDescription="Back to Neovim shortcuts",depth=1) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                NeovimMenuOptions(layout,onLayout,effect,onEffect,hapticsEnabled,onHaptics)
            }
        }
        return
    }
    val rootRows=nodes.map {NeovimEditorRow(it.id,it)}
    val rows=if(current!=null) current.shortcuts.mapIndexed {index,item->NeovimEditorRow("child:${item.label}",current,index)}
        else (if(ungroupedExpanded) rootRows.filterNot {it.group} else emptyList())+rootRows.filter {it.group}
    val latestRows by rememberUpdatedState(rows)
    val slop=LocalViewConfiguration.current.touchSlop
    val reordered=if(drag.id!=null) drag.order.mapNotNull {id->rows.firstOrNull {it.id==id}}.iterator() else null
    val display=if(reordered!=null) rows.map {if(current!=null || it.group==draggingGroups) reordered.next() else it} else rows
    LaunchedEffect(drag.id,drag.pointer) {
        if(drag.id!=null) while(true) {
            val amount=when {drag.pointer<list.layoutInfo.viewportStartOffset+40->-12f;drag.pointer>list.layoutInfo.viewportEndOffset-40->12f;else->0f}
            if(amount==0f || list.scrollBy(amount)==0f) break
            drag.cross(amount,list);delay(16)
        }
    }
    SettingsDrawer(current?.group ?: "Neovim shortcuts","Close Neovim shortcuts",onClose,
        onBack=if(current!=null) ({groupId=null}) else null,backDescription="Back to Neovim shortcuts",
        depth=if(current==null) 0 else 1,
        headerActions={if(current==null) Switch(enabled,onCheckedChange=onEnabled,
            modifier=Modifier.semantics {contentDescription="Enable Neovim shortcuts"})}) {
        Column(Modifier.fillMaxSize()) {
            if(current==null) {
                SettingsNavigationRow("Menu appearance",if(layout==NeovimShortcutLayout.CIRCULAR) "Circular · ${effect.label}" else "Grid") {options=true}
                HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("Hold and drag within a section",Modifier.weight(1f),style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                if(current==null) TextButton(onClick={renameId=null;groupDialog=true}) {Text("Add group",style=SettingsType.detail)}
                TextButton(onClick={sourceId=null;sourceChild=null;editing=true}) {ChromeSymbol(ChromeIcon.ADD,Modifier.size(15.dp),MaterialTheme.colorScheme.primary);Spacer(Modifier.width(4.dp));Text("Add shortcut",style=SettingsType.detail)}
            }
            LazyColumn(state=list,modifier=Modifier.fillMaxWidth().weight(1f)
                .semantics {contentDescription="Neovim shortcut list"}.pointerInput(groupId) {
                    detectTabDrag(start={position->
                        val touched=list.layoutInfo.visibleItemsInfo.firstOrNull {position.y>=it.offset && position.y<it.offset+it.size}
                        val row=latestRows.firstOrNull {it.id==touched?.key}
                        if(row==null) false else {
                            draggingGroups=row.group
                            drag.start(latestRows.filter {groupId!=null || it.group==draggingGroups}.map {it.id},list,position.y)
                        }
                    },move={drag.move(it.y,slop,list)},end={
                        if(drag.changed()) {
                            val ordered=drag.order.mapNotNull {id->latestRows.firstOrNull {it.id==id}}
                            if(groupId==null) update(NeovimShortcutEditor.reorderSection(latestNodes,draggingGroups,ordered.map {it.node.id}))
                            else update(latestNodes.map {node->if(node.id==groupId) node.copy(shortcuts=ordered.mapNotNull {it.shortcut}) else node})
                        }
                        drag.cancel()
                    },cancel=drag::cancel)
                }) {
                if(current==null) item(key="ungrouped-heading") {
                    Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clip(RoundedCornerShape(8.dp))
                        .clickable(role=Role.Button) {ungroupedExpanded=!ungroupedExpanded}
                        .semantics {contentDescription="Ungrouped shortcuts";stateDescription=if(ungroupedExpanded) "Expanded" else "Collapsed"}
                        .padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically) {
                        Text("Ungrouped · ${nodes.count {it.group==null}}",Modifier.weight(1f),style=SettingsType.section,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        ChromeSymbol(ChromeIcon.CHEVRON,Modifier.size(16.dp).graphicsLayer {rotationZ=if(ungroupedExpanded) 180f else 0f},MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if(ungroupedExpanded && nodes.none {it.group==null}) Text("Shortcuts here appear directly on the menu.",Modifier.padding(start=4.dp,bottom=8.dp),style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if(rows.isEmpty() && current!=null) item {Text("Add a shortcut to this group.",Modifier.padding(12.dp),style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)}
                display.forEach {row->
                    if(current==null && row.group && row.id==display.firstOrNull {it.group}?.id) item(key="groups-heading") {
                        Text("GROUPS",Modifier.padding(start=24.dp,top=18.dp,bottom=8.dp),style=SettingsType.section,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    item(key=row.id) {
                    val title=if(row.group) row.node.group.orEmpty() else row.shortcut!!.label
                    Row(Modifier.fillMaxWidth().then(if (drag.id == row.id) Modifier else Modifier.animateItem(fadeInSpec = null, placementSpec = tween(FeedbackMillis), fadeOutSpec = null)).graphicsLayer {translationY=drag.translation(row.id,list)}.zIndex(if(drag.id==row.id) 1f else 0f)
                        .clickable {if(row.group) groupId=row.node.id else {sourceId=row.node.id;sourceChild=row.child;editing=true}}
                        .semantics {contentDescription=if(row.group) "Open Neovim group $title" else "Edit Neovim shortcut $title"}
                        .padding(start=24.dp,top=12.dp,bottom=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        ChromeSymbol(ChromeIcon.MOVE,Modifier.size(22.dp),MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(18.dp))
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                            Text(title,style=SettingsType.row,maxLines=1,overflow=TextOverflow.Ellipsis)
                            if(row.group) Text("${row.node.shortcuts.size} shortcuts",style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            else NeovimShortcutChips(row.shortcut!!.keys)
                        }
                        if(row.group) ChromeButton(ChromeIcon.EDIT,"Rename Neovim group $title") {renameId=row.node.id;groupDialog=true}
                        ChromeButton(ChromeIcon.CLOSE,if(row.group) "Ungroup Neovim group $title" else "Remove Neovim shortcut $title") {
                            runCatching {
                                if(row.group) NeovimShortcutEditor.ungroup(nodes,row.node.id)
                                else if(row.child==null) nodes.filterNot {it.id==row.node.id}
                                else nodes.map {node->if(node.id==row.node.id) node.copy(shortcuts=node.shortcuts.filterIndexed {index,_->index!=row.child}) else node}
                            }.onSuccess(::update).onFailure {error=it.message}
                        }
                    }
                    HorizontalDivider(Modifier.padding(start=64.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
                    }
                }
            }
            error?.let {Text(it,Modifier.padding(horizontal=24.dp,vertical=8.dp),style=SettingsType.detail,color=MaterialTheme.colorScheme.error)}
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically) {
                TextButton(onClick={update(NeovimShortcutEditor.fromItems(NeovimShortcuts.defaults));groupId=null}) {Text("Reset defaults",style=SettingsType.detail)}
                Button(onClick=::save) {Text("Save",style=SettingsType.row)}
            }
        }
    }
    if(groupDialog) {
        val renamed=nodes.firstOrNull {it.id==renameId}
        NeovimGroupDialog(renamed?.group.orEmpty(),onClose={groupDialog=false}) {name->
            runCatching {
                val value=NeovimShortcutEditor.groupName(name)
                val next=if(renamed==null) nodes+NeovimEditNode(group=value,shortcuts=emptyList()) else nodes.map {if(it.id==renamed.id) it.copy(group=value) else it}
                update(NeovimShortcutEditor.validate(next));groupDialog=false
            }.exceptionOrNull()?.message
        }
    }
}

@Composable private fun NeovimGroupDialog(initial: String,onClose: ()->Unit,onSave: (String)->String?) {
    var name by rememberSaveable {mutableStateOf(initial)}
    var error by remember {mutableStateOf<String?>(null)}
    AlertDialog(onDismissRequest=onClose,title={Text(if(initial.isEmpty()) "Add group" else "Rename group",style=SettingsType.row)},text={
        Column {OutlinedTextField(name,{name=it;error=null},label={Text("Group name")},singleLine=true);error?.let {Text(it,style=SettingsType.detail,color=MaterialTheme.colorScheme.error)}}
    },confirmButton={TextButton(onClick={error=onSave(name)}) {Text("Done")}},dismissButton={TextButton(onClick=onClose) {Text("Cancel")}})
}
