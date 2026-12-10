package io.github.r1x1.concertina

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay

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

@Composable internal fun ServerOrderSheet(model: RexModel, focus: String, onDismiss: () -> Unit) {
    if (model.servers.size < 2) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    SiblingOrderSheet("Reorder servers", "Workspace", model.servers.map { it.id to it.label }, focus, model::moveServer, onDismiss)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun SiblingOrderSheet(
    title: String,
    context: String,
    rows: List<Pair<String, String>>,
    focus: String,
    onMove: (String, String?) -> Boolean,
    onDismiss: () -> Unit,
) {
    val labels = remember(rows) { rows.toMap() }
    val ids = remember(rows) { rows.map { it.first } }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = ids.indexOf(focus).coerceAtLeast(0))
    val drag = remember { TabDrag() }
    val slop = LocalViewConfiguration.current.touchSlop
    val move by rememberUpdatedState(onMove)
    var failed by remember { mutableStateOf(false) }
    val display = if (drag.id != null && drag.order.toSet() == labels.keys) drag.order else ids

    LaunchedEffect(drag.id, drag.pointer) {
        while (drag.id != null) {
            val layout = list.layoutInfo
            val amount = when {
                drag.pointer < layout.viewportStartOffset + 40 -> -12f
                drag.pointer > layout.viewportEndOffset - 40 -> 12f
                else -> break
            }
            if (list.scrollBy(amount) == 0f) break
            drag.cross(amount, list)
            delay(16)
        }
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
            Text("Hold and drag a row, or use the arrows. Moves apply immediately.",
                style = SettingsType.detail, modifier = Modifier.padding(vertical = 8.dp))
            if (failed) Text("The list changed. Try moving the item again.", color = MaterialTheme.colorScheme.error)
            LazyColumn(state = list, modifier = Modifier.weight(1f, fill = false).pointerInput(ids) {
                detectTabDrag(
                    start = { drag.start(ids, list, it.y) },
                    move = { drag.move(it.y, slop, list) },
                    end = {
                        val id = drag.id
                        if (id != null && drag.changed()) {
                            failed = !move(id, drag.order.getOrNull(drag.order.indexOf(id) + 1))
                        }
                        drag.cancel()
                    },
                    cancel = drag::cancel,
                )
            }) {
                items(display, key = { it }) { id ->
                    val label = labels.getValue(id)
                    val index = ids.indexOf(id)
                    Row(Modifier.fillMaxWidth()
                        .then(if (drag.id == id) Modifier else Modifier.animateItem(
                            fadeInSpec = null, placementSpec = tween(FeedbackMillis), fadeOutSpec = null,
                        ))
                        .graphicsLayer { translationY = drag.translation(id, list) }
                        .zIndex(if (drag.id == id) 1f else 0f),
                        verticalAlignment = Alignment.CenterVertically) {
                        ChromeSymbol(ChromeIcon.MOVE, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(label, Modifier.weight(1f).padding(start = 12.dp), style = SettingsType.row,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        ChromeButton(ChromeIcon.UP, "Move $label up", enabled = index > 0) {
                            failed = !move(id, ids[index - 1])
                        }
                        ChromeButton(ChromeIcon.DOWN, "Move $label down", enabled = index < ids.lastIndex) {
                            failed = !move(id, ids.getOrNull(index + 2))
                        }
                    }
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Done") }
        }
    }
}
