package io.github.r1x1.concertina

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map

private val DisconnectedSessionAppearance = Modifier.graphicsLayer(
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
    onEditServer: (String) -> Unit,
    onNewSession: (ServerProfile) -> Unit,
    onMenu: () -> Unit,
    onClose: (TerminalCloseTarget) -> Unit,
    sources: List<PaneCatalogSource> = model.paneCatalogSources,
    targets: List<SessionTarget> = model.sessionTargets,
    activeServer: ServerProfile = model.activeServer,
    visibleToUser: Boolean = true,
) {
    val preview = state.phase == "preview"
    val server = if (preview && activeServer == ServerProfile.Empty) activeServer.copy(label = "On this device") else activeServer
    val currentId = if (preview) "preview" else session
    val currentKey = sessionKey(server.id, currentId)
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
    LaunchedEffect(client, currentKey, selected, ready, eligible, minimized, visible, visibleToUser) {
        if (ready && visibleToUser) {
            val local = visible.map { panes -> panes.filter(::isLocal).map { it.pane.block } }.distinctUntilChanged()
            prefetchTrayPreviews(local, snapshotFlow { client.paneFrames.keys }, selected, minimized, eligible) {
                client.prefetchPanes(session, it)
            }
        }
    }
    LaunchedEffect(model, currentKey, server.endpoint, visible, preview, visibleToUser) {
        if (!preview && visibleToUser) try {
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
    val subtitle = workspaceHeaderSummary(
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
    val scrolled by remember(list) { derivedStateOf { list.canScrollBackward } }
    val dividerAlpha by animateFloatAsState(
        targetValue = if (scrolled) 0.55f else 0f,
        animationSpec = tween(160),
        label = "HeaderDivider",
    )

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    "Workspace",
                    style = SettingsType.title.copy(
                        fontSize = 22.sp,
                        lineHeight = 27.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.25).sp,
                    ),
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = SettingsType.detail.copy(fontSize = 13.sp, lineHeight = 17.sp, lineBreak = LineBreak.Heading),
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                HeaderActionButton(
                    description = "Manage servers",
                    onClick = onServers,
                ) {
                    ChromeSymbol(ChromeIcon.SERVER, Modifier.size(19.dp), colors.onSurface.copy(alpha = 0.84f))
                }
                if (!preview) {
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
                HeaderActionButton(
                    description = "Workspace menu",
                    onClick = onMenu,
                ) {
                    ChromeSymbol(ChromeIcon.MORE, Modifier.size(19.dp), colors.onSurface.copy(alpha = 0.84f))
                }
            }
        }
        WorkspaceSearch(
            query = query,
            onQuery = onQuery,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
        )
        HorizontalDivider(
            Modifier.alpha(dividerAlpha),
            color = colors.outline.copy(alpha = 0.65f),
        )
        FloatingNotice(Unit.takeIf { showSearchUpdating }) {
            NoticeLine("Updating results…", ChromeIcon.SEARCH, busy = true)
        }
        MessageNotice("Some pane details are unavailable.".takeIf { partial }, error = true)
        MessageNotice("That pane is unavailable. Refresh to update the list.".takeIf { missedPane }, error = true) {
            missedPane = false
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        ) {
            if (multiple && !search && ready && currentPane != null) item(key = "resume-pane") {
                val colors = MaterialTheme.colorScheme
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                    .clip(RoundedCornerShape(14.dp)).background(colors.primaryContainer)
                    .clickable(role = Role.Button, onClickLabel = "Open current pane") { onPane(selected) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ProgramIcon(currentPane.pane.program, Modifier.size(20.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Current pane · ${currentPane.title}", style = SettingsType.paneTitle,
                            color = colors.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOf(server.label, currentPane.session.label, currentTab.label).filter { it.isNotBlank() }.joinToString(" / "),
                            style = SettingsType.detail, color = colors.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    ChromeSymbol(ChromeIcon.RIGHT, Modifier.size(18.dp), colors.onPrimaryContainer)
                }
            }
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
                            style = SettingsType.paneTitle,
                            color = colors.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            "Try searching by server, session, tab, program, or directory.",
                            style = SettingsType.detail,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        if (search) {
                            Spacer(Modifier.height(2.dp))
                            FilledTonalButton(
                                onClick = { onQuery("") },
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Clear filter", style = SettingsType.detail.copy(fontWeight = FontWeight.Medium))
                            }
                        }
                    }
                }
            }
            for ((groupIndex, group) in groups.withIndex()) {
                val local = group.server.id == server.id && group.server.endpoint == server.endpoint
                val connected = if (local) state.connected else model.serverStatuses[group.server.id]?.connected
                    ?: sources.any { it.server.id == group.server.id && it.server.endpoint == group.server.endpoint }
                val canCreate = if (local) ready && !preview else connected
                val keys = WorkspaceOutlineKeys(group.server, preview && local)
                val serverKey = keys.server
                val fullGroup = byServer.getValue(group.server.id)
                val open = branchOpen(serverKey)
                item(key = serverKey, contentType = "server") {
                    val status = serverStatus[group.server.id to group.server.endpoint]
                    val working = (local && state.workingBlocks.isNotEmpty()) ||
                        fullGroup.sessions.any { section -> section.tabs.any { tab -> tab.panes.any { it.activity == ActivityState.WORKING } } }
                    ServerSectionHeader(
                        server = group.server, connected = connected, preview = preview && local,
                        expanded = open, sessionCount = fullGroup.sessions.size,
                        activity = if (connected) status?.label.orEmpty().ifBlank { if (working) "Working" else "" } else "",
                        activityState = status?.state ?: ActivityState.WORKING,
                        onToggle = { setOpen(serverKey, !open) },
                        onNewSession = if (canCreate) ({ onNewSession(group.server) }) else null,
                        onEdit = if (model.servers.any { it.id == group.server.id }) ({ onEditServer(group.server.id) }) else null,
                        onManage = onServers,
                        onReorder = if (model.servers.size > 1) ({ orderParent = WorkspaceOrderParent(group.server.id) }) else null,
                        modifier = workspaceItemMotion(search).padding(
                            start = 16.dp, end = 16.dp, top = if (groupIndex == 0) 0.dp else 16.dp,
                        ),
                    )
                }
                if (!open) continue
                if (group.sessions.isEmpty()) item(key = "empty/${group.server.id}") {
                    if (connected && (!local || !state.creating)) {
                        EmptySessionContent(
                            group.server.label,
                            canCreate,
                            { onNewSession(group.server) },
                            Modifier.fillMaxWidth().workspaceSessionGutter().padding(top = 8.dp),
                        )
                    } else if (!local) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .workspaceSessionGutter().padding(top = 8.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.surfaceContainer.copy(alpha = 0.65f))
                                .border(1.dp, colors.outline.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                        ) {
                            TextButton(onClick = { model.connectServer(group.server.id, select = false) }) { Text("Connect to load sessions") }
                        }
                    } else if (!ready && !loading && !preview) {
                        Box(Modifier.workspaceSessionGutter().padding(top = 8.dp)) {
                            FilledTonalButton(onClick = onServers, shape = RoundedCornerShape(12.dp)) {
                                Text("Servers")
                            }
                        }
                    }
                }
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
                            canCreateTab = current && ready && !preview,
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
                            modifier = workspaceItemMotion(search).then(sessionAppearance)
                                .workspaceSessionGutter().padding(top = if (sessionIndex == 0) 8.dp else 4.dp),
                        )
                    }
                    if (!expanded) continue
                    if (showNewTab) {
                        item(key = "new-tab/${target.key}") {
                            SessionBodySegment(
                                current = current,
                                isLast = true,
                                modifier = workspaceItemMotion(search).then(sessionAppearance),
                            ) {
                                Box(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                                    FilledTonalButton(
                                        onClick = client::createTab,
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                                    ) {
                                        ChromeSymbol(ChromeIcon.ADD, Modifier.size(16.dp), LocalContentColor.current)
                                        Spacer(Modifier.width(6.dp))
                                        Text("New tab", style = SettingsType.detail.copy(fontWeight = FontWeight.Medium))
                                    }
                                }
                            }
                        }
                    }
                    if (showRemoteEmpty) {
                        item(key = "empty-session/${target.key}") {
                            val source = sources.firstOrNull { it.server == group.server }
                            SessionBodySegment(
                                current = current,
                                isLast = true,
                                modifier = workspaceItemMotion(search).then(sessionAppearance),
                            ) {
                                if (source == null || source.loading) {
                                    SkeletonPaneStrip()
                                } else {
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text(
                                            if (source.incomplete) "Panes unavailable" else "No tabs",
                                            Modifier.weight(1f),
                                            style = SettingsType.detail,
                                            color = colors.onSurfaceVariant,
                                        )
                                        TextButton(
                                            onClick = {
                                                if (onSelectSession(target.key)) {
                                                    setOpen(sectionKey, true)
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                        ) {
                                            Text("Open session", style = SettingsType.detail.copy(fontWeight = FontWeight.Medium))
                                        }
                                    }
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
                            SessionBodySegment(
                                current = current,
                                isLast = isLastTab,
                                modifier = workspaceItemMotion(search).then(sessionAppearance),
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
                                    expanded = branchOpen(tabKey),
                                    onToggle = { setOpen(tabKey, !branchOpen(tabKey)) },
                                    onReorderTabs = { orderParent = WorkspaceOrderParent(tab.id, group.server, target.session.id) },
                                    onReorderPanes = { id -> orderParent = WorkspaceOrderParent(id, group.server, target.session.id, tab.id) },
                                    isFirst = isFirstTab,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ServerSectionHeader(
    server: ServerProfile,
    connected: Boolean,
    preview: Boolean,
    expanded: Boolean,
    sessionCount: Int,
    activity: String,
    activityState: ActivityState,
    onToggle: () -> Unit,
    onNewSession: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    onManage: () -> Unit,
    onReorder: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    var menu by remember { mutableStateOf(false) }
    val angle by animateFloatAsState(if (expanded) 90f else 0f, tween(NavigationMillis), label = "Server disclosure")
    Row(modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(role = Role.Button,
            onClickLabel = if (expanded) "Collapse server" else "Expand server", onClick = onToggle)
            .semantics { heading(); stateDescription = if (expanded) "Expanded" else "Collapsed" }
            .heightIn(min = 60.dp).padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChromeSymbol(ChromeIcon.RIGHT, Modifier.size(16.dp).rotate(angle), colors.onSurfaceVariant)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(server.label, Modifier.weight(1f, fill = false),
                        style = SettingsType.paneTitle.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    ServerGlyph(server.icon, Modifier.size(16.dp), colors.onSurfaceVariant)
                }
                val detail = SettingsType.detail.copy(fontSize = 13.sp, lineHeight = 18.sp)
                val connection = if (connected) "Connected" else if (preview) "Preview" else "Offline"
                val count = if (sessionCount == 1) "1 session" else "$sessionCount sessions"
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        CalmStatusDot(if (connected) workspaceConnectedColor() else colors.onSurfaceVariant, pulsing = false, size = 6.dp)
                        Text(connection, style = detail, color = colors.onSurfaceVariant)
                    }
                    if (sessionCount > 0 || connected) Text(count, style = detail, color = colors.onSurfaceVariant)
                    if (activity.isNotBlank()) Text(activity, style = detail, color = workspaceStatusColor(activityState))
                }
            }
        }
        if (expanded && sessionCount > 0 && onNewSession != null) {
            ChromeButton(ChromeIcon.ADD, "New session on ${server.label}", onClick = onNewSession)
        }
        Box {
            ChromeButton(ChromeIcon.MORE, "Server actions for ${server.label}") { menu = true }
            DropdownMenu(menu, { menu = false }) {
                if (onNewSession != null) MenuAction("New session", ChromeIcon.ADD) { menu = false; onNewSession() }
                if (onEdit != null) MenuAction("Edit server", ChromeIcon.EDIT) { menu = false; onEdit() }
                if (onReorder != null) MenuAction("Reorder servers", ChromeIcon.MOVE) { menu = false; onReorder() }
                MenuAction("Manage servers", ChromeIcon.SERVER) { menu = false; onManage() }
            }
        }
    }
}

private fun LazyItemScope.workspaceItemMotion(searching: Boolean): Modifier =
    if (searching) Modifier else Modifier.animateItem(placementSpec = tween(NavigationMillis))
