package io.github.r1x1.concertina

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map

internal val DisconnectedSessionAppearance = Modifier.graphicsLayer(
    alpha = 0.66f,
    colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }),
)

internal fun workspaceHeaderSummary(
    preview: Boolean,
    serverCount: Int,
    sessionCount: Int,
    paneCount: Int,
): String {
    if (preview) return "Offline preview"
    val sessions = if (sessionCount == 1) "1 session" else "$sessionCount sessions"
    val panes = if (paneCount == 1) "1 pane" else "$paneCount panes"
    return when {
        serverCount > 1 -> "$serverCount servers · $sessions"
        sessionCount == 0 -> "No sessions yet"
        paneCount > 0 -> "$sessions · $panes"
        else -> sessions
    }
}

internal fun mergeWorkspaceCatalog(
    server: ServerProfile,
    state: AppState,
    windows: List<WindowItem>,
    currentId: String,
    sessionLabel: String,
    preview: Boolean,
    sources: List<PaneCatalogSource>,
    targets: List<SessionTarget>,
    serverOrder: List<ServerProfile> = emptyList(),
): Pair<List<PaneCatalogSource>, List<SessionTarget>> {
    val currentSession = state.sessions.firstOrNull { it.id == currentId }
        ?: SessionItem(currentId, sessionLabel.ifBlank { if (preview) "Preview" else "Session" })
    val liveServer = sources.firstOrNull { it.server.id == server.id && it.server.endpoint == server.endpoint }
    val authoritative = preview || (currentId.isNotBlank() && currentId == state.selectedSession)
    val local = if (authoritative) PaneCatalog.collect(
        server,
        state.copy(
            windows = windows,
            selectedSession = currentId,
            sessions = listOf(currentSession),
        ),
    ) else null
    // Keep inactive sessions from the catalog. Current windows also carry optimistic pane/tab moves.
    val localSource = PaneCatalogSource(
        server,
        liveServer?.panes.orEmpty().filterNot { authoritative && it.session.id == currentId } + local?.panes.orEmpty(),
        !preview && liveServer?.loading != false,
        liveServer?.incomplete == true,
        liveServer?.tabs.orEmpty().filterNot { authoritative && it.session == currentId } +
            local?.tabs.orEmpty().filter { it.session == currentId },
    )
    // Preserve stable session order for the active server instead of hoisting the current session to the top.
    val localSessions = targets.filter { it.server.id == server.id && it.server.endpoint == server.endpoint }
    val localById = localSessions.associateBy { it.session.id }
    val own = buildList {
        val seen = hashSetOf<String>()
        for (item in state.sessions) {
            if (seen.add(item.id)) add(localById[item.id] ?: SessionTarget(server, item))
        }
        for (target in localSessions) {
            if (seen.add(target.session.id)) add(target)
        }
        if (currentId.isNotBlank() && seen.add(currentId)) {
            add(SessionTarget(server, currentSession))
        }
    }
    // Offline profiles keep their place alongside live catalogs.
    val profiles = (serverOrder + sources.map { it.server } + targets.map { it.server } + server)
        .distinctBy { it.id }
    val sourcesByServer = sources.associateBy { it.server.id }
    val targetsByServer = targets.groupBy { it.server.id }
    val mergedSources = profiles.map { profile ->
        if (profile.id == server.id && profile.endpoint == server.endpoint) localSource
        else sourcesByServer[profile.id]?.takeIf { it.server.endpoint == profile.endpoint }?.copy(server = profile)
            ?: PaneCatalogSource(profile, emptyList(), loading = false, incomplete = false)
    }
    val mergedTargets = profiles.flatMap { profile ->
        if (profile.id == server.id && profile.endpoint == server.endpoint) own
        else targetsByServer[profile.id].orEmpty().filter { it.server.endpoint == profile.endpoint }
    }
    return mergedSources to mergedTargets
}

@Composable internal fun WorkspaceBrowser(
    model: RexModel,
    client: RexConnection,
    state: AppState,
    windows: List<WindowItem>,
    session: String,
    selected: String,
    sessionLabel: String,
    ready: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    onPane: (String) -> Unit,
    onOpenCatalog: (PaneCatalogTarget) -> Boolean,
    onSelectSession: (String) -> Boolean,
    onServers: () -> Unit,
    onPreferences: () -> Unit,
    onForwards: () -> Unit,
    onNewSession: (ServerProfile) -> Unit,
    onClose: (TerminalCloseTarget) -> Unit,
    sources: List<PaneCatalogSource> = model.paneCatalogSources,
    targets: List<SessionTarget> = model.sessionTargets,
    activeServer: ServerProfile = model.activeServer,
    visibleToUser: Boolean = true,
    onReturnToTerminal: (() -> Unit)? = null,
    view: WorkspaceView = model.workspaceView,
    onEditServer: ((String) -> Unit)? = null,
) {
    val preview = state.phase == "preview"
    val server = if (preview && activeServer == ServerProfile.Empty) activeServer.copy(label = "On this device") else activeServer
    val currentId = if (preview) "preview" else session
    val currentKey = sessionKey(server.id, currentId)
    val search = query.isNotBlank()
    val sidebar = view == WorkspaceView.SIDEBAR
    val textOutline = sidebar || (view == WorkspaceView.FOCUS && search)
    val focusView = view == WorkspaceView.FOCUS && !search
    val showPreviews = visibleToUser && !textOutline && !focusView
    val browseList = rememberLazyListState()
    val searchList = rememberLazyListState()
    val list = if (search) searchList else browseList
    var lastQuery by rememberSaveable { mutableStateOf(query) }
    LaunchedEffect(query) {
        if (search && query != lastQuery) searchList.scrollToItem(0)
        lastQuery = query
    }
    var orderParent by remember { mutableStateOf<WorkspaceOrderParent?>(null) }
    var collapsedResults by rememberSaveable(query) { mutableStateOf<List<String>>(emptyList()) }
    var missedPane by remember(query) { mutableStateOf(false) }
    val loading = !preview && sources.any { it.loading }
    val partial = !preview && sources.any { it.incomplete }
    DisposableEffect(model, preview) {
        if (!preview) model.showPaneCatalog(true)
        onDispose { if (!preview) model.showPaneCatalog(false) }
    }

    val catalog = remember(server, state, windows, currentId, sessionLabel, preview, sources, targets, model.servers) {
        mergeWorkspaceCatalog(
            server = server,
            state = state,
            windows = windows,
            currentId = currentId,
            sessionLabel = sessionLabel,
            preview = preview,
            sources = sources,
            targets = targets,
            serverOrder = model.servers,
        )
    }
    val allGroups = remember(catalog) { PaneCatalog.groups(catalog.first, catalog.second, "") }
    val byServer = remember(allGroups) { allGroups.associateBy { it.server.id } }
    val multiple = allGroups.size > 1
    fun branchOpen(key: String) = if (search) key !in collapsedResults else model.workspaceOutline.expanded(key, !multiple)
    fun setOpen(key: String, open: Boolean) {
        if (search) collapsedResults = if (open) collapsedResults - key else collapsedResults + key
        else model.workspaceOutline.setExpanded(key, open)
    }
    val currentTab = remember(allGroups, server, currentId, selected) {
        byServer[server.id]?.sessions?.find { it.target.session.id == currentId }?.tabs
            ?.find { tab -> tab.panes.any { it.pane.block == selected } }
    }
    val currentPane = currentTab?.panes?.find { it.pane.block == selected }
    val groups = remember(catalog, query, allGroups) {
        if (query.isBlank()) allGroups else PaneCatalog.groups(catalog.first, catalog.second, query)
    }
    val sessionStatus = remember(model.activitySources) {
        model.activitySources.filter { it.connected }.associate { source ->
            (source.server.id to source.server.endpoint) to source.items.distinctBy { it.key }.groupBy { it.session }
                .mapValues { (_, records) -> sessionRowStatus(records, source.seen) }
        }
    }
    val serverStatus = remember(model.activitySources) {
        model.activitySources.filter { it.connected }.associate { source ->
            (source.server.id to source.server.endpoint) to sessionRowStatus(source.items.distinctBy { it.key }, source.seen)
        }
    }
    val badges = remember(model.activitySources, server, session, windows) {
        ActivityBadgePolicy.route(model.activitySources, server, session, windows)
    }
    val activity = remember(state.activity, session) {
        state.activity.filter { it.session == session }.groupBy { it.block }
            .mapValues { (_, records) -> records.minBy { it.state.priority } }
    }
    val visibleStrips = remember { mutableStateMapOf<String, WorkspaceStrip>() }
    val minimized = remember(windows) { windows.flatMap { it.layout }.filter { it.minimized }.mapTo(hashSetOf()) { it.id } }
    val eligible = remember(windows) { windows.flatMap { it.blocks }.mapTo(hashSetOf()) { it.id } }
    val visible = remember(list) {
        snapshotFlow {
            val layout = list.layoutInfo
            layout.visibleItemsInfo.flatMap { item ->
                val strip = visibleStrips[item.key as? String]
                if (strip != null && strip.intersects(item.offset, layout.viewportStartOffset, layout.viewportEndOffset)) {
                    strip.panes
                } else emptyList()
            }
        }
    }
    fun isLocal(pane: PaneCatalogTarget) =
        pane.server.id == server.id && pane.server.endpoint == server.endpoint && pane.session.id == currentId
    LaunchedEffect(client, currentKey, selected, ready, eligible, minimized, visible, showPreviews) {
        if (ready && showPreviews) {
            val local = visible.map { panes -> panes.filter(::isLocal).map { it.pane.block } }.distinctUntilChanged()
            prefetchTrayPreviews(local, snapshotFlow { client.paneFrames.keys }, selected, minimized, eligible) {
                client.prefetchPanes(session, it)
            }
        }
    }
    LaunchedEffect(model, currentKey, server.endpoint, visible, preview, showPreviews) {
        if (!preview && showPreviews) try {
            visible.map { panes -> panes.filterNot(::isLocal) }
                .distinctUntilChangedBy { panes -> panes.map { it.server.endpoint to it.key } }
                .collectLatest { panes ->
                    if (panes.isNotEmpty()) delay(140)
                    model.prefetchCatalogThumbnails(panes)
                }
        } finally {
            model.prefetchCatalogThumbnails(emptyList())
        }
    }
    fun refresh() {
        missedPane = false
        model.refreshWorkspace()
    }

    val colors = MaterialTheme.colorScheme
    val totalSessions = remember(allGroups) { allGroups.sumOf { it.sessions.size } }
    val totalPanes = remember(allGroups) {
        allGroups.sumOf { group -> group.sessions.sumOf { section -> section.tabs.sumOf { it.panes.size } } }
    }
    val hasSessionData = totalSessions > 0 || ready || sources.isNotEmpty()
    val subtitle = if (!hasSessionData && !preview) {
        if (allGroups.size == 1) "1 saved server" else "${allGroups.size} saved servers"
    } else workspaceHeaderSummary(
        preview = preview,
        serverCount = allGroups.size,
        sessionCount = totalSessions,
        paneCount = totalPanes,
    )
    var showSearchUpdating by remember { mutableStateOf(false) }
    LaunchedEffect(loading, search) {
        if (loading && search) {
            delay(250)
            showSearchUpdating = true
        } else {
            showSearchUpdating = false
        }
    }
    var menu by remember { mutableStateOf(false) }
    val scrolled by remember(list) { derivedStateOf { list.canScrollBackward } }
    val dividerAlpha by animateFloatAsState(
        targetValue = if (scrolled) 0.55f else 0f,
        animationSpec = tween(160),
        label = "HeaderDivider",
    )

    fun connectionFor(group: BrowserServerGroup): ServerStatus {
        val saved = model.serverStatuses[group.server.id]
        if (group.server.id == server.id && group.server.endpoint == server.endpoint) {
            val info = state.serverInfo.takeUnless { it == RexServerInfo() } ?: saved?.info ?: state.serverInfo
            return ServerStatus(state.phase, state.error, info, state.identity.takeIf { state.connected }.orEmpty())
        }
        return saved
            ?: ServerStatus(if (sources.any { it.server == group.server }) "connected" else "disconnected")
    }
    val serverRow: @Composable (BrowserServerGroup, Boolean, (() -> Unit)?, Boolean, Modifier) -> Unit =
        { group, open, onToggle, drillDown, modifier ->
            val local = group.server.id == server.id && group.server.endpoint == server.endpoint
            val fullGroup = byServer.getValue(group.server.id)
            val connection = connectionFor(group)
            val requested = model.connectionRequested(group.server.id)
            val displayStatus = if (requested && connection.phase in listOf("disconnected", "paused")) {
                connection.copy(phase = "connecting")
            } else connection
            val connected = connection.connected
            val canCreate = if (local) ready && !preview else connected
            val status = serverStatus[group.server.id to group.server.endpoint]
            val working = (local && state.workingBlocks.isNotEmpty()) ||
                fullGroup.sessions.any { section -> section.tabs.any { tab -> tab.panes.any { it.activity == ActivityState.WORKING } } }
            ServerSectionHeader(
                server = group.server, connection = displayStatus,
                waitingForNetwork = model.networkAvailable == false && displayStatus.phase in listOf("connecting", "reconnecting"),
                expanded = open, sessionCount = fullGroup.sessions.size,
                activity = if (connected) status?.label.orEmpty().ifBlank { if (working) "Working" else "" } else "",
                activityState = status?.state ?: ActivityState.WORKING,
                activityProgress = status?.terminalProgress,
                activityPulsing = status?.takeIf { it.label.isNotBlank() }?.let { it.busy && it.progress == null } ?: working,
                onToggle = onToggle,
                onNewSession = if (canCreate) ({ onNewSession(group.server) }) else null,
                onConnect = if (displayStatus.phase in listOf("disconnected", "error")) {
                    { model.connectServer(group.server.id, select = false) }
                } else null,
                onEdit = onEditServer?.takeIf { visibleToUser && group.server.endpoint.isNotBlank() }?.let { edit ->
                    { edit(group.server.id) }
                },
                modifier = modifier,
                flat = textOutline,
                drillDown = drillDown,
            )
        }
    val focus = if (view == WorkspaceView.FOCUS)
        rememberWorkspaceFocusState(allGroups, server, currentId, currentTab?.id, ready || preview) else null

    val resume: (@Composable () -> Unit)? = if (onReturnToTerminal == null && multiple && !search && ready && currentPane != null) ({
        val colors = MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
            .clip(RoundedCornerShape(14.dp)).background(colors.primaryContainer)
            .clickable(role = Role.Button, onClickLabel = "Open current pane") { onPane(selected) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ProgramIcon(currentPane.pane.program, Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text("Current pane · ${currentPane.title}", style = SettingsType.paneTitle.forWorkspaceSidebar(sidebar),
                    color = colors.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(server.label, currentPane.session.label, currentTab.label).filter { it.isNotBlank() }.joinToString(" / "),
                    style = SettingsType.detail.forWorkspaceSidebar(sidebar), color = colors.onPrimaryContainer,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ChromeSymbol(ChromeIcon.RIGHT, Modifier.size(18.dp), colors.onPrimaryContainer)
        }
    }) else null

    val haptics = LocalHapticFeedback.current
    val menuPress = remember(sidebar) { WorkspaceMenuPress() }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = if (onReturnToTerminal == null) 16.dp else 4.dp, end = 8.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onReturnToTerminal != null) {
                val icon = if (LocalLayoutDirection.current == LayoutDirection.Rtl) ChromeIcon.RIGHT else ChromeIcon.LEFT
                ChromeButton(icon, "Return to terminal") { focus?.reset(); onReturnToTerminal() }
            }
            Column(
                Modifier.weight(1f).then(if (sidebar) {
                    Modifier.observeWorkspaceMenuPress(menuPress)
                        .pointerInput(haptics, menuPress) {
                            detectTapGestures(onLongPress = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                menuPress.capture()
                                menu = true
                            })
                        }
                        .semantics(mergeDescendants = true) {
                            onLongClick(label = "Workspace menu") { menuPress.capture(); menu = true; true }
                        }
                } else Modifier),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    "Workspace",
                    style = SettingsType.title.copy(
                        fontSize = 22.sp,
                        lineHeight = 27.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.25).sp,
                    ).forWorkspaceSidebar(sidebar),
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = SettingsType.detail.copy(fontSize = 13.sp, lineHeight = 17.sp, lineBreak = LineBreak.Heading)
                        .forWorkspaceSidebar(sidebar),
                    color = colors.onSurfaceVariant,
                    maxLines = if (sidebar) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (!preview && (ready || sources.isNotEmpty() || loading)) {
                    val canRefresh = !loading && (sources.isNotEmpty() || ready)
                    HeaderActionButton(
                        description = "Refresh workspace",
                        enabled = canRefresh,
                        onClick = ::refresh,
                    ) {
                        CalmRefreshingIcon(
                            refreshing = loading,
                            color = colors.onSurface.copy(alpha = if (canRefresh || loading) 0.84f else 0.32f),
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
                Box {
                    ChromeButton(ChromeIcon.MORE, "Workspace menu") {
                        menuPress.clearAnchor()
                        menu = true
                    }
                    ContextActionMenu(menu, { menu = false }, menuPress.anchor) {
                        MenuAction("Servers", ChromeIcon.SERVER) { menu = false; onServers() }
                        MenuAction("Port forwarding", ChromeIcon.FORWARD) { menu = false; onForwards() }
                        MenuAction(PreferencesPage.INDEX.title, ChromeIcon.SETTINGS) { menu = false; onPreferences() }
                    }
                }
            }
        }
        WorkspaceSearch(
            query = query,
            onQuery = onQuery,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            sidebar = sidebar,
        )
        HorizontalDivider(
            Modifier.alpha(dividerAlpha),
            color = colors.outline.copy(alpha = 0.65f),
        )
        ContentNoticeHost(Modifier.fillMaxWidth(), fullWidth = true)
        InlineNotices {
            FloatingNotice(Unit.takeIf { showSearchUpdating }) {
                NoticeLine("Updating results…", ChromeIcon.SEARCH, busy = true)
            }
            MessageNotice("Some pane details are unavailable.".takeIf { partial }, error = true)
            MessageNotice("That pane is unavailable. Refresh to update the list.".takeIf { missedPane }, error = true) {
                missedPane = false
            }
        }
        if (focusView && focus != null) {
            WorkspaceFocus(
                focus, allGroups, model, client, state, windows, server, currentId, selected, ready, preview,
                visibleToUser, navigationEnabled = visibleToUser && !menu && orderParent == null,
                badges = badges, activity = activity, sessionStatus = sessionStatus, onSelectSession = onSelectSession,
                onOpen = { target ->
                    if (isLocal(target) && target.pane.block in eligible) {
                        focus.reset()
                        onPane(target.pane.block)
                    } else if (onOpenCatalog(target)) focus.reset() else missedPane = true
                },
                onClose = onClose, onReorder = { orderParent = it },
                serverRow = { group, onEnter -> serverRow(group, false, onEnter, true, Modifier) },
                sources = sources, resumeRow = resume,
            )
        } else LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        ) {
            if (resume != null) item(key = "resume-pane") { resume() }
            if (groups.isEmpty() && !loading) {
                item(key = "empty-search") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 28.dp, vertical = 48.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surfaceContainerHigh),
                            contentAlignment = Alignment.Center,
                        ) {
                            ChromeSymbol(ChromeIcon.SEARCH, Modifier.size(21.dp), colors.onSurfaceVariant)
                        }
                        Text(
                            "No matching sessions, tabs or panes",
                            style = SettingsType.paneTitle.forWorkspaceSidebar(sidebar),
                            color = colors.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            "Try searching by server, session, tab, program, or directory.",
                            style = SettingsType.detail.forWorkspaceSidebar(sidebar),
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            for ((groupIndex, group) in groups.withIndex()) {
                val local = group.server.id == server.id && group.server.endpoint == server.endpoint
                val connected = connectionFor(group).connected
                val keys = WorkspaceOutlineKeys(group.server, preview && local)
                val serverKey = keys.server
                val fullGroup = byServer.getValue(group.server.id)
                val open = branchOpen(serverKey)
                item(key = serverKey, contentType = "server") {
                    serverRow(group, open, { setOpen(serverKey, !open) }, false,
                        Modifier.padding(start = if (textOutline) 4.dp else 16.dp, end = if (textOutline) 4.dp else 16.dp,
                            top = if (groupIndex == 0) 0.dp else 12.dp))
                }
                if (!open) continue
                val sessionAppearance = if (connected || (local && preview)) Modifier else DisconnectedSessionAppearance
                for ((sessionIndex, section) in group.sessions.withIndex()) {
                    val target = section.target
                    val current = local && target.session.id == currentId
                    val sectionKey = keys.session(target.session.id)
                    val expanded = branchOpen(sectionKey)
                    val showNewTab = current && section.tabs.isEmpty() && !search && ready
                    val showRemoteEmpty = !current && section.tabs.isEmpty() && !search
                    val hasBody = expanded && (section.tabs.isNotEmpty() || showNewTab || showRemoteEmpty)
                    item(key = "session/${target.key}", contentType = "session") {
                        WorkspaceSession(
                            model = model,
                            target = target,
                            current = current,
                            expanded = expanded,
                            hasBody = hasBody,
                            preview = preview && current,
                            status = sessionStatus[group.server.id to group.server.endpoint]?.get(target.session.id)
                                ?: SessionRowStatus(),
                            canCreateTab = current && ready && !preview && !(expanded && showNewTab),
                            onNewTab = client::createTab,
                            onReorder = if (fullGroup.sessions.size > 1) ({
                                orderParent = WorkspaceOrderParent(target.session.id, group.server)
                            }) else null,
                            onToggle = { setOpen(sectionKey, !expanded) },
                            onSelect = {
                                if (onSelectSession(target.key)) {
                                    setOpen(sectionKey, true)
                                }
                            },
                            sidebar = textOutline,
                            longPressMenus = sidebar,
                            modifier = if (textOutline) sessionAppearance.padding(start = 8.dp, end = 8.dp)
                                else sessionAppearance.workspaceSessionGutter().padding(top = if (sessionIndex == 0) 8.dp else 4.dp),
                        )
                    }
                    if (!expanded) continue
                    if (showNewTab) {
                        item(key = "new-tab/${target.key}") {
                            WorkspaceBranchBody(
                                flat = textOutline,
                                current = current,
                                isLast = true,
                                modifier = sessionAppearance,
                            ) {
                                Box(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                                    FilledTonalButton(
                                        onClick = client::createTab,
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                    ) {
                                        ChromeSymbol(ChromeIcon.ADD, Modifier.size(16.dp), LocalContentColor.current)
                                        Spacer(Modifier.width(6.dp))
                                        Text("New tab", style = SettingsType.detail.copy(fontWeight = FontWeight.Medium)
                                            .forWorkspaceSidebar(sidebar))
                                    }
                                }
                            }
                        }
                    }
                    if (showRemoteEmpty) {
                        item(key = "empty-session/${target.key}") {
                            val source = sources.firstOrNull { it.server == group.server }
                            WorkspaceBranchBody(
                                flat = textOutline,
                                current = current,
                                isLast = true,
                                modifier = sessionAppearance,
                            ) {
                                if (source == null || source.loading) {
                                    SkeletonPaneStrip()
                                } else {
                                    Text(
                                        if (source.incomplete) "Panes unavailable" else "No tabs",
                                        Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                        style = SettingsType.detail.forWorkspaceSidebar(sidebar),
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    for ((tabIndex, tab) in section.tabs.withIndex()) {
                        val tabKey = keys.tab(target.session.id, tab.id)
                        val isFirstTab = tabIndex == 0
                        val isLastTab = tabIndex == section.tabs.lastIndex
                        item(key = tabKey, contentType = "tab") {
                            val window = if (current) windows.firstOrNull { it.id == tab.id } else null
                            WorkspaceBranchBody(
                                flat = textOutline,
                                current = current,
                                isLast = isLastTab,
                                modifier = sessionAppearance,
                            ) {
                                WorkspaceTab(
                                    tab = tab,
                                    window = window,
                                    windows = windows,
                                    client = client,
                                    state = state,
                                    selected = selected,
                                    ready = ready && current,
                                    preview = preview && current,
                                    badges = badges,
                                    activity = activity,
                                    query = query,
                                    sampling = visibleToUser,
                                    catalogThumbnail = model::catalogThumbnail,
                                    onVisible = { strip -> if (strip == null) visibleStrips.remove(tabKey) else visibleStrips[tabKey] = strip },
                                    onOpen = { pane -> if (window != null) onPane(pane.pane.block) else missedPane = !onOpenCatalog(pane) },
                                    onClose = onClose,
                                    onCreatePane = client::createPane,
                                    expanded = branchOpen(tabKey),
                                    onToggle = { setOpen(tabKey, !branchOpen(tabKey)) },
                                    onReorderTabs = { orderParent = WorkspaceOrderParent(tab.id, group.server, target.session.id) },
                                    onReorderPanes = { id -> orderParent = WorkspaceOrderParent(id, group.server, target.session.id, tab.id) },
                                    isFirst = isFirstTab,
                                    sidebar = textOutline,
                                    longPressMenus = sidebar,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    orderParent?.let { parent ->
        WorkspaceOrderSheet(parent, model, client, allGroups, server, currentId, ready && !preview) { orderParent = null }
    }
}

@Composable private fun WorkspaceBranchBody(
    flat: Boolean, current: Boolean, isLast: Boolean, modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (flat) Column(modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp), content = content)
    else SessionBodySegment(current, isLast, modifier, content)
}

@Composable private fun HeaderActionButton(
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable private fun ServerSectionHeader(
    server: ServerProfile,
    connection: ServerStatus,
    waitingForNetwork: Boolean,
    expanded: Boolean,
    sessionCount: Int,
    activity: String,
    activityState: ActivityState,
    activityProgress: TerminalProgress?,
    activityPulsing: Boolean,
    onToggle: (() -> Unit)?,
    onNewSession: (() -> Unit)?,
    onConnect: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    modifier: Modifier = Modifier,
    flat: Boolean = false,
    drillDown: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val browse = onToggle?.takeIf { sessionCount > 0 || drillDown }
    var menuOpen by remember(server.id, server.endpoint, onEdit != null) { mutableStateOf(false) }
    val menuPress = remember(server.id, server.endpoint) { WorkspaceMenuPress() }.takeIf { onEdit != null }
    val haptics = LocalHapticFeedback.current
    val menuLabel = "Server actions for ${server.label}"
    val showMenu = {
        menuPress?.capture()
        menuOpen = true
    }
    val interaction = when {
        browse != null -> Modifier.combinedClickable(
            role = Role.Button,
            onClickLabel = if (drillDown) "Browse server" else if (expanded) "Collapse server" else "Expand server",
            onLongClickLabel = menuLabel.takeIf { onEdit != null },
            onLongClick = showMenu.takeIf { onEdit != null },
            onClick = browse,
        ).semantics { if (!drillDown) stateDescription = if (expanded) "Expanded" else "Collapsed" }
        onEdit != null -> Modifier
            .pointerInput(server.id, server.endpoint) {
                detectTapGestures(onLongPress = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    showMenu()
                })
            }
            .semantics(mergeDescendants = true) { onLongClick(label = menuLabel) { showMenu(); true } }
        else -> Modifier
    }
    val connectionLabel = if (waitingForNetwork) "Waiting for network" else connection.label
    Row(modifier.fillMaxWidth().then(if (flat) Modifier else Modifier.clip(shape).background(colors.surfaceContainerHigh)),
        verticalAlignment = Alignment.CenterVertically) {
        if (onEdit != null) {
            Box(Modifier.align(Alignment.Bottom)) {
                ContextActionMenu(menuOpen, { menuOpen = false }, menuPress?.anchor) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(server.label, Modifier.semantics { heading() }, style = SettingsType.paneTitle)
                        Text(server.endpoint, style = SettingsType.detail.copy(fontFamily = MonoUi),
                            color = colors.onSurfaceVariant)
                        Text(connectionLabel, style = SettingsType.detail, color = colors.onSurfaceVariant)
                        ServerDetails(
                            connection.info, connection.identity,
                            Modifier.fillMaxWidth(), showVersion = true,
                        )
                    }
                    HorizontalDivider(Modifier.padding(horizontal = 12.dp))
                    MenuAction("Edit server", ChromeIcon.EDIT) {
                        menuOpen = false
                        onEdit()
                    }
                }
            }
        }
        Row(Modifier.weight(1f).observeWorkspaceMenuPress(menuPress).then(interaction).semantics { heading() }
            .heightIn(min = 60.dp).padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (browse != null) WorkspaceDisclosure(expanded && !drillDown, colors.onSurfaceVariant)
            else ServerGlyph(server.icon, Modifier.size(16.dp), colors.onSurfaceVariant)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(server.label, Modifier.weight(1f, fill = false),
                        style = SettingsType.paneTitle.copy(fontWeight = FontWeight.SemiBold).forWorkspaceSidebar(flat),
                        maxLines = if (flat) 1 else 2, overflow = TextOverflow.Ellipsis)
                    if (browse != null) ServerGlyph(server.icon, Modifier.size(16.dp), colors.onSurfaceVariant)
                }
                val detail = SettingsType.detail.copy(fontSize = 13.sp, lineHeight = 18.sp).forWorkspaceSidebar(flat)
                val count = if (sessionCount == 1) "1 session" else "$sessionCount sessions"
                val maxLines = if (flat) 1 else Int.MAX_VALUE
                WorkspaceMetadataRow(flat, spacing = 10.dp) {
                    if (connection.phase != "preview") Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        CalmStatusDot(if (connection.connected) workspaceConnectedColor() else colors.onSurfaceVariant, pulsing = false, size = 6.dp)
                        Text(connectionLabel,
                            style = detail, color = colors.onSurfaceVariant, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
                    }
                    if (sessionCount > 0) Text(count, style = detail, color = colors.onSurfaceVariant,
                        maxLines = maxLines, overflow = TextOverflow.Ellipsis)
                    if (activity.isNotBlank()) {
                        val activityColor = workspaceStatusColor(activityState, activityProgress)
                        Row(
                            modifier = if (flat) Modifier.weight(1f, fill = false) else Modifier,
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            if (flat) CalmStatusDot(activityColor, pulsing = activityPulsing, size = 6.dp)
                            Text(activity, style = detail, color = activityColor, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (!connection.connected && sessionCount == 0 && server.endpoint.isNotBlank()) {
                    Text(server.endpoint, style = detail.copy(fontFamily = MonoUi), color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (onConnect != null) {
            TextButton(onClick = onConnect, modifier = Modifier.padding(end = 6.dp).heightIn(min = 48.dp)
                .semantics { contentDescription = "Connect to ${server.label}" }) {
                Text("Connect", style = LocalTextStyle.current.forWorkspaceSidebar(flat))
            }
        } else if (onNewSession != null && sessionCount == 0) {
            TextButton(onClick = onNewSession, modifier = Modifier.padding(end = 6.dp)
                .semantics { contentDescription = "New session on ${server.label}" }) {
                Text("New session", style = LocalTextStyle.current.forWorkspaceSidebar(flat))
            }
        } else if (onNewSession != null) {
            ChromeButton(ChromeIcon.ADD, "New session on ${server.label}", onClick = onNewSession)
        }
    }
}
