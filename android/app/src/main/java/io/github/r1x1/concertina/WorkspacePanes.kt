package io.github.r1x1.concertina

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal data class TerminalCloseTarget(val session: String, val id: String, val label: String, val tab: Boolean, val blocks: List<String>,
    /** Set for a session that isn't open. */ val remote: SessionTabActions? = null, val window: String = id)

internal data class PaneTileStatus(
    val state: ActivityState?,
    val label: String,
    val progress: Int?,
    val busy: Boolean,
    val unread: Int,
    val terminalProgress: TerminalProgress?,
)

internal fun paneTileStatus(app: AppState, record: ActivityRecord?, block: String, unread: Int): PaneTileStatus {
    val report = app.terminalProgress[block] ?: record?.terminalProgress
    val effective = when {
        report?.state == "error" -> ActivityState.ERROR
        report?.state == "pause" -> ActivityState.BLOCKED
        (block in app.workingBlocks || report?.busy == true) &&
            (record?.state?.priority ?: Int.MAX_VALUE) >= ActivityState.WORKING.priority -> ActivityState.WORKING
        else -> record?.state
    }
    val currentReport = report?.takeUnless { it.busy && effective != ActivityState.WORKING }
    val currentRecord = record?.takeIf { it.state == effective && it.state != ActivityState.IDLE }
    val progress = currentReport?.percent ?: currentRecord?.progress
    val label = when {
        currentReport != null -> currentReport.description
        currentRecord != null -> listOf(currentRecord.stateLabel, progress?.let { "$it%" }.orEmpty())
            .filter { it.isNotBlank() }.joinToString(" · ")
        effective == ActivityState.WORKING -> "Working"
        else -> ""
    }
    return PaneTileStatus(effective, label, progress, effective == ActivityState.WORKING && progress == null, unread, currentReport)
}

internal fun tabRowStatus(
    tab: BrowserTabGroup,
    activityByPane: Map<String, List<ActivityRecord>>,
    seen: Set<String>,
    local: AppState?,
): SessionRowStatus {
    val records = mutableListOf<ActivityRecord>()
    val livePanes = mutableListOf<PaneTileStatus>()
    for (target in tab.panes) {
        val block = target.pane.block
        val paneRecords = activityByPane[block].orEmpty()
        records += paneRecords
        if (paneRecords.any { it.state.priority <= ActivityState.WORKING.priority || it.terminalProgress != null }) continue

        if (local != null) {
            val live = paneTileStatus(local, null, block, unread = 0)
            if (live.state != null) livePanes += live
        } else if (target.activity == ActivityState.WORKING) {
            livePanes += PaneTileStatus(ActivityState.WORKING, "Working", null, true, 0, null)
        }
    }
    return sessionRowStatus(records, seen, livePanes)
}

internal val RaisedMenuShape = RoundedCornerShape(14.dp)

internal fun ColorScheme.raisedMenuBorder() = BorderStroke(1.dp, onSurfaceVariant.copy(alpha = 0.60f))

@Composable internal fun RaisedDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        shape = RaisedMenuShape,
        containerColor = colors.surfaceContainerHigh,
        border = colors.raisedMenuBorder(),
        content = content,
    )
}

private data class WorkspacePaneInfo(
    val program: ProgramIdentity,
    val title: String,
    val current: Boolean,
    val placement: PanePlacement?,
    val status: PaneTileStatus,
)

private fun workspacePaneInfo(
    target: PaneCatalogTarget,
    window: WindowItem?,
    state: AppState,
    selected: String,
    badges: ActivityBadges,
    activity: Map<String, ActivityRecord>,
): WorkspacePaneInfo {
    val id = target.pane.block
    val local = window != null
    val program = (if (local) state.programs[id] else null) ?: target.pane.program
    val status = if (local) paneTileStatus(state, activity[id], id, badges.panes[id] ?: 0)
    else PaneTileStatus(target.activity, target.activity?.label.orEmpty(), null, target.activity == ActivityState.WORKING, 0, null)
    return WorkspacePaneInfo(
        program, program.paneTitle(target.pane.label, target.pane.title), local && id == selected,
        window?.layout?.firstOrNull { it.id == id }, status,
    )
}

@Composable internal fun WorkspacePaneBranch(expanded: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically(tween(FeedbackMillis), expandFrom = Alignment.Top) + fadeIn(tween(FeedbackMillis)),
        exit = shrinkVertically(tween(FeedbackMillis), shrinkTowards = Alignment.Top) + fadeOut(tween(DismissMillis)),
    ) { content() }
}

@Composable internal fun WorkspaceTabHeader(
    title: String,
    count: Int,
    status: SessionRowStatus,
    current: Boolean,
    expanded: Boolean,
    canToggle: Boolean,
    onToggle: () -> Unit,
    onOpen: (() -> Unit)?,
    onLongPress: (() -> Unit)?,
    onNewPane: (() -> Unit)?,
    menuModifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (count > 1) {
            IconButton(
                onClick = onToggle, enabled = canToggle,
                modifier = Modifier.size(48.dp).semantics {
                    contentDescription = if (expanded) "Collapse $title" else "Expand $title"
                    stateDescription = if (expanded) "Expanded" else "Collapsed"
                },
            ) { WorkspaceDisclosure(expanded, if (current) colors.primary else colors.onSurfaceVariant) }
        } else Spacer(Modifier.width(16.dp))
        Column(
            Modifier.weight(1f).then(menuModifier)
                .combinedClickable(
                    enabled = onOpen != null || onLongPress != null, role = Role.Button,
                    onClickLabel = "Open $title", onLongClickLabel = "Tab actions for $title".takeIf { onLongPress != null },
                    onLongClick = onLongPress, onClick = { onOpen?.invoke() },
                )
                .semantics { if (current) stateDescription = "Current tab" }
                .heightIn(min = 48.dp).padding(end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            Text(
                title,
                style = SettingsType.detail.copy(fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium)
                    .forWorkspaceSidebar(),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (current) colors.onSurface else colors.onSurfaceVariant,
            )
            WorkspaceRowDetails(if (count > 1) workspacePaneCountLabel(count) else null, status)
        }
        if (count > 1 && onNewPane != null) {
            ChromeButton(ChromeIcon.ADD, "New pane in $title", onClick = onNewPane)
        }
    }
}

@Composable internal fun WorkspaceTab(
    tab: BrowserTabGroup,
    window: WindowItem?,
    windows: List<WindowItem>,
    client: RexConnection,
    state: AppState,
    selected: String,
    ready: Boolean,
    preview: Boolean,
    badges: ActivityBadges,
    activity: Map<String, ActivityRecord>,
    status: SessionRowStatus,
    onOpen: (PaneCatalogTarget) -> Unit,
    onClose: (TerminalCloseTarget) -> Unit,
    onCreatePane: (String) -> Unit,
    expanded: Boolean,
    onToggle: () -> Unit,
    onReorderTabs: () -> Unit,
    onReorderPanes: (String) -> Unit,
    fullTab: BrowserTabGroup = tab,
    remembered: String? = null,
    reordering: Boolean = false,
    separatePanes: Boolean = false,
    remote: SessionTabActions? = null,
) {
    val title = tab.label
    val session = remote?.session ?: state.selectedSession
    // Another session's layout isn't loaded, so its menus offer only what the list can describe.
    val menuWindow = window ?: remote?.let {
        WindowItem(tab.id, title, fullTab.panes.map { pane -> BlockItem(pane.pane.block, pane.pane.label, pane.pane.details) })
    }
    val multi = fullTab.panes.size > 1
    val destination = fullTab.openTarget(selected.takeIf { window != null }, remembered)
    val hasActivePane = window != null && fullTab.panes.any { it.pane.block == selected }
    val canLongPress = !reordering && !separatePanes && !preview && (if (window != null) ready else remote != null)
    val canOpen = !reordering && !separatePanes && (window == null || ready || preview)
    val newPane = destination?.takeIf { canLongPress && window != null }?.let { anchor -> { onCreatePane(anchor.pane.block) } }
    var moving by remember(state.selectedSession, window?.id, state.connectionEpoch) { mutableStateOf(false) }
    var tabMenuOpen by remember(canLongPress, window?.id) { mutableStateOf(false) }
    val tabMenuPress = remember(canLongPress, window?.id) { WorkspaceMenuPress() }
    var rename by remember { mutableStateOf<TerminalRenameTarget?>(null) }
    var dock by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth()) {
        val longPress = if (canLongPress) ({ tabMenuPress.capture(); tabMenuOpen = true }) else null
        val menuModifier = Modifier.observeWorkspaceMenuPress(tabMenuPress.takeIf { canLongPress })
        if (!multi && destination != null) {
            val info = workspacePaneInfo(destination, window, state, selected, badges, activity)
            val tile = if (window != null) info.status else info.status.copy(
                label = status.label.takeIf { status.unread == 0 }.orEmpty().ifBlank { info.status.label },
                progress = status.progress, unread = status.unread, terminalProgress = status.terminalProgress,
            )
            WorkspacePaneRow(
                title, info.program, tile, destination.pane.details.subtitle(destination.pane.directory), info.current, null, canOpen,
                onOpen = { onOpen(destination) }, modifier = Modifier.padding(start = 24.dp).then(menuModifier),
                onLongClick = longPress, longClickLabel = "Tab actions for $title",
            )
        } else {
            WorkspaceTabHeader(
                title, fullTab.panes.size, status, hasActivePane, expanded, !reordering,
                onToggle, if (canOpen && destination != null) ({ onOpen(destination) }) else null,
                longPress, newPane, menuModifier,
            )
        }
        if (menuWindow != null && canLongPress) {
            WorkspaceTabMenu(
                menuWindow, session, title, tabMenuOpen, { tabMenuOpen = false },
                onReorderTabs.takeIf { window != null && windows.size > 1 }, { rename = it }, { onClose(it.copy(remote = remote)) },
                onNewPane = newPane,
                onMove = if ((remote?.destinations ?: state.tabDestinations(menuWindow.id)).isEmpty()) null else ({ moving = true }),
                anchor = tabMenuPress.anchor,
            )
        }
        if (!multi || separatePanes || reordering) return@Column
        WorkspacePaneBranch(expanded) {
            Column(Modifier.fillMaxWidth().semantics { contentDescription = "Panes in $title" }) {
                for (target in tab.panes) key(target.pane.block) {
                    val info = workspacePaneInfo(target, window, state, selected, badges, activity)
                    WorkspaceCatalogPane(
                        target, info, modifier = Modifier.padding(start = 40.dp),
                        enabled = expanded && (window == null || ready || preview),
                        onOpen = { onOpen(target) },
                        menu = if (expanded && menuWindow != null && canLongPress) ({ open, dismiss, anchor ->
                            PaneActions(client, state, menuWindow, target, info.title, info.placement, open, dismiss,
                                if (window != null) ({ onReorderPanes(target.pane.block) }) else null, { rename = it }, { dock = target.pane.block },
                                { onClose(it.copy(remote = remote)) }, anchor)
                        }) else null,
                    )
                }
            }
        }
    }
    if (moving && menuWindow != null) {
        MoveTabDialog(title, remote?.destinations ?: state.tabDestinations(menuWindow.id),
            window != null && window.blocks.any { it.id == selected }, remote != null || ready,
            tabs = remote?.tabs ?: state.paneCatalog?.tabs.orEmpty(),
            onMove = { to, before ->
                remote?.edit(TerminalEdit("move_tab", menuWindow.id, menuWindow.id, title, destination = to, before = before.orEmpty()))
                    ?: client.transferTab(session, menuWindow.id, to, before)
            },
            onClose = { moving = false })
    }
    rename?.let { target ->
        val exists = menuWindow != null && (target.tab || menuWindow.blocks.any { it.id == target.id })
        TerminalRenameDialog(
            target,
            (remote != null || ready) && exists,
            onSave = {
                val action = if (target.tab) "rename_tab" else "rename_pane"
                if (remote != null) remote.edit(TerminalEdit(action, target.window, target.id, target.label.ifBlank { title }, label = it.trim()))
                else client.editTerminal(
                    state.selectedSession,
                    target.window,
                    target.id,
                    action,
                    label = it,
                )
            },
            onClose = { rename = null },
        )
    }
    dock?.let { id ->
        DockPaneSheet(
            window,
            state.programs,
            state.titles,
            ready && window?.layout?.any { it.id == id && it.floating } == true,
            onDock = { anchor, split ->
                window != null && client.editTerminal(
                    state.selectedSession,
                    window.id,
                    id,
                    "dock_pane",
                    anchor = anchor,
                    split = split,
                )
            },
            onClose = { dock = null },
        )
    }
}

@Composable internal fun WorkspaceReorderPane(
    target: PaneCatalogTarget,
    window: WindowItem?,
    state: AppState,
    selected: String,
    badges: ActivityBadges,
    activity: Map<String, ActivityRecord>,
) {
    WorkspaceCatalogPane(target, workspacePaneInfo(target, window, state, selected, badges, activity),
        modifier = Modifier.padding(start = 40.dp), enabled = false, onOpen = {})
}

@Composable private fun WorkspaceCatalogPane(
    target: PaneCatalogTarget,
    info: WorkspacePaneInfo,
    modifier: Modifier,
    enabled: Boolean,
    onOpen: () -> Unit,
    menu: (@Composable (Boolean, () -> Unit, Offset?) -> Unit)? = null,
) {
    var menuOpen by remember(menu != null) { mutableStateOf(false) }
    val press = remember { WorkspaceMenuPress() }.takeIf { menu != null }
    WorkspacePaneRow(
        title = info.title,
        program = info.program,
        status = info.status,
        directory = target.pane.details.subtitle(target.pane.directory),
        current = info.current,
        placement = info.placement,
        enabled = enabled,
        onOpen = onOpen,
        modifier = modifier.observeWorkspaceMenuPress(press),
        onLongClick = if (press != null) ({ press.capture(); menuOpen = true }) else null,
        actions = if (menu != null) ({ menu(menuOpen, { menuOpen = false }, press?.anchor) }) else null,
    )
}

@Composable private fun WorkspaceTabMenu(
    window: WindowItem,
    session: String,
    title: String,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onReorder: (() -> Unit)?,
    onRename: (TerminalRenameTarget) -> Unit,
    onClose: (TerminalCloseTarget) -> Unit,
    onMove: (() -> Unit)?,
    onNewPane: (() -> Unit)? = null,
    anchor: Offset? = null,
) {
    ContextActionMenu(expanded, onDismiss, anchor) {
        MenuAction("Rename tab", ChromeIcon.EDIT) {
            onDismiss()
            onRename(TerminalRenameTarget(window.id, window.id, true, window.label))
        }
        if (onReorder != null) MenuAction("Reorder tabs", ChromeIcon.MOVE) {
            onDismiss()
            onReorder()
        }
        if (onMove != null) MenuAction("Move to session…", ChromeIcon.ARROWS) {
            onDismiss()
            onMove()
        }
        if (onNewPane != null) MenuAction("New pane", ChromeIcon.ADD) {
            onDismiss()
            onNewPane()
        }
        MenuAction("Close tab", ChromeIcon.CLOSE, destructive = true) {
            onDismiss()
            onClose(TerminalCloseTarget(session, window.id, title, true, window.blocks.map { it.id }))
        }
    }
}

@Composable private fun PaneActions(
    client: RexConnection,
    state: AppState,
    window: WindowItem,
    target: PaneCatalogTarget,
    title: String,
    placement: PanePlacement?,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onReorder: (() -> Unit)?,
    onRename: (TerminalRenameTarget) -> Unit,
    onDock: () -> Unit,
    onClose: (TerminalCloseTarget) -> Unit,
    anchor: Offset?,
) {
    val id = target.pane.block
    val session = target.session.id
    Box {
        ContextActionMenu(expanded, onDismiss, anchor) {
            MenuAction("Rename pane", ChromeIcon.EDIT) {
                onDismiss()
                onRename(TerminalRenameTarget(window.id, id, false, target.pane.label))
            }
            if (onReorder != null && window.blocks.size > 1) MenuAction("Reorder panes", ChromeIcon.MOVE) {
                onDismiss()
                onReorder()
            }
            if (placement?.floating == true) {
                if (!placement.minimized && window.blocks.any { it.id == state.selectedBlock }) {
                    MenuAction("Minimize", ChromeIcon.MINIMIZE) {
                        onDismiss()
                        client.minimizeFloating(session, window.id, placement)
                    }
                }
                if (window.tiledPanes().isNotEmpty()) MenuAction("Dock pane", ChromeIcon.SPLIT) {
                    onDismiss()
                    onDock()
                }
            }
            MenuAction("Close pane", ChromeIcon.CLOSE, destructive = true) {
                onDismiss()
                onClose(TerminalCloseTarget(session, id, title, false, listOf(id), window = window.id))
            }
        }
    }
}
