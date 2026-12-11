package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first

/** The parent identifies the entire sibling list, even when the menu was opened from search. */
internal data class WorkspaceOrderParent(
    val focus: String,
    val server: ServerProfile,
    val session: String? = null,
    val tab: String? = null,
)

@Composable internal fun WorkspaceOrderSheet(
    parent: WorkspaceOrderParent,
    model: RexModel,
    client: RexConnection,
    groups: List<BrowserServerGroup>,
    active: ServerProfile,
    session: String,
    ready: Boolean,
    onDismiss: () -> Unit,
) {
    val group = groups.firstOrNull { it.server.id == parent.server.id && it.server.endpoint == parent.server.endpoint }
    val section = group?.sessions?.firstOrNull { it.target.session.id == parent.session }
    val tab = section?.tabs?.firstOrNull { it.id == parent.tab }
    val context = listOfNotNull(group?.server?.label, section?.target?.session?.label, tab?.label).joinToString(" / ")
    val title: String
    val rows: List<Pair<String, String>>
    val move: (String, String?) -> Boolean
    when {
        parent.session == null -> {
            title = "Reorder sessions"
            rows = group?.sessions.orEmpty().map { it.target.session.id to it.target.session.label }
            move = { id, before -> model.moveSession(parent.server, id, before) }
        }
        else -> {
            val editable = ready && active.id == parent.server.id && active.endpoint == parent.server.endpoint &&
                session == parent.session
            if (parent.tab == null) {
                title = "Reorder tabs"
                rows = if (editable) section?.tabs.orEmpty().map { it.id to it.label } else emptyList()
                move = { id, before -> client.state.value.selectedSession == parent.session && client.moveTab(id, before) }
            } else {
                title = "Reorder panes"
                rows = if (editable) tab?.panes.orEmpty().map { it.pane.block to it.title } else emptyList()
                move = { id, before -> client.state.value.selectedSession == parent.session && client.movePane(parent.tab, id, before) }
            }
        }
    }
    if (rows.size < 2) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    SiblingOrderSheet(title, context.ifBlank { "Workspace" }, rows, parent.focus, move, onDismiss)
}

@Composable internal fun ServerOrderSheet(model: RexModel, startAt: String, onDismiss: () -> Unit) {
    if (model.servers.size < 2) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    SiblingOrderSheet("Reorder servers", "Workspace", model.servers.map { it.id to it.label },
        focus = null, onMove = model::moveServer, onDismiss = onDismiss, startAt = startAt)
}

private data class ArrowMove(val id: String, val previousIndex: Int, val rowHeight: Int)

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SiblingOrderSheet(
    title: String,
    context: String,
    rows: List<Pair<String, String>>,
    focus: String?,
    onMove: (String, String?) -> Boolean,
    onDismiss: () -> Unit,
    startAt: String? = focus,
) {
    val labels = remember(rows) { rows.toMap() }
    val ids = remember(rows) { rows.map { it.first } }
    val duplicateLabels = remember(rows) { rows.groupingBy { it.second }.eachCount().filterValues { it > 1 }.keys }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = startAt?.let(ids::indexOf)?.coerceAtLeast(0) ?: 0)
    val drag = remember(list) { ReorderDrag(list) }
    var failed by remember { mutableStateOf(false) }
    var arrowMove by remember { mutableStateOf<ArrowMove?>(null) }
    val colors = MaterialTheme.colorScheme

    fun moveWithArrow(id: String, index: Int, before: String?) {
        val height = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }?.size ?: 0
        failed = !onMove(id, before)
        if (!failed) arrowMove = ArrowMove(id, index, height)
    }

    LaunchedEffect(ids, arrowMove) {
        val moved = arrowMove ?: return@LaunchedEffect
        val index = ids.indexOf(moved.id)
        if (index == moved.previousIndex) return@LaunchedEffect
        if (index >= 0) {
            // Lazy list positions still refer to the old order until it measures the changed rows.
            val layout = snapshotFlow { list.layoutInfo }.first { info ->
                info.totalItemsCount == ids.size && info.visibleItemsInfo.all { ids.getOrNull(it.index) == it.key }
            }
            val row = layout.visibleItemsInfo.firstOrNull { it.key == moved.id }
            when {
                row == null -> {
                    val spaceBelow = (layout.viewportSize.height - moved.rowHeight).coerceAtLeast(0)
                    val offset = if (index > list.firstVisibleItemIndex) -spaceBelow else 0
                    list.scrollToItem(index, offset)
                }
                row.offset < layout.viewportStartOffset -> list.scrollBy((row.offset - layout.viewportStartOffset).toFloat())
                row.offset + row.size > layout.viewportEndOffset ->
                    list.scrollBy((row.offset + row.size - layout.viewportEndOffset).toFloat())
            }
        }
        arrowMove = null
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        ApplySheetStatusBar()
        SheetNoticeHost()
        Column(Modifier.fillMaxWidth().heightIn(max = 600.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(context, style = SettingsType.detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, style = SettingsType.title)
            Text("Drag the grips or use the arrows. Moves save automatically.",
                style = SettingsType.detail, modifier = Modifier.padding(vertical = 8.dp))
            if (failed) Text("The list changed. Try moving the item again.", color = MaterialTheme.colorScheme.error)
            LazyColumn(state = list, modifier = Modifier.weight(1f, fill = false).reorderGestures(ids, drag) { id, before ->
                failed = !onMove(id, before)
            }) {
                items(drag.displayOrder(ids), key = { it }) { id ->
                    val label = labels.getValue(id)
                    val index = ids.indexOf(id)
                    val source = id == focus
                    val active = drag.id == id
                    val rowColor = if (active) colors.secondaryContainer else colors.primaryContainer
                    val contentColor = when {
                        active -> colors.onSecondaryContainer
                        source -> colors.onPrimaryContainer
                        else -> colors.onSurface
                    }
                    val position = if (label in duplicateLabels) ", position ${index + 1} of ${ids.size}" else ""
                    Row(Modifier.fillMaxWidth()
                        .then(reorderItem(drag, id))
                        .then(if (active || source) Modifier.clip(ReorderRowShape).background(rowColor) else Modifier)
                        .then(if (source) Modifier.semantics(mergeDescendants = true) {
                            stateDescription = "Opened from this item"
                        } else Modifier)
                        .padding(end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        ReorderHandle(id, if (active || source) contentColor else colors.onSurfaceVariant)
                        Text(label, Modifier.weight(1f), style = SettingsType.row, color = contentColor,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        ChromeButton(ChromeIcon.UP, "Move $label up$position", enabled = index > 0) {
                            moveWithArrow(id, index, ids[index - 1])
                        }
                        ChromeButton(ChromeIcon.DOWN, "Move $label down$position", enabled = index < ids.lastIndex) {
                            moveWithArrow(id, index, ids.getOrNull(index + 2))
                        }
                    }
                }
            }
            FilledTonalButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End).padding(top = 8.dp)) {
                Text("Done")
            }
        }
    }
}
