package io.github.r1x1.concertina

import android.graphics.Paint
import android.graphics.Picture
import android.graphics.Typeface
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest

internal data class TerminalCloseTarget(val session: String, val id: String, val label: String, val tab: Boolean, val blocks: List<String>)

internal fun trayPreviewRequests(
    visible: List<String>,
    active: String,
    cached: Set<String>,
    minimized: Set<String>,
    requested: Set<String> = emptySet(),
    eligible: Set<String> = visible.toSet(),
): List<String> =
    visible.asSequence()
        .filter { it in eligible && it != active && it !in cached && it !in minimized && it !in requested }
        .distinct()
        .take(8)
        .toList()

internal suspend fun prefetchTrayPreviews(
    visible: Flow<List<String>>,
    cached: Flow<Set<String>>,
    selected: String,
    minimized: Set<String>,
    eligible: Set<String>,
    request: (List<String>) -> Unit,
) {
    visible.collectLatest { ids ->
        delay(140)
        // A new peek replaces the previous native request. Retry panes still visible
        // after a scroll, and fill later batches as this viewport's previews arrive.
        val requested = mutableSetOf<String>()
        var pending = emptyList<String>()
        cached.collect { received ->
            if (pending.isNotEmpty() && pending.none { it in received }) return@collect
            pending = trayPreviewRequests(ids, selected, received, minimized, requested, eligible)
            if (pending.isNotEmpty()) {
                requested.addAll(pending)
                request(pending)
            }
        }
    }
}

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

internal val RaisedMenuShape = RoundedCornerShape(14.dp)

internal fun ColorScheme.raisedMenuBorder() = BorderStroke(1.dp, onSurfaceVariant.copy(alpha = 0.60f))

@Composable internal fun RaisedDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    anchor: Offset? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val menu: @Composable () -> Unit = {
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            shape = RaisedMenuShape,
            containerColor = colors.surfaceContainerHigh,
            border = colors.raisedMenuBorder(),
            content = content,
        )
    }
    if (anchor == null) {
        menu()
    } else {
        var offset by remember(anchor) { mutableStateOf<IntOffset?>(null) }
        // A point-sized anchor lets DropdownMenu position itself within the window.
        Box(Modifier.onGloballyPositioned { offset = it.screenToLocal(anchor).round() }) {
            offset?.let { position -> Box(Modifier.absoluteOffset { position }) { menu() } }
        }
    }
}

@Composable internal fun MenuAction(
    label: String,
    icon: ChromeIcon,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = if (destructive) MaterialTheme.colorScheme.error else LocalContentColor.current
    DropdownMenuItem(
        text = { Text(label, color = if (destructive && enabled) tint else Color.Unspecified) },
        leadingIcon = { ChromeSymbol(icon, color = if (destructive && enabled) tint else MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.85f else 0.38f)) },
        enabled = enabled,
        onClick = onClick,
    )
}

/** Only a visible focused tile samples output; avoid rebuilding the grid for every terminal frame. */
@Composable internal fun FocusedPreview(
    client: RexConnection,
    fallback: TerminalScreen?,
    program: ProgramIdentity,
    sampling: Boolean,
) {
    val layout by client.displayLayout.collectAsState()
    val frame by key(client, layout.target, layout.hasScreen) {
        produceState(client.screenForLayout(layout), sampling) {
            if (layout.hasScreen && sampling) client.terminal.collect {
                value = client.screenForLayout(layout)
                delay(250)
            }
        }
    }
    val screen = frame ?: fallback
    Crossfade(targetState = screen != null, animationSpec = tween(180), label = "FocusedPreviewSwap") { hasScreen ->
        if (hasScreen && screen != null) PaneSnapshot(screen)
        else PanePreviewPlaceholder(program, minimized = false)
    }
}

/** Record only the cells that fit the thumbnail. No terminal view, stream or ownership change. */
@Composable internal fun PaneSnapshot(frame: TerminalScreen) {
    val palette = LocalTerminalPalette.current
    val colors = remember { TerminalTextColors() }
    Spacer(Modifier.fillMaxSize().background(Color(palette.background)).drawWithCache {
        val picture = Picture()
        val canvas = picture.beginRecording(size.width.toInt().coerceAtLeast(1), size.height.toInt().coerceAtLeast(1))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
        val gutter = 6.dp.toPx()
        val cell = (size.width - 2 * gutter).coerceAtLeast(1f) / frame.columns.coerceIn(28, 90)
        paint.textSize = cell * 1.64f
        val line = cell * 2.12f
        val rows = minOf(((size.height - gutter) / line).toInt().coerceIn(1, 40), frame.lines.size)
        fun drawCells(backgrounds: Boolean, glyphs: Boolean) {
            for (y in 0 until rows) for (c in frame.lines[y]) {
                // Ghostty emits each row in ascending column order.
                if (c.x >= 90) break
                if (c.width <= 0) continue
                if (backgrounds) {
                    val background = if (c.attributes and 8 != 0) palette.foreground(c) else palette.background(c)
                    if (background != palette.background) {
                        paint.color = background
                        canvas.drawRect(gutter + c.x * cell, gutter + y * line, gutter + (c.x + c.width) * cell, gutter + (y + 1) * line, paint)
                    }
                }
                if (glyphs && c.attributes and 16 == 0 && c.text.isNotBlank() && c.text.codePointAt(0) != 0x10eeee) {
                    paint.color = colors.foreground(palette, c)
                    canvas.drawText(c.text, gutter + c.x * cell, gutter + (y + 1) * line, paint)
                }
            }
        }
        if (frame.images.isEmpty()) drawCells(backgrounds = true, glyphs = true) else {
            val images = TerminalImages()
            fun drawImages(layer: Int) = images.draw(canvas, frame, layer, gutter, gutter, size.width - gutter, size.height, cell, line)
            drawImages(0)
            drawCells(backgrounds = true, glyphs = false)
            drawImages(1)
            drawCells(backgrounds = false, glyphs = true)
            drawImages(2)
        }
        picture.endRecording()
        onDrawBehind { drawIntoCanvas { it.nativeCanvas.drawPicture(picture) } }
    })
}

internal data class WorkspaceStrip(val top: Int, val height: Int, val panes: List<PaneCatalogTarget>) {
    fun intersects(tabOffset: Int, viewportStart: Int, viewportEnd: Int): Boolean {
        val start = tabOffset + top
        return height > 0 && start < viewportEnd && start + height > viewportStart
    }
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
    query: String,
    sampling: Boolean,
    catalogThumbnail: (PaneCatalogTarget) -> TerminalScreen?,
    onVisible: (WorkspaceStrip?) -> Unit,
    onOpen: (PaneCatalogTarget) -> Unit,
    onClose: (TerminalCloseTarget) -> Unit,
    onCreatePane: (String) -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean,
    onToggle: () -> Unit,
    onReorderTabs: () -> Unit,
    onReorderPanes: (String) -> Unit,
    isFirst: Boolean = true,
    sidebar: Boolean = false,
    longPressMenus: Boolean = sidebar,
) {
    val list = if (sidebar) null else {
        val initialPane = if (window == null) 0 else tab.panes.indexOfFirst { it.pane.block == selected }.coerceAtLeast(0)
        val browseList = rememberLazyListState(initialFirstVisibleItemIndex = initialPane)
        if (query.isBlank()) browseList else key(query) { rememberLazyListState() }
    }
    var headerHeight by remember { mutableIntStateOf(0) }
    var stripHeight by remember { mutableIntStateOf(0) }
    val panesById by rememberUpdatedState(remember(tab.panes) { tab.panes.associateBy { it.pane.block } })
    if (list != null) LaunchedEffect(list, expanded) {
        if (!expanded) return@LaunchedEffect
        try {
            snapshotFlow {
                val panes = list.layoutInfo.visibleItemsInfo.mapNotNull { panesById[it.key as? String] }
                WorkspaceStrip(headerHeight, stripHeight, panes)
            }.collect(onVisible)
        } finally {
            onVisible(null)
        }
    }
    val title = tab.label.ifBlank { "Panes" }
    val hasActivePane = window != null && tab.panes.any { it.pane.block == selected }
    val colors = MaterialTheme.colorScheme
    val canLongPress = longPressMenus && window != null && !preview && ready
    val paneAnchor = window?.takeIf { canLongPress }?.let {
        val visiblePanes = it.visiblePanes()
        visiblePanes.firstOrNull { pane -> pane.id == selected } ?: visiblePanes.firstOrNull() ?: it.blocks.firstOrNull()
    }
    val newPane = paneAnchor?.let { anchor -> { onCreatePane(anchor.id) } }
    var tabMenuOpen by remember(canLongPress, window?.id) { mutableStateOf(false) }
    val tabMenuPress = remember(canLongPress, window?.id) { WorkspaceMenuPress() }
    var rename by remember { mutableStateOf<TerminalRenameTarget?>(null) }
    var dock by remember { mutableStateOf<String?>(null) }

    Column(modifier.fillMaxWidth().padding(bottom = if (expanded && !sidebar) 12.dp else 0.dp)) {
        Column(Modifier.fillMaxWidth().onSizeChanged { headerHeight = it.height }) {
            if (!isFirst && !sidebar) {
                HorizontalDivider(
                    Modifier.padding(horizontal = 12.dp),
                    thickness = 0.5.dp,
                    color = colors.outline.copy(alpha = 0.35f),
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f)
                        .observeWorkspaceMenuPress(tabMenuPress.takeIf { canLongPress })
                        .combinedClickable(
                            role = Role.Button,
                            onClickLabel = if (expanded) "Collapse tab" else "Expand tab",
                            onLongClickLabel = "Tab actions for $title".takeIf { canLongPress },
                            onLongClick = if (canLongPress) ({ tabMenuPress.capture(); tabMenuOpen = true }) else null,
                            onClick = onToggle,
                        )
                        .semantics {
                            val expansion = if (expanded) "Expanded" else "Collapsed"
                            stateDescription = if (sidebar && hasActivePane) "Current tab, ${expansion.lowercase()}" else expansion
                        }
                        .heightIn(min = 48.dp)
                        .padding(start = if (sidebar) 28.dp else 24.dp, end = if (sidebar) 0.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WorkspaceDisclosure(expanded, if (hasActivePane) colors.primary else colors.onSurfaceVariant)
                    Text(
                        title,
                        Modifier.weight(1f, fill = sidebar),
                        style = SettingsType.detail.copy(fontWeight = if (hasActivePane) FontWeight.SemiBold else FontWeight.Medium)
                            .forWorkspaceSidebar(sidebar),
                        maxLines = if (sidebar) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                        color = if (hasActivePane) colors.onSurface else colors.onSurfaceVariant,
                    )
                    if (tab.panes.size > 1 && (!sidebar || !expanded)) {
                        Text("· ${tab.panes.size}", style = SettingsType.detail.copy(fontSize = 12.sp).forWorkspaceSidebar(sidebar),
                            color = colors.onSurfaceVariant, maxLines = 1)
                    }
                    if (window != null && !preview && !longPressMenus) {
                        WorkspaceTabActions(window, state.selectedSession, title, ready,
                            onReorderTabs.takeIf { windows.size > 1 }, { rename = it }, onClose)
                    }
                }
                if (sidebar && newPane != null) {
                    ChromeButton(ChromeIcon.ADD, "New pane in $title", onClick = newPane)
                }
            }
            if (window != null && canLongPress) {
                WorkspaceTabMenu(
                    window, state.selectedSession, title, tabMenuOpen, { tabMenuOpen = false },
                    onReorderTabs.takeIf { windows.size > 1 }, { rename = it }, onClose,
                    onNewPane = newPane,
                    anchor = tabMenuPress.anchor,
                )
            }
            if (expanded && !sidebar) Spacer(Modifier.height(4.dp))
        }
        if (!expanded) return@Column
        if (list == null) {
            if (tab.panes.isEmpty()) {
                Text("No panes", Modifier.padding(start = 40.dp, top = 4.dp, bottom = 8.dp),
                    style = SettingsType.detail.forWorkspaceSidebar(), color = colors.onSurfaceVariant)
            } else {
                Column(Modifier.fillMaxWidth().semantics { contentDescription = "Panes in $title" }) {
                    for (target in tab.panes) key(target.pane.block) {
                        val info = workspacePaneInfo(target, window, state, selected, badges, activity)
                        val hasActions = window != null && !preview
                        var menuOpen by remember(ready) { mutableStateOf(false) }
                        val menuPress = remember(ready) { WorkspaceMenuPress() }.takeIf { longPressMenus && hasActions && ready }
                        WorkspacePaneRow(
                            title = info.title,
                            program = info.program,
                            status = info.status,
                            directory = target.pane.directory,
                            current = info.current,
                            placement = info.placement,
                            enabled = window == null || ready || preview,
                            onOpen = { onOpen(target) },
                            modifier = Modifier.padding(start = 36.dp).observeWorkspaceMenuPress(menuPress),
                            onLongClick = if (hasActions && ready) ({ menuPress?.capture(); menuOpen = true }) else null,
                            actions = if (window != null && !preview) ({
                                PaneActions(client, state, window, target, info.title, info.placement, ready,
                                    menuOpen, { menuOpen = it }, { onReorderPanes(target.pane.block) },
                                    { rename = it }, { dock = target.pane.block }, onClose, longPressMenus, menuPress?.anchor)
                            }) else null,
                        )
                    }
                }
            }
        } else if (tab.panes.isEmpty()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface.copy(alpha = 0.75f))
                    .border(1.dp, colors.outline.copy(alpha = 0.42f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                Text("No panes", style = SettingsType.detail, color = colors.onSurfaceVariant)
            }
        } else BoxWithConstraints(Modifier.fillMaxWidth()) {
            val singlePane = tab.panes.size == 1
            val tileWidth = if (singlePane) {
                (maxWidth - 24.dp).coerceAtLeast(1.dp)
            } else {
                // Show a clear invitation of the next pane while keeping cards balanced inside the session card.
                ((maxWidth - 34.dp) * 0.56f).coerceIn(166.dp, 248.dp)
            }
            LazyRow(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { stripHeight = it.height }
                    .semantics { contentDescription = "Panes in $title" },
                state = list,
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(tab.panes, key = { it.pane.block }, contentType = { "pane" }) { target ->
                    WorkspacePreviewCard(
                        target = target,
                        window = window,
                        client = client,
                        state = state,
                        selected = selected,
                        ready = ready,
                        preview = preview,
                        badges = badges,
                        activity = activity,
                        sampling = sampling,
                        catalogThumbnail = catalogThumbnail,
                        onOpen = onOpen,
                        onClose = onClose,
                        onReorder = { onReorderPanes(target.pane.block) },
                        onRename = { rename = it },
                        onDock = { dock = target.pane.block },
                        modifier = Modifier.width(tileWidth),
                    )
                }
            }
        }
    }
    rename?.let { target ->
        val exists = window != null && (target.tab || window.blocks.any { it.id == target.id })
        TerminalRenameDialog(
            target,
            ready && exists,
            onSave = {
                client.editTerminal(
                    state.selectedSession,
                    target.window,
                    target.id,
                    if (target.tab) "rename_tab" else "rename_pane",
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

@Composable internal fun WorkspaceTabActions(
    window: WindowItem,
    session: String,
    title: String,
    ready: Boolean,
    onReorder: (() -> Unit)?,
    onRename: (TerminalRenameTarget) -> Unit,
    onClose: (TerminalCloseTarget) -> Unit,
) {
    var menu by remember(ready, window.id) { mutableStateOf(false) }
    Box {
        ChromeButton(ChromeIcon.MORE, "Tab actions for $title", enabled = ready) { menu = true }
        WorkspaceTabMenu(window, session, title, menu, { menu = false }, onReorder, onRename, onClose)
    }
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
    onNewPane: (() -> Unit)? = null,
    anchor: Offset? = null,
) {
    RaisedDropdownMenu(expanded, onDismiss, anchor) {
        if (onNewPane != null) MenuAction("New pane", ChromeIcon.ADD) {
            onDismiss()
            onNewPane()
        }
        MenuAction("Rename tab", ChromeIcon.EDIT) {
            onDismiss()
            onRename(TerminalRenameTarget(window.id, window.id, true, window.label))
        }
        if (onReorder != null) MenuAction("Reorder tabs", ChromeIcon.MOVE) {
            onDismiss()
            onReorder()
        }
        MenuAction("Close tab", ChromeIcon.CLOSE, destructive = true) {
            onDismiss()
            onClose(TerminalCloseTarget(session, window.id, title, true, window.blocks.map { it.id }))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun WorkspacePreviewCard(
    target: PaneCatalogTarget,
    window: WindowItem?,
    client: RexConnection,
    state: AppState,
    selected: String,
    ready: Boolean,
    preview: Boolean,
    badges: ActivityBadges,
    activity: Map<String, ActivityRecord>,
    sampling: Boolean,
    catalogThumbnail: (PaneCatalogTarget) -> TerminalScreen?,
    onOpen: (PaneCatalogTarget) -> Unit,
    onClose: (TerminalCloseTarget) -> Unit,
    onReorder: () -> Unit,
    onRename: (TerminalRenameTarget) -> Unit,
    onDock: () -> Unit,
    modifier: Modifier = Modifier,
    previewHeight: Dp = 104.dp,
) {
    val colors = MaterialTheme.colorScheme
    val id = target.pane.block
    val local = window != null
    val frame = if (local) client.paneFrames[id] else catalogThumbnail(target)
    val (program, paneTitle, current, placement, status) = workspacePaneInfo(target, window, state, selected, badges, activity)
    val hasActions = window != null && !preview
    var menuOpen by remember(ready, id) { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    val statusColor = workspaceStatusColor(status.state, status.terminalProgress)
    val alertBorder = status.state == ActivityState.BLOCKED || status.state == ActivityState.ERROR
    val borderColor = when {
        current -> colors.primary
        alertBorder -> statusColor.copy(alpha = 0.65f)
        else -> colors.outline.copy(alpha = 0.62f)
    }
    val headerBg = if (current) colors.primaryContainer.copy(alpha = 0.50f) else colors.surfaceVariant.copy(alpha = 0.62f)
    val hasStatus = (status.state != null && status.state != ActivityState.IDLE) || status.busy

    val directory = target.pane.directory
    val caption = when {
        placement?.minimized == true -> "Minimized"
        program.label.isNotBlank() && !program.label.equals(paneTitle, ignoreCase = true) -> program.label
        else -> null
    }

    Column(
        modifier
            .clip(shape)
            .background(colors.surface)
            .border(if (current) 1.5.dp else 1.dp, borderColor, shape)
            .combinedClickable(
                enabled = !local || ready || preview,
                role = Role.Button,
                onClickLabel = "Open $paneTitle",
                onLongClickLabel = if (hasActions && ready) "Pane actions" else null,
                onLongClick = if (hasActions && ready) { { menuOpen = true } } else null,
                onClick = { onOpen(target) },
            )
            .semantics { this.selected = current },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .background(headerBg)
                .padding(start = 11.dp, end = if (hasActions) 2.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProgramIcon(program, Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text(
                paneTitle,
                Modifier.weight(1f),
                style = SettingsType.paneTitle.copy(
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (placement?.floating == true) {
                ChromeSymbol(
                    if (placement.minimized) ChromeIcon.MINIMIZE else ChromeIcon.FLOAT,
                    Modifier.padding(start = 4.dp).size(14.dp),
                    colors.onSurfaceVariant,
                )
            }
            if (status.unread > 0) {
                Surface(
                    color = colors.errorContainer,
                    contentColor = colors.onErrorContainer,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .padding(start = 5.dp)
                        .semantics { contentDescription = "$paneTitle has ${status.unread} unread updates" },
                ) {
                    Text(
                        status.unread.coerceAtMost(99).toString(),
                        Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        style = SettingsType.section.copy(fontSize = 11.sp, lineHeight = 14.sp),
                    )
                }
            }
            if (window != null && !preview) {
                PaneActions(
                    client = client,
                    state = state,
                    window = window,
                    target = target,
                    title = paneTitle,
                    placement = placement,
                    ready = ready,
                    expanded = menuOpen,
                    onExpandedChange = { menuOpen = it },
                    onReorder = onReorder,
                    onRename = onRename,
                    onDock = onDock,
                    onClose = onClose,
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.42f))
        Box(
            Modifier
                .fillMaxWidth()
                .height(previewHeight)
                .background(Color(LocalTerminalPalette.current.background)),
            contentAlignment = Alignment.Center,
        ) {
            if (current && !client.navigationRequest.pending && (id == state.selectedBlock || preview)) {
                FocusedPreview(client, frame, program, sampling)
            } else {
                Crossfade(
                    targetState = frame != null,
                    animationSpec = tween(180),
                    label = "PaneSnapshotSwap",
                ) { hasFrame ->
                    if (hasFrame && frame != null) PaneSnapshot(frame)
                    else PanePreviewPlaceholder(
                        program = program,
                        minimized = placement?.minimized == true,
                    )
                }
            }
            if (status.progress != null) {
                DeterminateHairlineProgress(
                    progress = status.progress,
                    color = statusColor,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
        if (hasStatus || directory.isNotBlank() || caption != null) {
            HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.34f))
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 32.dp)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hasStatus) {
                    CalmStatusDot(color = statusColor, pulsing = status.busy && status.progress == null, size = 6.dp)
                    val statusText = status.label.ifBlank {
                        if (status.busy) "Working" else status.state?.label.orEmpty()
                    }
                    Text(
                        statusText,
                        style = SettingsType.detail.copy(
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = if (alertBorder || status.state == ActivityState.WORKING) statusColor else colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (directory.isNotBlank()) {
                        Text(
                            "·",
                            style = SettingsType.detail.copy(fontSize = 12.sp, lineHeight = 16.sp),
                            color = colors.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                        Text(
                            directory,
                            Modifier.weight(1f),
                            style = SettingsType.detail.copy(
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                fontFamily = MonoUi,
                            ),
                            color = colors.onSurfaceVariant.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else if (directory.isNotBlank()) {
                    Text(
                        directory,
                        Modifier.weight(1f),
                        style = SettingsType.detail.copy(
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            fontFamily = MonoUi,
                        ),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (caption != null) {
                    Text(
                        caption,
                        Modifier.weight(1f),
                        style = SettingsType.detail.copy(fontSize = 12.sp, lineHeight = 16.sp),
                        color = if (current) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable internal fun PaneActions(
    client: RexConnection,
    state: AppState,
    window: WindowItem,
    target: PaneCatalogTarget,
    title: String,
    placement: PanePlacement?,
    ready: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onReorder: () -> Unit,
    onRename: (TerminalRenameTarget) -> Unit,
    onDock: () -> Unit,
    onClose: (TerminalCloseTarget) -> Unit,
    longPressMenu: Boolean = false,
    anchor: Offset? = null,
) {
    val id = target.pane.block
    val session = target.session.id
    Box {
        if (!longPressMenu) ChromeButton(ChromeIcon.MORE, "Pane actions for $title", enabled = ready) { onExpandedChange(true) }
        RaisedDropdownMenu(expanded, { onExpandedChange(false) }, anchor) {
            if (!longPressMenu) MenuAction("New pane", ChromeIcon.ADD) {
                onExpandedChange(false)
                client.createPane(id)
            }
            MenuAction("Rename pane", ChromeIcon.EDIT) {
                onExpandedChange(false)
                onRename(TerminalRenameTarget(window.id, id, false, target.pane.label))
            }
            if (window.blocks.size > 1) MenuAction("Reorder panes", ChromeIcon.MOVE) {
                onExpandedChange(false)
                onReorder()
            }
            if (placement?.floating == true) {
                if (!placement.minimized && window.blocks.any { it.id == state.selectedBlock }) {
                    MenuAction("Minimize", ChromeIcon.MINIMIZE) {
                        onExpandedChange(false)
                        client.minimizeFloating(session, window.id, placement)
                    }
                }
                if (window.tiledPanes().isNotEmpty()) MenuAction("Dock pane", ChromeIcon.SPLIT) {
                    onExpandedChange(false)
                    onDock()
                }
            } else if (placement != null && window.tiledPanes().size > 1) {
                MenuAction("Float pane", ChromeIcon.FLOAT) {
                    onExpandedChange(false)
                    client.editTerminal(session, window.id, id, "float_pane")
                }
            }
            MenuAction("Close pane", ChromeIcon.CLOSE, destructive = true) {
                onExpandedChange(false)
                onClose(TerminalCloseTarget(session, id, title, false, listOf(id)))
            }
        }
    }
}
