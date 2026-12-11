package io.github.r1x1.concertina

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

internal data class WorkspaceFocusScope(
    val serverId: String = "",
    val endpoint: String = "",
    val sessionId: String = "",
    val tabId: String? = null,
) {
    fun contains(server: ServerProfile) = serverId == server.id && endpoint == server.endpoint
}

@Stable
internal class WorkspaceFocusState(initial: WorkspaceFocusScope) {
    internal var initial by mutableStateOf(initial)
    internal var trail by mutableStateOf(emptyList<WorkspaceFocusScope>())
    val scope: WorkspaceFocusScope get() = trail.lastOrNull() ?: initial
    val canGoBack: Boolean get() = trail.size > 1

    fun openServer(server: ServerProfile) = enter(WorkspaceFocusScope(server.id, server.endpoint))

    fun openSession(target: SessionTarget) {
        val activeTab = initial.tabId.takeIf { initial.contains(target.server) && initial.sessionId == target.session.id }
        enter(WorkspaceFocusScope(target.server.id, target.server.endpoint, target.session.id, activeTab))
    }

    fun selectTab(id: String?) {
        if (scope.tabId != id) trail = trail.dropLast(1) + scope.copy(tabId = id)
    }

    fun showServers() { trail = listOf(WorkspaceFocusScope()) }

    fun showParentServer(server: ServerProfile, showServerList: Boolean) {
        val parent = WorkspaceFocusScope(server.id, server.endpoint)
        val previous = trail.indexOfLast { it == parent }
        trail = when {
            previous >= 0 -> trail.take(previous + 1)
            showServerList -> listOf(WorkspaceFocusScope(), parent)
            else -> listOf(parent)
        }
    }

    fun back() {
        if (canGoBack) trail = trail.dropLast(1)
    }

    fun reset() { trail = emptyList() }

    private fun enter(destination: WorkspaceFocusScope) {
        if (destination != scope) trail = trail.ifEmpty { listOf(initial) } + destination
    }
}

@Composable internal fun rememberWorkspaceFocusState(
    allGroups: List<BrowserServerGroup>,
    server: ServerProfile,
    currentId: String,
    currentTab: String?,
    active: Boolean,
): WorkspaceFocusState {
    val activeSession = allGroups.firstOrNull { it.server.id == server.id && it.server.endpoint == server.endpoint }
        ?.sessions?.firstOrNull { it.target.session.id == currentId }
    val initial = when {
        active && activeSession != null -> WorkspaceFocusScope(server.id, server.endpoint, currentId, currentTab)
        allGroups.size == 1 -> allGroups.single().server.let { WorkspaceFocusScope(it.id, it.endpoint) }
        else -> WorkspaceFocusScope()
    }
    val saver = listSaver<WorkspaceFocusState, String>(
        save = { focus -> focus.trail.flatMap { listOf(it.serverId, it.endpoint, it.sessionId, it.tabId.orEmpty(), if (it.tabId == null) "all" else "tab") } },
        restore = { values -> WorkspaceFocusState(initial).also { focus ->
            focus.trail = values.chunked(5).map { (id, endpoint, session, tab, kind) ->
                WorkspaceFocusScope(id, endpoint, session, tab.takeIf { kind == "tab" })
            }
        } },
    )
    val focus = rememberSaveable(server.id, server.endpoint, currentId, saver = saver) { WorkspaceFocusState(initial) }
    SideEffect { focus.initial = initial }
    return focus
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun WorkspaceFocus(
    focus: WorkspaceFocusState,
    allGroups: List<BrowserServerGroup>,
    model: RexModel,
    client: RexConnection,
    state: AppState,
    windows: List<WindowItem>,
    server: ServerProfile,
    currentId: String,
    selected: String,
    ready: Boolean,
    preview: Boolean,
    visibleToUser: Boolean,
    navigationEnabled: Boolean,
    badges: ActivityBadges,
    activity: Map<String, ActivityRecord>,
    sessionStatus: Map<Pair<String, String>, Map<String, SessionRowStatus>>,
    onSelectSession: (String) -> Boolean,
    onOpen: (PaneCatalogTarget) -> Unit,
    onClose: (TerminalCloseTarget) -> Unit,
    onReorder: (WorkspaceOrderParent) -> Unit,
    serverRow: @Composable (BrowserServerGroup, (() -> Unit)?) -> Unit,
    sources: List<PaneCatalogSource> = model.paneCatalogSources,
    resumeRow: (@Composable () -> Unit)? = null,
) {
    val scope = focus.scope
    val group = allGroups.firstOrNull { scope.contains(it.server) }
    val section = group?.sessions?.firstOrNull { it.target.session.id == scope.sessionId }
    val localServer = group?.let { it.server.id == server.id && it.server.endpoint == server.endpoint } == true
    val current = localServer && section?.target?.session?.id == currentId
    val source = sources.firstOrNull { scope.contains(it.server) }
    val selectedTab = section?.tabs?.firstOrNull { it.id == scope.tabId }
    val selectedWindow = windows.firstOrNull { current && selectedTab?.id == it.id }
    val canCreate = current && ready && !preview
    fun connected(profile: ServerProfile) = if (profile.id == server.id && profile.endpoint == server.endpoint) state.connected || preview
    else model.serverStatuses[profile.id]?.connected ?: sources.any { it.server == profile }
    var rename by remember(server.id, server.endpoint, currentId) { mutableStateOf<TerminalRenameTarget?>(null) }
    var dock by remember(server.id, server.endpoint, currentId) { mutableStateOf<Pair<String, String>?>(null) }
    BackHandler(
        enabled = navigationEnabled && group != null && focus.canGoBack && !WindowInsets.isImeVisible && rename == null && dock == null,
        onBack = focus::back,
    )

    Column(Modifier.fillMaxSize()) {
        if (group != null && (section != null || allGroups.size > 1)) {
            FocusBreadcrumbs(group.server, section?.target?.session, allGroups.size > 1,
                focus::showServers, { focus.showParentServer(group.server, allGroups.size > 1) })
        }
        when {
            group == null -> LazyColumn(
                Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
            ) {
                if (resumeRow != null) item(key = "current-pane") { resumeRow() }
                itemsIndexed(allGroups, key = { _, candidate -> candidate.server.id }) { index, candidate ->
                    val canEnter = candidate.sessions.isNotEmpty() || connected(candidate.server)
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = if (index == 0) 0.dp else 12.dp)) {
                        serverRow(candidate, if (canEnter) ({ focus.openServer(candidate.server) }) else null)
                    }
                }
            }
            section == null -> key(scope.serverId, scope.endpoint) {
                val appearance = if (connected(group.server)) Modifier else DisconnectedSessionAppearance
                LazyColumn(
                    Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "server-status") { serverRow(group, null) }
                    items(group.sessions, key = { it.target.key }) { session ->
                        val target = session.target
                        val isCurrent = localServer && target.session.id == currentId
                        WorkspaceSession(
                            model = model, target = target, current = isCurrent, expanded = false, hasBody = false,
                            preview = preview && isCurrent,
                            status = sessionStatus[group.server.id to group.server.endpoint]?.get(target.session.id) ?: SessionRowStatus(),
                            canCreateTab = isCurrent && ready && !preview, onNewTab = client::createTab,
                            onReorder = if (group.sessions.size > 1) ({ onReorder(WorkspaceOrderParent(target.session.id, group.server)) }) else null,
                            onToggle = { focus.openSession(target) }, onSelect = { onSelectSession(target.key) },
                            modifier = appearance, drillDown = true,
                        )
                    }
                    if (group.sessions.isEmpty() && source?.loading == true) item(key = "loading-sessions") {
                        SkeletonPaneStrip()
                    }
                }
            }
            else -> key(section.target.key, scope.endpoint) {
                if (section.tabs.isNotEmpty()) FocusTabs(
                    tabs = section.tabs, selected = selectedTab?.id, select = focus::selectTab,
                    newTab = if (canCreate) client::createTab else null,
                    actions = if (selectedWindow != null && !preview && selectedTab != null) ({
                        WorkspaceTabActions(selectedWindow, currentId, selectedTab.label.ifBlank { "Panes" }, ready,
                            if (windows.size > 1) ({ onReorder(WorkspaceOrderParent(selectedWindow.id, group.server, currentId)) }) else null,
                            { rename = it }, onClose)
                    }) else null,
                )
                if (section.tabs.isEmpty()) {
                    when {
                        canCreate -> FilledTonalButton(client::createTab, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            ChromeSymbol(ChromeIcon.ADD, Modifier.size(18.dp), LocalContentColor.current)
                            Spacer(Modifier.width(6.dp))
                            Text("New tab")
                        }
                        source?.loading == true -> SkeletonPaneStrip(Modifier.padding(16.dp))
                        else -> FocusEmpty(if (source?.incomplete == true) "Panes unavailable" else "No tabs")
                    }
                } else FocusPaneDeck(
                    tabs = selectedTab?.let(::listOf) ?: section.tabs, current = current, model = model,
                    client = client, state = state, windows = windows, currentId = currentId,
                    selected = selected, ready = ready, preview = preview, visibleToUser = visibleToUser,
                    badges = badges, activity = activity, onOpen = onOpen, onClose = onClose,
                    onReorder = { tab, id -> onReorder(WorkspaceOrderParent(id, group.server, currentId, tab)) },
                    onRename = { rename = it }, onDock = { tab, id -> dock = tab to id },
                )
            }
        }
    }

    rename?.let { target ->
        val window = windows.firstOrNull { it.id == target.window }
        val exists = window != null && (target.tab || window.blocks.any { it.id == target.id })
        TerminalRenameDialog(target, ready && exists, onSave = {
            client.editTerminal(currentId, target.window, target.id, if (target.tab) "rename_tab" else "rename_pane", label = it)
        }, onClose = { rename = null })
    }
    dock?.let { (tab, id) ->
        val window = windows.firstOrNull { it.id == tab }
        DockPaneSheet(window, state.programs, state.titles, ready && window?.layout?.any { it.id == id && it.floating } == true,
            onDock = { anchor, split ->
                window != null && client.editTerminal(currentId, window.id, id, "dock_pane", anchor = anchor, split = split)
            }, onClose = { dock = null })
    }
}

@Composable private fun FocusBreadcrumbs(
    server: ServerProfile,
    session: SessionItem?,
    multiple: Boolean,
    onServers: () -> Unit,
    onServer: () -> Unit,
) {
    val chevron = if (LocalLayoutDirection.current == LayoutDirection.Rtl) ChromeIcon.LEFT else ChromeIcon.RIGHT
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val scroll = rememberScrollState()
    LaunchedEffect(server.id, session?.id) {
        val end = snapshotFlow { scroll.maxValue }.first { it != Int.MAX_VALUE }
        scroll.scrollTo(if (session == null) 0 else end)
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (multiple) {
            FocusCrumb("All servers", onServers)
            ChromeSymbol(chevron, Modifier.size(14.dp), color)
        }
        if (session == null) Text(server.label, Modifier.padding(horizontal = 8.dp).semantics { heading() }, style = SettingsType.paneTitle)
        else {
            FocusCrumb(server.label, onServer)
            ChromeSymbol(chevron, Modifier.size(14.dp), color)
            Text(session.label, Modifier.padding(horizontal = 8.dp).semantics { heading() }, style = SettingsType.paneTitle)
        }
    }
}

@Composable private fun FocusCrumb(label: String, onClick: () -> Unit) {
    TextButton(onClick, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
        Text(label, style = SettingsType.row)
    }
}

@Composable private fun FocusTabs(
    tabs: List<BrowserTabGroup>,
    selected: String?,
    select: (String?) -> Unit,
    newTab: (() -> Unit)?,
    actions: (@Composable () -> Unit)?,
) {
    val selectedIndex = tabs.indexOfFirst { it.id == selected } + 1
    val list = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)
    LaunchedEffect(list, selectedIndex) {
        if (list.layoutInfo.visibleItemsInfo.none { it.index == selectedIndex }) list.scrollToItem(selectedIndex)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        LazyRow(Modifier.weight(1f).selectableGroup().semantics { contentDescription = "Session tabs" }, state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item(key = "all") { FocusTab("All", null, selected == null) { select(null) } }
            items(tabs, key = { "tab/${it.id}" }) { tab ->
                FocusTab(tab.label.ifBlank { "Panes" }, tab.panes.size, selected == tab.id,
                    actions = actions.takeIf { selected == tab.id }) { select(tab.id) }
            }
        }
        if (newTab != null) ChromeButton(ChromeIcon.ADD, "New tab", onClick = newTab)
    }
}

@Composable private fun FocusTab(
    label: String, count: Int?, current: Boolean, actions: (@Composable () -> Unit)? = null, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Row(Modifier.clip(shape).background(if (current) colors.primaryContainer else colors.surfaceContainer)
        .then(if (current) Modifier.border(1.dp, colors.outline, shape) else Modifier),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.widthIn(max = if (actions == null) 220.dp else 172.dp)
            .selectable(current, role = Role.Tab, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, Modifier.weight(1f, fill = false), style = SettingsType.row,
                color = if (current) colors.onPrimaryContainer else colors.onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (count != null) Text(
                count.toString(), Modifier.clip(RoundedCornerShape(6.dp))
                    .background(colors.onSurface.copy(alpha = 0.09f))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
                    .clearAndSetSemantics { contentDescription = if (count == 1) "1 pane" else "$count panes" },
                style = SettingsType.section,
                color = if (current) colors.onPrimaryContainer else colors.onSurfaceVariant,
            )
        }
        actions?.invoke()
    }
}

private data class FocusPane(val tab: BrowserTabGroup, val target: PaneCatalogTarget) {
    val key get() = target.key
}

@Composable private fun FocusPaneDeck(
    tabs: List<BrowserTabGroup>,
    current: Boolean,
    model: RexModel,
    client: RexConnection,
    state: AppState,
    windows: List<WindowItem>,
    currentId: String,
    selected: String,
    ready: Boolean,
    preview: Boolean,
    visibleToUser: Boolean,
    badges: ActivityBadges,
    activity: Map<String, ActivityRecord>,
    onOpen: (PaneCatalogTarget) -> Unit,
    onClose: (TerminalCloseTarget) -> Unit,
    onReorder: (String, String) -> Unit,
    onRename: (TerminalRenameTarget) -> Unit,
    onDock: (String, String) -> Unit,
) {
    val panes = remember(tabs) { tabs.flatMap { tab -> tab.panes.map { FocusPane(tab, it) } } }
    if (panes.isEmpty()) {
        FocusEmpty("No panes")
        return
    }
    val initial = if (current) panes.indexOfFirst { it.target.pane.block == selected }.coerceAtLeast(0) else 0
    val list = key(tabs.map { it.id }) { rememberLazyListState(initialFirstVisibleItemIndex = initial) }
    val byKey by rememberUpdatedState(remember(panes) { panes.associateBy { it.key } })
    val visible = remember(list) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.mapNotNull { byKey[it.key as? String]?.target } }
    }
    val minimized = remember(windows) { windows.flatMap { it.layout }.filter { it.minimized }.mapTo(hashSetOf()) { it.id } }
    val eligible = remember(windows) { windows.flatMap { it.blocks }.mapTo(hashSetOf()) { it.id } }
    LaunchedEffect(client, currentId, selected, minimized, eligible, visible, current, ready, visibleToUser) {
        if (current && ready && visibleToUser) {
            prefetchTrayPreviews(visible.map { shown -> shown.map { it.pane.block } }.distinctUntilChanged(),
                snapshotFlow { client.paneFrames.keys }, selected, minimized, eligible) { client.prefetchPanes(currentId, it) }
        }
    }
    LaunchedEffect(model, visible, current, preview, visibleToUser) {
        if (!current && !preview && visibleToUser) try {
            visible.distinctUntilChangedBy { shown -> shown.map { it.server.endpoint to it.key } }.collectLatest { shown ->
                if (shown.isNotEmpty()) delay(140)
                model.prefetchCatalogThumbnails(shown)
            }
        } finally {
            model.prefetchCatalogThumbnails(emptyList())
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(panes, key = { it.key }) { (tab, target) ->
            val window = windows.firstOrNull { current && it.id == tab.id }
            if (tabs.size > 1 && tab.panes.firstOrNull() == target && tab.label.isNotBlank()) {
                Text(tab.label, Modifier.padding(start = 2.dp, bottom = 4.dp).semantics { heading() },
                    style = SettingsType.section, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            WorkspacePreviewCard(
                target, window, client, state, selected, ready && current, preview && current, badges, activity,
                visibleToUser, model::catalogThumbnail, onOpen, onClose,
                onReorder = { onReorder(tab.id, target.pane.block) }, onRename = onRename,
                onDock = { onDock(tab.id, target.pane.block) }, modifier = Modifier.fillMaxWidth(), previewHeight = 128.dp,
            )
        }
    }
}

@Composable private fun FocusEmpty(label: String) {
    Text(label, Modifier.padding(horizontal = 16.dp, vertical = 12.dp), style = SettingsType.detail,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}
