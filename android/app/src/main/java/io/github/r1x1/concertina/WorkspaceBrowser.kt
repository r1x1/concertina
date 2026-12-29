package io.github.r1x1.concertina

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.disabled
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

internal val DisconnectedSessionAppearance = Modifier.graphicsLayer(
    alpha = 0.66f,
    colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }),
)

internal fun workspaceHeaderSummary(
    preview: Boolean,
    serverCount: Int,
    sessionCount: Int,
    tabCount: Int,
): String {
    if (preview) return "Offline preview"
    val sessions = if (sessionCount == 1) "1 session" else "$sessionCount sessions"
    return when {
        serverCount > 1 -> "$serverCount servers · $sessions"
        sessionCount == 0 -> "No sessions yet"
        tabCount > 0 -> "$sessions · ${tabCountLabel(tabCount)}"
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
    besideTerminal: Boolean = false,
    onReturnToTerminal: (() -> Unit)? = null,
    onEditServer: ((String) -> Unit)? = null,
    onCreateTab: (WindowsShell?) -> Unit = { client.createTab(shell = it) },
    onCreatePane: (String) -> Unit = { client.createPane(it) },
) {
    val preview = state.phase == "preview"
    val activityMode = model.activityTab && !preview
    val server = if (preview && activeServer == ServerProfile.Empty) activeServer.copy(label = "On this device") else activeServer
    val currentId = if (preview) "preview" else session
    val search = query.isNotBlank()
    val browseList = rememberLazyListState()
    val searchList = rememberLazyListState()
    val list = if (search) searchList else browseList
    var lastQuery by rememberSaveable { mutableStateOf(query) }
    LaunchedEffect(query) {
        if (search && query != lastQuery) searchList.scrollToItem(0)
        lastQuery = query
    }
    var orderParent by remember { mutableStateOf<WorkspaceOrderParent?>(null) }
    var orderFocus by remember { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current
    fun beginReorder(parent: WorkspaceOrderParent, id: String) {
        focusManager.clearFocus()
        orderFocus = parent.rowKey(id)
        orderParent = parent
    }
    fun finishReorder() {
        orderParent = null
        orderFocus = null
    }
    var collapsedResults by rememberSaveable(query) { mutableStateOf<List<String>>(emptyList()) }
    var missedPane by remember(query) { mutableStateOf(false) }
    val loading = if (activityMode) model.activitySources.any { it.loading } else !preview && sources.any { it.loading }
    val partial = !preview && sources.any { it.incomplete }
    DisposableEffect(model, preview, activityMode) {
        if (!preview && !activityMode) model.showPaneCatalog(true)
        onDispose { if (!preview && !activityMode) model.showPaneCatalog(false) }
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
    // Track the unfiltered outline so a search cannot simulate a split or a close.
    var singleTabs by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(allGroups) {
        singleTabs = buildSet {
            for (group in allGroups) {
                val keys = WorkspaceOutlineKeys(group.server, preview && group.server == server)
                for (section in group.sessions) for (tab in section.tabs) {
                    val key = keys.tab(section.target.session.id, tab.id)
                    if (tab.panes.size == 1) add(key)
                    else if (tab.panes.size > 1 && key in singleTabs) {
                        model.workspaceOutline.setExpanded(key, true)
                        if (search) collapsedResults = collapsedResults - key
                    }
                }
            }
        }
    }
    val currentTab = remember(allGroups, server, currentId, selected) {
        byServer[server.id]?.sessions?.find { it.target.session.id == currentId }?.tabs
            ?.find { tab -> tab.panes.any { it.pane.block == selected } }
    }
    val currentPane = currentTab?.panes?.find { it.pane.block == selected }
    val filteredGroups = remember(catalog, query, allGroups) {
        if (query.isBlank()) allGroups else PaneCatalog.groups(catalog.first, catalog.second, query)
    }
    val availableParent = orderParent?.takeIf {
        visibleToUser && !preview && (it.session == null ||
            (ready && it.server.id == server.id && it.server.endpoint == server.endpoint && it.session == currentId))
    }
    val workspaceOrder = remember(availableParent, allGroups) { availableParent?.resolve(allGroups) }
    val order = rememberInlineReorder(list, workspaceOrder?.idsByKey?.keys.orEmpty().toList()) { key, before ->
        val target = workspaceOrder ?: return@rememberInlineReorder false
        val parent = target.parent
        val id = target.idsByKey.getValue(key)
        val beforeId = before?.let(target.idsByKey::getValue)
        when {
            parent.session == null -> model.moveSession(parent.server, id, beforeId)
            client.state.value.selectedSession != parent.session -> false
            parent.tab == null -> client.moveTab(id, beforeId)
            else -> client.movePane(parent.tab, id, beforeId)
        }
    }
    val activeOrder = workspaceOrder?.takeIf { order != null }
    LaunchedEffect(orderParent, activeOrder != null) { if (activeOrder == null) finishReorder() }
    BackHandler(enabled = activeOrder != null) { finishReorder() }
    val groups = if (activeOrder != null && order != null) {
        activeOrder.reveal(filteredGroups, order.drag.displayOrder(order.keys))
    } else filteredGroups
    val connectedActivity = remember(model.activitySources) {
        model.activitySources.filter { it.connected }.associateBy { it.server.id to it.server.endpoint }
    }
    val sessionActivity = remember(connectedActivity) {
        connectedActivity.mapValues { (_, source) -> source.items.distinctBy { it.key }.groupBy { it.session } }
    }
    val serverStatus = remember(connectedActivity) {
        connectedActivity.mapValues { (_, source) ->
            sessionRowStatus(source.items.distinctBy { it.key }, source.seen)
        }
    }
    val badges = remember(model.activitySources, server, session, windows) {
        ActivityBadgePolicy.route(model.activitySources, server, session, windows)
    }
    val activity = remember(state.activity, session) {
        state.activity.filter { it.session == session }.groupBy { it.block }
            .mapValues { (_, records) -> records.minBy { it.state.priority } }
    }
    fun refresh() {
        if (activityMode) {
            model.refreshActivity()
            return
        }
        missedPane = false
        model.refreshWorkspace()
    }

    val colors = MaterialTheme.colorScheme
    val totalSessions = remember(allGroups) { allGroups.sumOf { it.sessions.size } }
    val totalTabs = remember(allGroups) {
        allGroups.sumOf { group -> group.sessions.sumOf { section -> section.tabs.size } }
    }
    val hasSessionData = totalSessions > 0 || ready || sources.isNotEmpty()
    val unread = remember(model.activitySources) {
        model.activitySources.sumOf { source ->
            source.items.distinctBy { it.key }.count { it.notifiable && it.key !in source.seen }
        }
    }
    val subtitle = if (activityMode) {
        val count = model.requests.available.size
        val pending = if (count > 0) "$count ${if (count == 1) "request" else "requests"} · " else ""
        "$pending$unread unread · ${connectedActivity.size} connected"
    } else if (!hasSessionData && !preview) {
        if (allGroups.size == 1) "1 saved server" else "${allGroups.size} saved servers"
    } else workspaceHeaderSummary(
        preview = preview,
        serverCount = allGroups.size,
        sessionCount = totalSessions,
        tabCount = totalTabs,
    )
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
            return ServerStatus(state.phase, state.error, info, state.identity.takeIf { state.connected }.orEmpty(),
                state.retryAtMs, state.uncertainInput != null)
        }
        return saved
            ?: ServerStatus(if (sources.any { it.server == group.server }) "connected" else "disconnected")
    }
    val serverRow: @Composable (BrowserServerGroup, Boolean, () -> Unit, Modifier) -> Unit =
        { group, open, onToggle, modifier ->
            val local = group.server.id == server.id && group.server.endpoint == server.endpoint
            val fullGroup = byServer.getValue(group.server.id)
            val connection = connectionFor(group)
            val requested = model.connectionRequested(group.server.id)
            val displayStatus = if (requested && connection.phase in listOf("disconnected", "paused")) {
                connection.copy(phase = "connecting")
            } else connection
            val connected = connection.connected
            val retry = requested && model.networkAvailable != false &&
                canRetryServer(displayStatus.phase, displayStatus.retryAtMs)
            val canCreate = if (local) ready && !preview else connected
            val status = serverStatus[group.server.id to group.server.endpoint]
            val working = (local && state.workingBlocks.isNotEmpty()) ||
                fullGroup.sessions.any { section -> section.tabs.any { tab -> tab.panes.any { it.activity == ActivityState.WORKING } } }
            ServerSectionHeader(
                server = group.server, connection = displayStatus,
                waitingForNetwork = requested && model.networkAvailable == false && !connected,
                incomplete = !search && partial && sources.any { it.server == group.server && it.incomplete },
                expanded = open, sessionCount = fullGroup.sessions.size,
                activity = if (connected) status?.label.orEmpty().ifBlank { if (working) "Working" else "" } else "",
                activityState = status?.state ?: ActivityState.WORKING,
                activityProgress = status?.terminalProgress,
                activityPulsing = status?.takeIf { it.label.isNotBlank() }?.let { it.busy && it.progress == null } ?: working,
                onToggle = onToggle,
                onNewSession = if (canCreate) ({ onNewSession(group.server) }) else null,
                onConnect = when {
                    retry -> ({ model.retryServer(group.server.id) })
                    !requested && displayStatus.phase in listOf("disconnected", "error") ->
                        ({ model.connectServer(group.server.id, select = false) })
                    else -> null
                },
                onEdit = onEditServer?.takeIf { visibleToUser && group.server.endpoint.isNotBlank() }?.let { edit ->
                    { edit(group.server.id) }
                },
                modifier = modifier,
            )
        }

    val resume: (@Composable () -> Unit)? = if (onReturnToTerminal == null && !besideTerminal && multiple && !search && ready && currentPane != null) ({
        val colors = MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
            .clip(RoundedCornerShape(14.dp)).background(colors.primaryContainer)
            .clickable(role = Role.Button, onClickLabel = "Open current tab") { onPane(selected) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ProgramIcon(currentPane.pane.program, Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text("Current tab · ${currentTab.label}", style = SettingsType.paneTitle.forWorkspaceSidebar(),
                    color = colors.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(server.label, currentPane.session.label, currentPane.title.takeIf { currentTab.panes.size > 1 }).filter { it.isNotBlank() }.joinToString(" / "),
                    style = SettingsType.detail.forWorkspaceSidebar(), color = colors.onPrimaryContainer,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ChromeSymbol(ChromeIcon.RIGHT, Modifier.size(18.dp), colors.onPrimaryContainer)
        }
    }) else null

    val haptics = LocalHapticFeedback.current
    val menuPress = remember { WorkspaceMenuPress() }
    WorkspaceBody { compact, wide ->
        if (!compact || activeOrder != null) Row(
            Modifier
                .fillMaxWidth()
                .padding(start = if (onReturnToTerminal == null) 16.dp else 4.dp, end = 8.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onReturnToTerminal != null) {
                val icon = if (LocalLayoutDirection.current == LayoutDirection.Rtl) ChromeIcon.RIGHT else ChromeIcon.LEFT
                if (activeOrder != null) {
                    ChromeButton(icon, "Finish reordering", onClick = ::finishReorder)
                } else {
                    ChromeButton(icon, "Return to terminal", onClick = onReturnToTerminal)
                }
            }
            Column(
                Modifier.weight(1f).then(if (activeOrder == null) Modifier.observeWorkspaceMenuPress(menuPress)
                    .pointerInput(haptics, menuPress) {
                        detectTapGestures(onLongPress = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            menuPress.capture()
                            menu = true
                        })
                    }
                    .semantics(mergeDescendants = true) {
                        onLongClick(label = "Workspace menu") { menuPress.capture(); menu = true; true }
                    } else Modifier),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    activeOrder?.title ?: "Workspace",
                    style = SettingsType.title.copy(
                        fontSize = 22.sp,
                        lineHeight = 27.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.25).sp,
                    ).forWorkspaceSidebar(),
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    activeOrder?.context ?: subtitle,
                    style = SettingsType.detail.copy(fontSize = 13.sp, lineHeight = 17.sp, lineBreak = LineBreak.Heading)
                        .forWorkspaceSidebar(),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (activeOrder != null) TextButton(onClick = ::finishReorder) {
                Text("Done", style = SettingsType.row.forWorkspaceSidebar())
            } else Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (!preview && (ready || sources.isNotEmpty() || loading || activityMode)) {
                    val canRefresh = !loading && if (activityMode) connectedActivity.isNotEmpty() else sources.isNotEmpty() || ready
                    HeaderActionButton(
                        description = if (activityMode) "Refresh activity" else "Refresh workspace",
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
        WorkspaceSearchBar(
            activityMode, unread, query, onQuery,
            enabled = activeOrder == null, showTabs = !preview && activeOrder == null && !compact,
            wide = wide,
        ) { mode ->
            if (mode != activityMode) {
                focusManager.clearFocus()
                onQuery("")
                model.selectActivityTab(mode)
            }
        }
        HorizontalDivider(
            Modifier.alpha(dividerAlpha),
            color = colors.outline.copy(alpha = 0.65f),
        )
        // A partial swipe composes the drawer before the terminal loses focus.
        if (visibleToUser && !besideTerminal) ContentNoticeHost(Modifier.fillMaxWidth(), fullWidth = true)
        if (activityMode) {
            ActivityList(model.activitySources, query, onServers, compact, model.requests) { profile, report ->
                focusManager.clearFocus()
                onQuery("")
                model.openAlert(AlertDestination(profile, report))
            }
            return@WorkspaceBody
        }
        InlineNotices {
            model.sessionActionError?.let { notice ->
                MessageNotice(notice.title, detail = notice.detail, tone = notice.tone, active = visibleToUser) {
                    if (model.sessionActionError == notice) model.sessionActionError = null
                }
            }
            MessageNotice("Results may be incomplete.".takeIf { search && partial }, tone = NoticeTone.WARNING)
            MessageNotice("That terminal is unavailable.".takeIf { missedPane }, error = true,
                actionLabel = "Refresh".takeUnless { loading }, onAction = ::refresh) {
                missedPane = false
            }
            MessageNotice("The list changed. Try moving the item again.".takeIf { order?.failed == true }, error = true)
        }
        val outline = buildList {
            fun item(key: String, contentType: String? = null, content: @Composable LazyItemScope.() -> Unit) {
                add(WorkspaceOutlineItem(key, contentType, content))
            }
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
                            "No matches",
                            style = SettingsType.paneTitle.forWorkspaceSidebar(),
                            color = colors.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            "Try searching by server, session, tab, program, or directory.",
                            style = SettingsType.detail.forWorkspaceSidebar(),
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
                val orderedParent = activeOrder?.parent?.takeIf {
                    it.server.id == group.server.id && it.server.endpoint == group.server.endpoint
                }
                val serverKey = keys.server
                val fullGroup = byServer.getValue(group.server.id)
                val serverIdentity = group.server.id to group.server.endpoint
                val seen = connectedActivity[serverIdentity]?.seen.orEmpty()
                val open = orderedParent != null || branchOpen(serverKey)
                item(key = serverKey, contentType = "server") {
                    serverRow(group, open, {
                        if (orderedParent != null) finishReorder()
                        setOpen(serverKey, !open)
                    },
                        Modifier.padding(start = 4.dp, end = WorkspaceOutlineEndPadding,
                            top = if (groupIndex == 0) 0.dp else 12.dp))
                }
                val locked = (!connected && !preview && model.connectionRequested(group.server.id)) ||
                    (local && (client.openingSession || state.restoringStream))
                if (locked && !search) {
                    val label = when {
                        local && client.openingSession -> "Shell"
                        local -> sessionLabel.ifBlank { client.rememberedLabel }
                        else -> ""
                    }
                    if (label.isNotBlank()) item(key = "$serverKey:locked") { LockedSession(label) }
                    if (connectionFor(group).phase == "error" && model.networkAvailable != false) {
                        item(key = "$serverKey:failure") {
                            Column(Modifier.padding(horizontal = 20.dp)) {
                                Text(connectionFor(group).error, style = SettingsType.detail)
                                LocalNetworkPermissionAction(onGranted = { model.retryServer(group.server.id) })
                            }
                        }
                    }
                }
                if (local && client.endedSession != null && !search && !locked) {
                    item(key = "$serverKey:ended") {
                        Text("${client.endedSession.orEmpty().ifBlank { "Session" }} has ended.",
                            Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = SettingsType.detail)
                    }
                }
                if (!open || locked) continue
                val sessionAppearance = if (connected || (local && preview)) Modifier else DisconnectedSessionAppearance
                for (section in group.sessions) {
                    val target = section.target
                    val records = sessionActivity[serverIdentity]?.get(target.session.id).orEmpty()
                    val current = local && target.session.id == currentId
                    val sectionKey = keys.session(target.session.id)
                    val reorderSessions = orderedParent != null && orderedParent.session == null
                    val orderedSection = orderedParent?.takeIf { it.session == target.session.id }
                    val expanded = !reorderSessions && (orderedSection != null || branchOpen(sectionKey))
                    val showNewTab = current && section.tabs.isEmpty() && !search && ready
                    val showRemoteEmpty = !current && section.tabs.isEmpty() && !search
                    item(key = sectionKey, contentType = "session") {
                        InlineReorderRow(order, sectionKey, target.session.label) {
                            WorkspaceSession(
                                model = model,
                                target = target,
                                current = current,
                                expanded = expanded,
                                preview = preview && current,
                                status = sessionRowStatus(records, seen),
                                canCreateTab = current && ready && !preview && !(expanded && showNewTab),
                                onNewTab = onCreateTab,
                                defaultShell = state.newTabWindowsShell(server),
                                onReorder = if (activeOrder == null && fullGroup.sessions.size > 1) ({
                                    beginReorder(WorkspaceOrderParent(group.server), target.session.id)
                                }) else null,
                                onToggle = {
                                    if (orderedSection != null) finishReorder()
                                    setOpen(sectionKey, !expanded)
                                },
                                onSelect = {
                                    if (onSelectSession(target.key)) {
                                        setOpen(sectionKey, true)
                                    }
                                },
                                modifier = sessionAppearance.padding(start = 8.dp, end = WorkspaceOutlineEndPadding),
                                reordering = reorderSessions,
                            )
                        }
                    }
                    if (!expanded) continue
                    if (showNewTab) {
                        item(key = "new-tab/${target.key}") {
                            WorkspaceBranchBody(sessionAppearance) {
                                Box(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                                    NewTabMenu(state.newTabWindowsShell(server), onCreateTab) { click, hold ->
                                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                                            Row(Modifier.combinedClickable(role = Role.Button, onClick = click,
                                                onLongClick = hold, onLongClickLabel = hold?.let { "Choose shell" })
                                                .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically) {
                                                ChromeSymbol(ChromeIcon.ADD, Modifier.size(16.dp), LocalContentColor.current)
                                                Spacer(Modifier.width(6.dp))
                                                Text("New tab", style = SettingsType.detail.copy(fontWeight = FontWeight.Medium)
                                                    .forWorkspaceSidebar())
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (showRemoteEmpty) {
                        item(key = "empty-session/${target.key}") {
                            val source = sources.firstOrNull { it.server == group.server }
                            WorkspaceBranchBody(sessionAppearance) {
                                val message = when {
                                    source == null || source.loading -> "Loading tabs…"
                                    source.incomplete -> "Tabs unavailable"
                                    else -> "No tabs"
                                }
                                Text(message, Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    style = SettingsType.detail.forWorkspaceSidebar(), color = colors.onSurfaceVariant)
                            }
                        }
                    }
                    val fullTabs = fullGroup.sessions.first { it.target.session.id == target.session.id }.tabs.associateBy { it.id }
                    val activityByPane = records.groupBy { it.block }
                    for (tab in section.tabs) {
                        val tabKey = keys.tab(target.session.id, tab.id)
                        val reorderTabs = orderedSection != null && orderedSection.tab == null
                        val reorderPanes = orderedSection?.tab == tab.id
                        val window = if (current) windows.firstOrNull { it.id == tab.id } else null
                        val fullTab = fullTabs.getValue(tab.id)
                        item(key = tabKey, contentType = "tab") {
                            InlineReorderRow(order, tabKey, tab.label) {
                                WorkspaceBranchBody(sessionAppearance) {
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
                                        status = if (connected) tabRowStatus(fullTab, activityByPane, seen, state.takeIf { window != null })
                                            else SessionRowStatus(),
                                        onOpen = { pane ->
                                            if (window != null) onPane(pane.pane.block)
                                            else missedPane = !onOpenCatalog(pane)
                                        },
                                        onClose = onClose,
                                        onCreatePane = onCreatePane,
                                        expanded = !reorderTabs && (reorderPanes || branchOpen(tabKey)),
                                        onToggle = {
                                            if (reorderPanes) finishReorder()
                                            setOpen(tabKey, !reorderPanes && !branchOpen(tabKey))
                                        },
                                        onReorderTabs = {
                                            beginReorder(WorkspaceOrderParent(group.server, target.session.id), tab.id)
                                        },
                                        onReorderPanes = { id ->
                                            beginReorder(WorkspaceOrderParent(group.server, target.session.id, tab.id), id)
                                        },
                                        fullTab = fullTab,
                                        remembered = model.rememberedPane(group.server, target.session.id, tab.id),
                                        reordering = reorderTabs,
                                        separatePanes = reorderPanes,
                                        remote = if (window == null && !current && !preview) model.sessionTabActions(target) else null,
                                    )
                                }
                            }
                        }
                        if (reorderPanes) {
                            for (pane in tab.panes) {
                                val paneKey = keys.pane(target.session.id, tab.id, pane.pane.block)
                                item(key = paneKey, contentType = "pane") {
                                    InlineReorderRow(order, paneKey, pane.title) {
                                        WorkspaceBranchBody(sessionAppearance) {
                                            WorkspaceReorderPane(pane, window, state, selected, badges, activity)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        LaunchedEffect(orderFocus, list) {
            val focus = orderFocus ?: return@LaunchedEffect
            val index = outline.indexOfFirst { it.key == focus }
            if (index < 0) return@LaunchedEffect
            withFrameNanos { }
            val layout = list.layoutInfo
            if (layout.visibleItemsInfo.none {
                    it.key == focus && it.index == index &&
                        it.offset >= layout.viewportStartOffset && it.offset + it.size <= layout.viewportEndOffset
                }) list.scrollToItem(index)
        }
        LazyColumn(
            Modifier.fillMaxSize().inlineReorderGestures(order),
            state = list,
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        ) {
            items(outline, key = { it.key }, contentType = { it.contentType }) { row ->
                // Keep the reorder handle's own translation in charge while dragging.
                if (activeOrder != null) row.content(this)
                else Box(Modifier.animateItem(
                    fadeInSpec = tween(FeedbackMillis),
                    placementSpec = tween(FeedbackMillis),
                    fadeOutSpec = tween(DismissMillis),
                )) { row.content(this@items) }
            }
        }
    }
}

// Keep the search field mounted as the keyboard opens. In a short window
// the header and filters would otherwise consume the entire list viewport.
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun WorkspaceBody(content: @Composable ColumnScope.(compact: Boolean, wide: Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 250.dp && WindowInsets.isImeVisible
        val wide = maxWidth >= 600.dp
        Column(Modifier.fillMaxSize()) { content(compact, wide) }
    }
}

@Composable internal fun WorkspaceSearchBar(
    activity: Boolean, unread: Int, query: String, onQuery: (String) -> Unit,
    enabled: Boolean, showTabs: Boolean, wide: Boolean, select: (Boolean) -> Unit,
) {
    if (showTabs && !wide) WorkspaceTabs(activity, unread, select = select)
    Row(Modifier.fillMaxWidth(),verticalAlignment = Alignment.CenterVertically) {
        if (showTabs && wide) WorkspaceTabs(activity, unread, Modifier.weight(1f), select)
        WorkspaceSearch(query, onQuery,
            modifier = Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 6.dp),
            enabled = enabled,
            placeholder = if (activity) "Search activity" else "Search workspace",
        )
    }
}

private data class WorkspaceOutlineItem(
    val key: String,
    val contentType: String?,
    val content: @Composable LazyItemScope.() -> Unit,
)

private val WorkspaceOutlineEndPadding = 8.dp

@Composable private fun WorkspaceBranchBody(
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(start = 12.dp, end = WorkspaceOutlineEndPadding), content = content)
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

@Composable private fun LockedSession(label: String) {
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics(mergeDescendants = true) { disabled() }
        .padding(horizontal = 28.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(painterResource(R.drawable.lucide_terminal), null, Modifier.size(18.dp), tint)
        Text(label, Modifier.weight(1f), color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(painterResource(R.drawable.lucide_lock_keyhole), "Input paused", Modifier.size(16.dp), tint)
    }
}

@Composable internal fun ServerSectionHeader(
    server: ServerProfile,
    connection: ServerStatus,
    waitingForNetwork: Boolean,
    incomplete: Boolean,
    expanded: Boolean,
    sessionCount: Int,
    activity: String,
    activityState: ActivityState,
    activityProgress: TerminalProgress?,
    activityPulsing: Boolean,
    onToggle: () -> Unit,
    onNewSession: (() -> Unit)?,
    onConnect: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val browse = onToggle.takeIf { sessionCount > 0 }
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
            onClickLabel = if (expanded) "Collapse server" else "Expand server",
            onLongClickLabel = menuLabel.takeIf { onEdit != null },
            onLongClick = showMenu.takeIf { onEdit != null },
            onClick = browse,
        ).semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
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
    val connectionLabel = when {
        !server.enabled -> "Disabled"
        waitingForNetwork -> "Waiting for network"
        else -> connection.label
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onEdit != null) {
            Box(Modifier.align(Alignment.Bottom)) {
                ContextActionMenu(menuOpen, { menuOpen = false }, menuPress?.anchor, maxWidth = 384.dp) {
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
            if (browse != null) WorkspaceDisclosure(expanded, colors.onSurfaceVariant)
            else ServerGlyph(server.icon, Modifier.size(16.dp), colors.onSurfaceVariant)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(server.label, Modifier.weight(1f, fill = false),
                        style = SettingsType.paneTitle.copy(fontWeight = FontWeight.SemiBold).forWorkspaceSidebar(),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (browse != null) ServerGlyph(server.icon, Modifier.size(16.dp), colors.onSurfaceVariant)
                }
                val detail = SettingsType.detail.copy(fontSize = 13.sp, lineHeight = 18.sp).forWorkspaceSidebar()
                val count = if (sessionCount == 1) "1 session" else "$sessionCount sessions"
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (connection.phase != "preview") Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (!waitingForNetwork && connection.phase in listOf("connecting", "reconnecting") && connection.retryAtMs == 0L) {
                            OperationSpinner(color = colors.primary, size = 12.dp, indeterminateSemantics = true)
                        } else CalmStatusDot(if (connection.connected) workspaceConnectedColor() else colors.onSurfaceVariant, pulsing = false, size = 6.dp)
                        Text(connectionLabel,
                            style = detail, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (sessionCount > 0) Text(count, style = detail, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (activity.isNotBlank()) {
                        val activityColor = workspaceStatusColor(activityState, activityProgress)
                        Row(
                            modifier = Modifier.weight(1f, fill = false),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            CalmStatusDot(activityColor, pulsing = activityPulsing, size = 6.dp)
                            Text(activity, style = detail, color = activityColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (incomplete) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        ChromeSymbol(ChromeIcon.INFO, Modifier.size(14.dp), noticeToneColor(NoticeTone.WARNING))
                        Text("Details incomplete", style = detail, color = colors.onSurfaceVariant)
                    }
                }
                if (!connection.connected && sessionCount == 0 && server.endpoint.isNotBlank()) {
                    Text(server.endpoint, style = detail.copy(fontFamily = MonoUi), color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (!server.enabled) {
            if (onEdit != null) ChromeButton(ChromeIcon.EDIT, "Edit server ${server.label}", onClick = onEdit)
        } else if (onConnect != null) {
            val label = when {
                connection.phase == "disconnected" -> "Connect"
                connection.uncertainInput -> "Reconnect"
                else -> "Retry now"
            }
            TextButton(onClick = onConnect, modifier = Modifier.padding(end = 6.dp).heightIn(min = 48.dp)
                .semantics { contentDescription = if (label == "Connect") "Connect to ${server.label}" else "$label · ${server.label}" }) {
                Text(label, style = LocalTextStyle.current.forWorkspaceSidebar())
            }
        } else if (onNewSession != null && sessionCount == 0) {
            TextButton(onClick = onNewSession, modifier = Modifier.padding(end = 6.dp)
                .semantics { contentDescription = "New session on ${server.label}" }) {
                Text("New session", style = LocalTextStyle.current.forWorkspaceSidebar())
            }
        } else if (onNewSession != null) {
            ChromeButton(ChromeIcon.ADD, "New session on ${server.label}", onClick = onNewSession)
        }
    }
}
