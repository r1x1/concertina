package io.github.r1x1.concertina

import android.app.Application
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

internal val TerminalFontSizes=8f..20f
internal const val TerminalFontSizeStep=1f
private const val DefaultTerminalFontSize=11f
private const val PORTRAIT_FONT_SIZE="font_size_portrait_sp"
internal const val HIDE_KEYBOARD_AFTER_SENDING = "keyboard_hide_after_sending"
private const val TERMINAL_VOICE_TYPING = "terminal_voice_typing"
internal const val KEYBOARD_ENTER_SUBMITS = "keyboard_enter_submits"
internal const val DEFAULT_KEYBOARD_ENTER_SUBMITS = true
internal const val SEPARATE_SEND_AND_NEWLINE = "keyboard_separate_send_and_newline"
internal const val DEFAULT_SEPARATE_SEND_AND_NEWLINE = true

class RexModel @JvmOverloads constructor(application: Application, preferenceName: String="rex") : AndroidViewModel(application) {
    internal var openFocusedPane by mutableStateOf(false)
    /** True only while Activity is on screen. [activityTab] holds the saved tab choice. */
    internal var activityOpen by mutableStateOf(false)
        private set
    internal val requests = RequestInbox {
        connections.values.forEach { it.reviewing = reviewing }
        updateActivity()
    }
    // Beside the terminal, Activity covers nothing and must not hold back typing.
    private val reviewing: Boolean get() = (activityOpen && !workspacePinned) || requests.selected != null
    internal var workspacePinned by mutableStateOf(false)
        private set
    internal fun pinWorkspace(pinned: Boolean) {
        if (workspacePinned == pinned) return
        workspacePinned = pinned
        connections.values.forEach { it.reviewing = reviewing }
        updateActivity()
    }
    internal var activitySources by mutableStateOf<List<ActivitySource>>(emptyList())
        private set
    internal var networkAvailable by mutableStateOf<Boolean?>(null)
        private set
    internal val taskNotices = TaskNotices()
    internal var visibleActivityPanes by mutableStateOf<WatchedPanes?>(null)
        private set
    internal fun setVisibleActivityPanes(panes: WatchedPanes?) {
        if(visibleActivityPanes==panes) return
        visibleActivityPanes=panes
        updateActivity()
    }
    private fun updateActivity() {
        val visible=visibleActivityPanes.takeUnless { reviewing }
        val active=connections[activeServerId]
        if(visible!=null && active!=null) {
            val app=getApplication<Application>()
            val state=active.state.value
            val profile=activeServer
            val watched=ActivityFocusPolicy.watched(profile,state,visible,foreground && windowFocused,active.navigationRequest.pending,
                app.getSystemService(android.os.PowerManager::class.java).isInteractive,app.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked)
            ActivityFocusPolicy.acknowledge(profile,state.activity,watched,active::isActivitySeen).takeIf {it.isNotEmpty()}?.let(active::markActivitySeen)
        }
        if(publishesAlerts) BackgroundAlerts.workspaceFeeds.value=if(foreground && backgroundAlerts) servers.mapNotNull {server->
            connections[server.id]?.alertFeed()?.takeIf {it.endpoint==server.endpoint}?.let {server.id to it}
        }.toMap() else emptyMap()
        activitySources=servers.mapNotNull {server->connections[server.id]?.state?.value?.let {state->
            if(state.phase in listOf("disconnected","preview")) null else ActivitySource(server,state.connected,state.activityLoading,
                if(state.connected) state.activityError else "Connection interrupted",state.activityPartial,state.activity,state.activity.filter {connections[server.id]?.isActivitySeen(it)==true}.map {it.key}.toSet())
        }}
        val scanned = servers.map { it.id }.filterTo(hashSetOf()) { connections[it]?.state?.value?.activityInitialized == true }
        if (foreground) taskNotices.update(activitySources, scanned, visibleActivityPanes, quiet = activityOpen)
    }
    private val publishesAlerts=preferenceName=="rex"
    private val preferences=application.getSharedPreferences(preferenceName,0)
    internal val workspaceOutline = SavedWorkspaceOutline(preferences)
    internal var newPaneDirection by mutableStateOf(PaneSplit.preferred(preferences))
        private set
    internal fun changeNewPaneDirection(direction: PaneSplit) {
        newPaneDirection = direction
        preferences.edit { putString(PaneSplit.PREFERENCE, direction.name) }
    }
    private var serverSwitchSerial=0L
    internal var pendingImageTarget: ImageTarget?=null
    internal val images=ImageUploads(application,viewModelScope)
    internal val downloads=FileDownloads(application,viewModelScope)
    internal val transfers = RemoteTransfers(application, viewModelScope)
    internal var files by mutableStateOf<RemoteBrowser?>(null)
    internal val filesSettings = RemoteFilesSettings(preferences)
    private fun forgetFiles(id: String) {
        if (files?.pane?.server?.id == id) files = null
        transfers.forget(id)
        downloads.forget(id)
    }
    internal var fileHandling by mutableStateOf(FileHandling.load(preferences))
        private set
    internal fun changeFileHandling(value: FileHandling) {
        fileHandling=value
        value.save(preferences)
    }
    internal fun imageTarget(): ImageTarget? {
        val client=activeClient;val state=client.state.value
        if(reviewing || !foreground || client.openingSession || !state.connected || !state.controlled || state.creating || client.navigationRequest.pending || state.selectedBlock.isBlank()) return null
        if (!state.serverInfo.paneHostsKnown) return null
        val route = state.activeBlock?.details?.takeIf { it.shell }?.route ?: return null
        val program=state.programs[state.selectedBlock] ?: ProgramIdentity.Terminal
        return ImageTarget(activeServerId,activeServer.endpoint,state.selectedSession,state.selectedBlock,
            client.selectionVersion,serverSwitchSerial,program.kind,"${program.title} · ${route.location(activeServer.label)}",route)
    }
    internal val drafts = ComposerDrafts()
    private var promptSerial = 0L
    internal var pendingDraft: DraftKey? = null
    internal fun draftKey(session: String, block: String): DraftKey? =
        DraftKey(activeServerId, activeServer.endpoint, session, block).takeIf { session.isNotBlank() && block.isNotBlank() }

    /** Uploads place each path in the prompt first. The text follows once every file has arrived. */
    internal fun deliverDraft(draft: ComposerDraft, submit: Boolean, withNetwork: (() -> Unit) -> Unit) {
        if (draft.sending || draft.isEmpty) return
        if (draft.files.isEmpty()) {
            finishDraft(activeClient, draft, draft.field.text, submit)
            return
        }
        val target = imageTarget()
        if (target == null) {
            terminalNotice = "Take control of the terminal before attaching a file."
            return
        }
        withNetwork {
            if (!attachFiles(draft.files.map { it.uri }, target)) return@withNetwork
            val client = activeClient
            val pane = client.imageInputTarget()
            draft.sending = true
            viewModelScope.launch {
                var uploaded = 0
                try {
                    val end = snapshotFlow { images.state }.first { status ->
                        val current = status?.takeIf { it.target == target }
                        if (current != null) uploaded = current.fileNumber - 1
                        current == null || current.phase == ImagePhase.SUCCESS
                    }
                    if (end?.phase == ImagePhase.SUCCESS && end.target == target) {
                        draft.files.clear()
                        val text = draft.field.text
                        // If you have moved on, the text waits in this pane's draft.
                        if (client === activeClient && client.imageInputTarget() == pane)
                            finishDraft(client, draft, if (text.isBlank()) "" else " $text", submit)
                    } else repeat(uploaded.coerceAtMost(draft.files.size)) { draft.files.removeAt(0) }
                } finally {
                    draft.sending = false
                }
            }
        }
    }

    private fun finishDraft(client: RexConnection, draft: ComposerDraft, text: String, submit: Boolean) {
        val id = ++promptSerial
        if (!client.sendPrompt(if (submit) text.trimEnd() else text, submit, id)) {
            if (!client.pasteRejected(client.state.value)) terminalNotice = "The terminal isn't ready. Your text is still here."
            return
        }
        draft.delivered(id, android.os.SystemClock.elapsedRealtime())
    }
    internal fun attachImage(uri: android.net.Uri,target: ImageTarget?,onCopied: ()->Unit={}): Boolean =
        attachFiles(listOf(uri), target, onCopied)

    internal fun attachFiles(uris: List<android.net.Uri>,target: ImageTarget?,onCopied: ()->Unit={}): Boolean {
        if(target==null) {onCopied();terminalNotice="Take control of the terminal before attaching a file.";return false}
        val profile=servers.firstOrNull {it.enabled && it.id==target.server && it.endpoint==target.endpoint}
        if(profile==null) {onCopied();images.notice="The original Rex server is no longer available.";return false}
        return images.start(uris,target,onCopied)
    }
    internal var experimentalCodexAttention by mutableStateOf(preferences.getBoolean(CodexAttentionPolicy.ENABLED,false))
        private set
    internal fun changeCodexAttention(enabled: Boolean) {
        experimentalCodexAttention=enabled;preferences.edit {putBoolean(CodexAttentionPolicy.ENABLED,enabled)}
        connections.values.forEach {it.refreshActivityPolicy()};updateActivity()
    }
    internal var backgroundAlerts by mutableStateOf(preferences.getBoolean(BackgroundAlerts.ENABLED,false))
        private set
    internal enum class NotificationRoute { WORKSPACE, ALERTS, FORWARDS }
    internal data class AppNotice(
        val title: String,
        val detail: String = "",
        val tone: NoticeTone = NoticeTone.INFO,
        val onBrowse: (() -> Unit)? = null,
    )
    internal var pendingNotificationRoute by mutableStateOf<NotificationRoute?>(null)
    internal var terminalNotice by mutableStateOf("")
    internal var appNotice by mutableStateOf<AppNotice?>(null)
    private var pendingAlert: AlertDestination? = null
    private val alertsListener=SharedPreferences.OnSharedPreferenceChangeListener {_,key->
        if(key==BackgroundAlerts.ENABLED) {
            viewModelScope.launch {backgroundAlerts=preferences.getBoolean(BackgroundAlerts.ENABLED,false);updateActivity()}
        } else if(key?.startsWith("activity_seen:")==true) {
            viewModelScope.launch {connections.values.forEach {it.syncAttentionSeen()};updateActivity()}
        }
    }
    internal fun setBackgroundAlerts(enabled: Boolean) {
        backgroundAlerts=enabled;updateActivity();preferences.edit {putBoolean(BackgroundAlerts.ENABLED,enabled)}
        BackgroundAlerts.reconcile(getApplication())
    }
    internal fun openAlert(target: AlertDestination) {
        pendingAlert = null
        if (target.session.isBlank() || target.block.isBlank()) return
        val profile = servers.firstOrNull { it.id == target.serverId && it.endpoint == target.endpoint }
        if (profile == null || !profile.enabled) {
            val detail = if (profile == null) "That server is no longer saved." else "${profile.label} is disabled."
            alertUnavailable("Server unavailable", detail)
            return
        }
        pendingNotificationRoute = null
        connectServer(profile.id)
        pendingAlert = target
        tryOpenAlert()
    }

    // A tap can arrive before onStart or while the saved server is reconnecting.
    private fun tryOpenAlert() {
        val target = pendingAlert ?: return
        val client = activeClient
        val state = client.state.value
        if (!foreground || !state.connected || state.creating) return
        pendingAlert = null
        if (activeServerId != target.serverId || client.savedEndpoint != target.endpoint) return
        if (state.sessions.none { it.id == target.session }) {
            alertUnavailable("Session ended", "That session on ${activeServer.label} was closed.")
            return
        }
        if (state.selectedSession.isNotBlank() && state.selectedSession != target.session) rememberLastSession()
        if (!client.openPane(target.session, target.block)) {
            alertUnavailable("Terminal unavailable", "Could not open that terminal on ${activeServer.label}.")
            return
        }
        // The normal visibility policy marks reports read once the pane is on screen.
        if (!workspacePinned) showActivity(false)
        openFocusedPane = true
    }

    private fun alertUnavailable(title: String, detail: String) {
        appNotice = AppNotice(title, detail, NoticeTone.WARNING) {
            pendingNotificationRoute = NotificationRoute.WORKSPACE
        }
    }

    internal fun showActivity(show: Boolean) {
        if (activityOpen == show) return
        activityOpen = show
        connections.values.forEach {
            it.reviewing = reviewing
            if (it.state.value.connected) it.watchActivity(show)
        }
        updateActivity()
    }

    internal fun refreshActivity() {
        connections.values.filter { it.state.value.connected }.forEach { it.watchActivity(true) }
    }

    internal val themes by lazy {ThemeCatalog.load(application)}
    private fun restoredTheme(key: String,dark: Boolean): String {
        val saved=preferences.getString(key,null).orEmpty()
        val resolved=ThemeCatalog.resolve(themes,dark,saved).id
        if(saved!=resolved) preferences.edit {putString(key,resolved)}
        return resolved
    }
    private var darkTheme by mutableStateOf(restoredTheme("dark_theme",true))
    private var lightTheme by mutableStateOf(restoredTheme("light_theme",false))
    internal var keepScreenAwake by mutableStateOf(runCatching {KeepScreenAwake.valueOf(preferences.getString("keep_screen_awake","SYSTEM")!!)}.getOrDefault(KeepScreenAwake.SYSTEM))
        private set
    internal fun changeKeepScreenAwake(value: KeepScreenAwake) {keepScreenAwake=value;preferences.edit {putString("keep_screen_awake",value.name)}}
    internal var sidebarShown by mutableStateOf(preferences.getBoolean("workspace_sidebar_shown", true))
        private set
    internal fun showSidebar(shown: Boolean) {
        sidebarShown = shown
        preferences.edit { putBoolean("workspace_sidebar_shown", shown) }
    }
    internal var activityTab by mutableStateOf(preferences.getBoolean("workspace_activity_tab", false))
        private set
    internal fun selectActivityTab(selected: Boolean) {
        activityTab = selected
        preferences.edit { putBoolean("workspace_activity_tab", selected) }
        showActivity(selected)
    }
    internal var immersiveStatusBar by mutableStateOf(preferences.getBoolean("immersive_status_bar",false))
        private set
    internal fun changeImmersiveStatusBar(value: Boolean) {
        immersiveStatusBar=value
        preferences.edit {putBoolean("immersive_status_bar",value)}
    }
    private fun storedFontSize(key: String): Float? {
        if(!preferences.contains(key)) return null
        return runCatching {preferences.getFloat(key,DefaultTerminalFontSize)}
            .getOrElse {preferences.getInt(key,DefaultTerminalFontSize.toInt()).toFloat()}
    }
    internal var fontSize by mutableFloatStateOf(((storedFontSize(PORTRAIT_FONT_SIZE)
        ?: storedFontSize("font_size_narrow_sp") ?: storedFontSize("font_size_narrow")
        ?: storedFontSize("font_size"))?.takeIf {it.isFinite()} ?: DefaultTerminalFontSize).coerceIn(TerminalFontSizes))
        private set
    init {
        val stored=storedFontSize(PORTRAIT_FONT_SIZE)
        if(stored==null || !stored.isFinite() || stored!=fontSize) preferences.edit {putFloat(PORTRAIT_FONT_SIZE,fontSize)}
    }
    internal fun changeFontSize(size: Float) {
        if(!size.isFinite()) return
        val clamped=size.coerceIn(TerminalFontSizes)
        if(fontSize==clamped) return
        fontSize=clamped
        preferences.edit {putFloat(PORTRAIT_FONT_SIZE,clamped)}
    }

    internal fun theme(dark: Boolean): AppTheme {
        val id=if(dark) darkTheme else lightTheme
        return ThemeCatalog.resolve(themes,dark,id)
    }
    internal fun chooseTheme(id: String) {
        val theme=themes.firstOrNull {it.id==id} ?: return
        if(theme.dark) darkTheme=id else lightTheme=id
        preferences.edit {putString(if(theme.dark) "dark_theme" else "light_theme",id)}
    }
    var appearance by mutableStateOf(runCatching {Appearance.valueOf(preferences.getString("appearance","SYSTEM")!!)}.getOrDefault(Appearance.SYSTEM))
        private set
    internal var controlItems by mutableStateOf(ControlShortcutConfig.restore(preferences.getString("control_shortcut_items",null)))
        private set
    internal fun saveControlShortcuts(text: String): String? = runCatching {
        val items=ControlShortcutConfig.parse(text)
        controlItems = items
        saveCatalog("control_shortcut_items", ControlShortcutConfig.editorText(items))
    }.exceptionOrNull()?.message
    internal var toolbarRows by mutableStateOf(restoreToolbar())
        private set
    private fun restoreToolbar(): List<ToolbarRow> {
        preferences.getString("toolbar_rows", null)?.let { return ToolbarLayout.decode(it) }
        val old = preferences.getString("keyboard_toolbar", null)
        val inFnMenu = preferences.getString("fn_menu", null)
            ?.let { FnMenuLayout.decode(it, setOf(ToolbarKey.WRITE.id)) }.orEmpty().flatMapTo(mutableSetOf()) { it.buttons }
        // Every earlier version saved the Fn menu on first launch, so without it this is a new install.
        val rows = if (old == null && !preferences.contains("fn_menu")) ToolbarLayout.defaultRows
            else ToolbarLayout.addActions(old?.let(ToolbarLayout::decode) ?: ToolbarLayout.oldDefaultRows, inFnMenu)
        preferences.edit {
            putString("toolbar_rows", ToolbarLayout.encode(rows))
            remove("keyboard_toolbar")
        }
        return rows
    }
    internal fun changeToolbar(rows: List<ToolbarRow>) {
        toolbarRows = ToolbarLayout.normalize(rows)
        preferences.edit { putString("toolbar_rows", ToolbarLayout.encode(toolbarRows)) }
    }
    internal var fnMacros by mutableStateOf(FnMacroConfig.restore(preferences.getString("fn_macros", null)))
        private set
    internal val toolbarButtons by derivedStateOf { ToolbarLayout.catalog(controlItems, fnMacros) }
    /** Fn cannot open itself, and the keyboard button also holds the settings menu. */
    internal val fnMenuButtons by derivedStateOf { toolbarButtons - setOf(ToolbarKey.FN.id, ToolbarKey.KEYBOARD.id) }
    internal var fnMenu by mutableStateOf(restoreFnMenu())
        private set
    private fun restoreFnMenu(): List<FnMenuSection> {
        val available = fnMenuButtons.keys
        preferences.getString("fn_menu", null)?.let { return FnMenuLayout.decode(it, available) }
        val menu = FnMenuLayout.migrate(preferences.getStringSet("hidden_fn_keys", null).orEmpty(),
            toolbarRows, preferences.getString("fn_macros", null), available)
        preferences.edit {
            putString("fn_menu", FnMenuLayout.encode(menu))
            remove("hidden_fn_keys")
        }
        return menu
    }
    internal fun changeFnMenu(sections: List<FnMenuSection>) {
        fnMenu = FnMenuLayout.normalize(sections, fnMenuButtons.keys)
        preferences.edit { putString("fn_menu", FnMenuLayout.encode(fnMenu)) }
    }
    private fun saveCatalog(key: String, value: String) {
        fnMenu = FnMenuLayout.normalize(fnMenu, fnMenuButtons.keys)
        preferences.edit {
            putString(key, value)
            putString("fn_menu", FnMenuLayout.encode(fnMenu))
        }
    }
    internal fun saveFnMacros(macros: List<FnMacro>) {
        fnMacros = macros
        saveCatalog("fn_macros", FnMacroConfig.encode(macros))
    }
    internal var arrowJoystickEnabled by mutableStateOf(preferences.getBoolean("arrow_joystick_enabled",true))
        private set
    internal fun changeArrowJoystick(value: Boolean) {arrowJoystickEnabled=value;preferences.edit {putBoolean("arrow_joystick_enabled",value)}}
    internal var toolbarSystemColors by mutableStateOf(preferences.getBoolean("keyboard_toolbar_system_colors",false))
        private set
    internal fun changeToolbarSystemColors(value: Boolean) {toolbarSystemColors=value;preferences.edit {putBoolean("keyboard_toolbar_system_colors",value)}}
    internal var terminalVoiceTyping by mutableStateOf(preferences.getBoolean(TERMINAL_VOICE_TYPING, false))
        private set
    internal fun changeTerminalVoiceTyping(value: Boolean) {
        terminalVoiceTyping = value
        preferences.edit { putBoolean(TERMINAL_VOICE_TYPING, value) }
    }
    internal var enterSubmits by mutableStateOf(preferences.getBoolean(KEYBOARD_ENTER_SUBMITS, DEFAULT_KEYBOARD_ENTER_SUBMITS))
        private set
    internal fun changeEnterSubmits(value: Boolean) {enterSubmits=value;preferences.edit {putBoolean(KEYBOARD_ENTER_SUBMITS,value)}}
    internal var separateSendAndNewline by mutableStateOf(preferences.getBoolean(SEPARATE_SEND_AND_NEWLINE, DEFAULT_SEPARATE_SEND_AND_NEWLINE))
        private set
    internal fun changeSeparateSendAndNewline(value: Boolean) {
        separateSendAndNewline = value
        preferences.edit { putBoolean(SEPARATE_SEND_AND_NEWLINE, value) }
    }
    internal var hideKeyboardAfterSending by mutableStateOf(preferences.getBoolean(HIDE_KEYBOARD_AFTER_SENDING, false))
        private set
    internal fun changeHideKeyboardAfterSending(value: Boolean) {
        hideKeyboardAfterSending = value
        preferences.edit { putBoolean(HIDE_KEYBOARD_AFTER_SENDING, value) }
    }
    internal var shortcutGesture by mutableStateOf(runCatching {ControlShortcutGesture.valueOf(preferences.getString("ctrl_shortcut_gesture","HOLD")!!)}.getOrDefault(ControlShortcutGesture.HOLD))
        private set
    internal fun changeShortcutGesture(value: ControlShortcutGesture) {shortcutGesture=value;preferences.edit {putString("ctrl_shortcut_gesture",value.name)}}
    var servers by mutableStateOf(SavedServers.decode(preferences.getString("servers",null),preferences.getString("endpoint","").orEmpty()))
        private set
    var activeServerId by mutableStateOf(preferences.getString("active_server",null)?.takeIf {id->servers.any {it.id==id}} ?: servers.firstOrNull()?.id.orEmpty())
        private set
    var serverStatuses by mutableStateOf<Map<String,ServerStatus>>(emptyMap())
        private set
    internal var sessionTargets by mutableStateOf<List<SessionTarget>>(emptyList())
        private set
    internal var paneCatalogSources by mutableStateOf<List<PaneCatalogSource>>(emptyList())
        private set
    private var paneCatalogViewers=0
    private val paneCatalogVisible get()=paneCatalogViewers>0
    internal var lastSessionKey by mutableStateOf(preferences.getString("last_global_session","").orEmpty())
        private set
    internal data class SessionAction(val target: SessionTarget, val renameTo: String? = null, val edit: TerminalEdit? = null,
        val requestId: Long = 0) {
        private val command get() = when {
            edit != null -> "edit_session_terminal"
            renameTo == null -> "close_session"
            else -> "rename_session"
        }

        fun failure(detail: String, interrupted: Boolean = false): AppNotice {
            val action = edit?.verb ?: if (renameTo == null) "close" else "rename"
            val session = edit?.title ?: target.session.label.ifBlank { "session" }
            val title = if (interrupted) "Check $session on ${target.server.label}" else "Couldn’t $action $session on ${target.server.label}"
            return AppNotice(title, detail, NoticeTone.ERROR)
        }

        fun failed(state: AppState): Boolean = state.errorCommand == command && state.error.isNotBlank()
    }
    private var sessionAction by mutableStateOf<SessionAction?>(null)
    internal val sessionActionKey get() = sessionAction?.target?.key
    internal var sessionActionError by mutableStateOf<AppNotice?>(null)
    private val connections=mutableMapOf<String,RexConnection>()
    private val observers=mutableMapOf<String,Job>()
    // Disabling suspends a remembered connection until the profile is enabled again.
    private var rememberedConnections by mutableStateOf(
        preferences.getStringSet("connected_servers", emptySet()).orEmpty().intersect(servers.map { it.id })
    )
    private val desired by derivedStateOf {
        SavedServers.requested(servers, rememberedConnections).mapTo(mutableSetOf()) { it.id }
    }
    private var palette: TerminalPalette?=null
    private var windowFocused=false
    internal fun windowFocusChanged(focused: Boolean) {windowFocused=focused;updateActivity()}
    internal var foreground by mutableStateOf(true)
        private set
    private var networkJob: Job?=null
    private val networkMonitor=NetworkMonitor(application) {change->viewModelScope.launch {
        val wasOffline=networkAvailable==false;networkAvailable=change.available
        // On returning from the background, resume already uses the current route.
        if(foreground && (!change.available || change.retry || wasOffline)) {
            networkJob?.cancel();networkJob=viewModelScope.launch {
                if(change.available) delay(300)
                if(foreground) connections.filterKeys {it in desired}.values.forEach {it.networkChanged(change)}
            }
        }
    }}
    internal var activeClient by mutableStateOf(connection(activeServer))
        private set
    val activeServer: ServerProfile get()=servers.firstOrNull {it.id==activeServerId} ?: ServerProfile.Empty
    internal val hasRequestedConnections: Boolean get()=desired.isNotEmpty()
    internal fun connectionRequested(id: String): Boolean = id in desired
    internal fun retryServer(id: String) {
        if (networkAvailable != false && connectionRequested(id)) connections[id]?.let {
            NetworkSettings.reviewHost(it.savedEndpoint)
            it.retryNow(scheduled = true)
        }
    }
    internal val activeConnectionRequested: Boolean get() = connectionRequested(activeServerId)
    val connectedCount: Int get()=serverStatuses.values.count {it.connected}

    init {
        viewModelScope.launch {
            NetworkSettings.observeConnectionChanges { changed ->
                connections.filterKeys { it in desired }.values.filter { changed(it.savedEndpoint) }.forEach { it.retryNow() }
            }
        }
        preferences.registerOnSharedPreferenceChangeListener(alertsListener)
        networkAvailable = networkMonitor.availableNow()
        desired.sortedBy { it != activeServerId }.forEach { id -> connectServer(id, select=false) }
    }

    private fun connection(profile: ServerProfile): RexConnection = connections.getOrPut(profile.id) {
        RexConnection(getApplication(),viewModelScope,profile.endpoint,preferences).also {client->
            client.windowsShell = profile.windowsShell
            client.reviewing = reviewing
            client.visible=profile.id==activeServerId || (profile==ServerProfile.Empty && activeServerId.isBlank())
            palette?.let(client::updateTerminalTheme)
            if(!foreground) client.pause()
            observers[profile.id]=viewModelScope.launch {
                var lastEpoch: Long?=null
                var lastRequests: List<ClientRequest>? = null
                client.chromeState.collect {state->
                    val previous = serverStatuses[profile.id]
                    val wasConnected = previous?.connected == true
                    if (!state.connected || lastEpoch != state.connectionEpoch || lastRequests !== state.requests) {
                        requests.sync(profile, client, state)
                        lastRequests = state.requests
                    }
                    val info = if (state.serverInfo != RexServerInfo()) state.serverInfo else previous?.info ?: state.serverInfo
                    val next = ServerStatus(state.phase, state.error, info, state.identity.takeIf { state.connected }.orEmpty(),
                        state.retryAtMs, state.uncertainInput != null)
                    if (previous != next) serverStatuses = serverStatuses + (profile.id to next)
                    if(!state.connected || lastEpoch!=null && lastEpoch!=state.connectionEpoch)
                        dropPaneCatalog(profile.id)

                    updateSessionTargets()
                    if(paneCatalogVisible && foreground) {
                        if(state.connected && (!wasConnected || lastEpoch!=state.connectionEpoch)) client.requestPaneCatalog(true)
                        updatePaneCatalog(profile.id)
                    }
                    lastEpoch=state.connectionEpoch
                    if (activityOpen && state.connected && !wasConnected) client.watchActivity(true)
                    if (profile.id == pendingAlert?.serverId) tryOpenAlert()
                    updateActivity()
                    sessionAction?.takeIf { it.target.server.id == profile.id }?.let { action ->
                        val session = state.sessions.firstOrNull { it.id == action.target.session.id }
                        val detail = when {
                            !state.connected -> "Connection interrupted. Refresh the list before retrying."
                            action.edit != null -> when {
                                state.sessionEditId != action.requestId -> return@let
                                action.failed(state) -> state.error
                                else -> null
                            }
                            session == null && action.renameTo == null -> null
                            session == null -> "That session is no longer available."
                            !state.creating && session.label == action.renameTo -> null
                            action.failed(state) -> state.error
                            else -> return@let
                        }
                        sessionAction = null
                        sessionActionError = detail?.let { action.failure(it, interrupted = !state.connected) }
                    }
                }
            }
        }
    }
    private fun updateSessionTargets() {
        val next=SessionCatalog.collect(servers,connections.mapValues {it.value.state.value})
        if(next!=sessionTargets) sessionTargets=next
    }
    internal fun moveServer(id: String, before: String?): Boolean {
        val profiles = servers.associateBy { it.id }
        val ids = moveTabBefore(servers.map { it.id }, id, before) ?: return false
        servers = ids.map(profiles::getValue)
        persist()
        updateSessionTargets()
        return true
    }

    internal fun moveSession(server: ServerProfile, id: String, before: String?): Boolean {
        val client = connections[server.id] ?: return false
        if (client.savedEndpoint != server.endpoint || !client.moveSession(id, before)) return false
        updateSessionTargets()
        return true
    }
    private fun updatePaneCatalog(changedServer: String?=null) {
        val previous=paneCatalogSources.associateBy {it.server.id}
        paneCatalogSources=servers.mapNotNull {server->
            val state=connections[server.id]?.chromeState?.value ?: return@mapNotNull null
            if(!state.connected) return@mapNotNull null
            val prior=previous[server.id]
            if(changedServer!=null && changedServer!=server.id && prior?.server==server && prior.connectionEpoch==state.connectionEpoch)
                prior else PaneCatalog.collect(server,state,prior)
        }
    }
    private fun dropPaneCatalog(id: String) {
        if(paneCatalogSources.any {it.server.id==id}) paneCatalogSources=paneCatalogSources.filterNot {it.server.id==id}
    }
    internal fun showPaneCatalog(visible: Boolean) {
        // The share picker can open over Workspace, and both read these lists.
        val before=paneCatalogVisible
        paneCatalogViewers=(paneCatalogViewers+if(visible) 1 else -1).coerceAtLeast(0)
        if(paneCatalogVisible==before) return
        if(visible) {
            updatePaneCatalog()
            if(foreground) connections.values.filter {it.chromeState.value.connected}.forEach {it.requestPaneCatalog(true)}
        } else {
            connections.values.forEach {it.requestPaneCatalog(false)}
        }
    }
    internal fun refreshWorkspace() {
        if(!paneCatalogVisible || !foreground) return
        connections.values.filter {it.chromeState.value.connected}.forEach {client->
            client.refresh()
            client.refreshSessionDetails()
            client.requestPaneCatalog(true,refresh=true)
        }
    }
    internal fun rememberedPane(server: ServerProfile, session: String, tab: String): String? =
        connections[server.id]?.takeIf { it.savedEndpoint == server.endpoint }?.rememberedPane(session, tab)

    internal fun openCatalogPane(target: PaneCatalogTarget): Boolean {
        if(!paneCatalogVisible || !foreground) return false
        val client=connections[target.server.id] ?: return false
        val state=client.chromeState.value
        if(!state.connected || state.creating || client.savedEndpoint!=target.server.endpoint) return false
        if(paneCatalogSources.none {source->source.server==target.server && source.panes.any {it.key==target.key}}) return false
        val current=client.navigationRequest.session ?: state.selectedSession
        if(activeServerId==target.server.id && current!=target.session.id) rememberLastSession()
        connectServer(target.server.id)
        if (!activeClient.openPane(target.session.id,target.pane.block)) return false
        openFocusedPane=true
        return true
    }
    internal var shared by mutableStateOf<SharedItems?>(null)
    internal fun receiveShare(text: String, files: List<android.net.Uri>) {
        if (text.isBlank() && files.isEmpty()) {
            terminalNotice = "Concertina can't read what was shared."
            return
        }
        viewModelScope.launch {
            val named = withContext(Dispatchers.IO) { files.map { draftFile(getApplication(), it) } }
            shared = SharedItems(text, named)
        }
    }
    /** Nothing is sent yet. The shared items wait in the pane's text box. */
    internal fun shareTo(target: PaneCatalogTarget) {
        val items = shared ?: return
        if (!openCatalogPane(target)) {
            terminalNotice = "Couldn't open that terminal. Try again."
            return
        }
        shared = null
        drafts.edit(DraftKey(target.server.id, target.server.endpoint, target.session.id, target.pane.block)).run {
            add(items.files)
            append(items.text)
            show()
        }
    }
    internal fun openSessionSwipe(client: RexConnection, origin: Pair<String, String>, target: SwipeNeighbor): Boolean {
        val destination = target.session ?: return false
        val state = client.chromeState.value
        val nav = client.navigationRequest
        if (client !== activeClient || !foreground || !state.connected || state.creating ||
            origin.first != (nav.session ?: state.selectedSession) || origin.second != (nav.block ?: state.selectedBlock)) return false
        val tabs = if (origin.first == state.selectedSession) buildSwipeTabs(client.orderedWindows(state), state)
            else state.paneCatalog?.swipeTabs(origin.first) ?: return false
        val source = swipeLocation(tabs, origin.second, null) ?: return false
        val next = if (target.crossesSession) {
            if (resolveSwipeNeighbor(tabs, origin.second, target.sessionStep) != null) return false
            adjacentSessionPane(state.sessions, origin.first, state.paneCatalog, target.sessionStep, client::rememberedPane)
        } else {
            // A tab swipe during attachment must still specify the destination session.
            if (nav.session != destination.id) return false
            resolveSwipeNeighbor(tabs, origin.second, target.tab.index - source.tab.index) {
                client.rememberedPane(destination.id, it)
            }?.copy(session = destination)
        }
        if (next?.session?.id != destination.id || next.pane.id != target.pane.id || next.tab.id != target.tab.id) return false
        return client.openPane(destination.id, target.pane.id, requireVisibleTab = target.tab.id) { previous ->
            if (activeClient === client) {
                val previousKey = sessionKey(activeServerId, previous)
                lastSessionKey = previousKey
                preferences.edit { putString("last_global_session", previousKey) }
            }
        }
    }

    internal fun existingClient(server: ServerProfile): RexConnection? =
        connections[server.id]?.takeIf { it.savedEndpoint == server.endpoint }

    internal fun createSessionOn(server: ServerProfile,label: String,launch: BlockLaunch? = null): Boolean {
        val client=connections[server.id] ?: return false
        if(!foreground || client.savedEndpoint!=server.endpoint || !client.createSession(label,launch)) return false
        if(activeServerId!=server.id) connectServer(server.id)
        openFocusedPane=true
        return true
    }
    private fun rememberLastSession() {
        val session=activeClient.navigationRequest.session ?: activeClient.state.value.selectedSession
        if(session.isNotBlank()) {
            lastSessionKey=sessionKey(activeServerId,session)
            preferences.edit {putString("last_global_session",lastSessionKey)}
        }
    }
    internal fun selectSessionTarget(key: String): Boolean {
        val target=sessionTargets.firstOrNull {it.key==key} ?: return false
        if(activeServerId==target.server.id) {
            val current=activeClient.navigationRequest.session ?: activeClient.state.value.selectedSession
            if(current==target.session.id) return true
            rememberLastSession()
        }
        connectServer(target.server.id)
        activeClient.selectSession(target.session.id)
        return true
    }
    internal fun renameSession(target: SessionTarget, label: String) = startSessionAction(SessionAction(target, label.trim()))
    internal fun closeSession(target: SessionTarget) = startSessionAction(SessionAction(target))

    internal fun editSessionTerminal(target: SessionTarget, edit: TerminalEdit): Boolean {
        if (sessionAction != null) return false
        sessionActionError = null
        val action = SessionAction(target, edit = edit)
        val id = connections[target.server.id]?.takeIf { it.savedEndpoint == target.server.endpoint }?.editSessionTerminal(target.session.id, edit)
        if (id == null) {
            sessionActionError = action.failure("Wait for the server to finish its current operation, then try again.")
            return false
        }
        sessionAction = action.copy(requestId = id)
        return true
    }
    internal fun sessionTabActions(target: SessionTarget): SessionTabActions? {
        val state = connections[target.server.id]?.state?.value?.takeIf { it.connected } ?: return null
        if (target.session.id == state.selectedSession) return null
        return SessionTabActions(target.session.id,
            if (state.supportsTabTransfer) state.sessions.filter { it.id.isNotBlank() && it.id != target.session.id } else emptyList(),
            state.paneCatalog?.tabs.orEmpty(), target.server) { editSessionTerminal(target, it) }
    }

    private fun startSessionAction(action: SessionAction): Boolean {
        if (sessionAction != null) return false
        val target = action.target
        fun fail(message: String): Boolean {
            sessionAction = null
            sessionActionError = action.failure(message)
            return false
        }
        action.renameTo?.let { sessionNameError(it) }?.let { return fail(it) }
        val client = connections[target.server.id]
        if (client == null || sessionTargets.none { it.key == target.key && it.server.endpoint == target.server.endpoint })
            return fail("That session is no longer available.")
        sessionActionError = null
        sessionAction = action
        val sent = if (action.renameTo == null) client.closeSession(target.session.id)
            else client.renameSession(target.session.id, action.renameTo)
        return sent || fail("Wait for the server to finish its current operation, then try again.")
    }
    internal fun jumpLastSession() {
        if(sessionTargets.any {it.key==lastSessionKey}) selectSessionTarget(lastSessionKey)
        else activeClient.jumpLastSession()
    }
    private fun persist() {updateSessionTargets();if(paneCatalogVisible) updatePaneCatalog();preferences.edit {
        putString("servers",SavedServers.encode(servers));putString("active_server",activeServerId)
        putStringSet("connected_servers",rememberedConnections)
    };if(foreground && BackgroundAlerts.foreground.value) BackgroundAlerts.reconcile(getApplication())}
    fun connectServer(id: String,select: Boolean=true) {
        val profile=servers.firstOrNull {it.id==id && it.enabled} ?: return
        if (select || id !in desired) NetworkSettings.reviewHost(profile.endpoint)
        val client=connection(profile)
        if(select && activeServerId!=id) {
            pendingAlert = null
            rememberLastSession();serverSwitchSerial++
            activeClient.releaseControl();activeClient.visible=false
            client.visible=true;activeServerId=id;activeClient=client
        }
        rememberedConnections=rememberedConnections+id;persist()
        if(client.state.value.phase in listOf("disconnected","error","preview")) client.connect(profile.endpoint,networkAvailable)
        else if(foreground && client.state.value.phase=="paused") client.resume(networkAvailable)
    }
    /** The legacy URL form also adds a new host without disconnecting existing ones. */
    fun connect(endpoint: String): String? = runCatching {
        val normalized=ServerProfile.normalizeEndpoint(endpoint)
        val existing=servers.firstOrNull {it.endpoint==normalized}
        require(existing?.enabled != false) { "Enable this server before connecting" }
        if(existing!=null) connectServer(existing.id)
        else saveServer(null,"",normalized)?.let {throw IllegalArgumentException(it)}
    }.exceptionOrNull()?.message

    internal fun forwardServers(): List<ForwardServer> {
        val knownSessions=sessionTargets
        return servers.map {server->
        val state=connections[server.id]?.state?.value
        ForwardServer(server, state?.selectedSession?.takeIf { it.isNotBlank() }
            ?: knownSessions.firstOrNull { it.server.id == server.id }?.session?.id.orEmpty(),
            serverStatuses[server.id]?.connected == true, state?.activeBlock?.details?.route ?: RexHost.Local,
            state?.catalog?.hosts.orEmpty())
        }
    }
    private fun removeConnection(id: String) {
        requests.remove(id)
        if (pendingAlert?.serverId == id) pendingAlert = null
        if (sessionAction?.target?.server?.id == id) sessionAction = null
        observers.remove(id)?.cancel()
        dropPaneCatalog(id)
        connections.remove(id)?.let { it.releaseControl(); it.disconnect(); it.close() }
        serverStatuses=serverStatuses-id
    }
    internal fun serverUrlChangeImpact(id: String): ServerUrlChangeImpact {
        val uploading=when(images.state?.takeIf {it.target.server==id}?.phase) {
            ImagePhase.PREPARING,ImagePhase.UPLOADING,ImagePhase.FINISHING -> true
            else -> false
        }
        val running = transfers.active.filter { it.pane.server.id == id }
        return ServerUrlChangeImpact(
            removesForwards=PortForwards.all.any {it.serverId==id},
            cancelsUpload=uploading || running.any { it.upload },
            cancelsDownload=running.any { !it.upload } || downloads.active?.server?.id==id || downloads.pendingSave?.server?.id==id,
        )
    }
    fun saveServer(
        id: String?, label: String, endpoint: String,
        icon: ServerIcon? = null, windowsShell: WindowsShell? = null, wslDistribution: String? = null,
        enabled: Boolean? = null,
    ): String? = runCatching {
        val old = id?.let { serverId ->
            requireNotNull(servers.firstOrNull { it.id == serverId }) { "That server is no longer saved" }
        }
        val profile = ServerProfile.create(
            label, endpoint, id ?: java.util.UUID.randomUUID().toString(),
            icon ?: old?.icon ?: ServerIcon.GLOBE, windowsShell ?: old?.windowsShell ?: WindowsShell.WSL,
            wslDistribution ?: old?.wslDistribution ?: DEFAULT_WSL_DISTRIBUTION,
            enabled ?: old?.enabled ?: true,
        )
        require(servers.none {it.id!=profile.id && it.endpoint==profile.endpoint}) {"That server is already saved"}
        val endpointChanged = old != null && old.endpoint != profile.endpoint
        if(old!=null && (endpointChanged || (old.enabled && !profile.enabled))) {
            if (endpointChanged) {
                workspaceOutline.forget(old)
                PortForwards.forgetServer(getApplication(),old.id)
                NetworkSettings.forget(old.endpoint,(servers.filterNot {it.id==old.id}+profile).map {it.endpoint})
            } else {
                PortForwards.stopServer(getApplication(),old.id)
            }
            images.forget(old.id)
            forgetFiles(old.id)
            removeConnection(old.id)
        }
        servers=if(old==null) servers+profile else servers.map {if(it.id==profile.id) profile else it}
        connections[profile.id]?.windowsShell = profile.windowsShell
        when {
            old==null && profile.enabled -> connectServer(profile.id)
            (endpointChanged || old?.enabled == false) && profile.id in desired -> connectServer(profile.id,select=false)
            else -> persist()
        }
        if(activeServerId==profile.id) activeClient=connection(profile)
        updateActivity()
    }.exceptionOrNull()?.message

    fun disconnectServer(id: String) {
        requests.remove(id)
        PortForwards.all.filter { it.temporary && it.serverId==id }.forEach { PortForwards.stop(getApplication(),it.id) }
        if (pendingAlert?.serverId == id) pendingAlert = null
        rememberedConnections=rememberedConnections-id;persist()
        connections[id]?.let {it.releaseControl();it.disconnect()}
        dropPaneCatalog(id)
    }
    fun forgetServer(id: String) {
        PortForwards.forgetServer(getApplication(),id)
        servers.firstOrNull {it.id==id}?.let {profile->
            workspaceOutline.forget(profile)
            NetworkSettings.forget(profile.endpoint,servers.filter {it.id!=id}.map {it.endpoint})
        }
        images.forget(id)
        drafts.forget(id)
        forgetFiles(id)
        filesSettings.forget(id)
        if(activeServerId==id) serverSwitchSerial++
        rememberedConnections=rememberedConnections-id
        removeConnection(id)
        servers=servers.filterNot {it.id==id}
        if(activeServerId==id) {
            activeServerId=servers.firstOrNull()?.id.orEmpty()
            activeClient=connection(activeServer);activeClient.visible=true
        }
        persist()
        updateActivity()
    }
    fun previewServer(id: String) {
        if(id!=activeServerId) return
        pendingAlert = null
        rememberedConnections=rememberedConnections-id;persist();activeClient.preview();dropPaneCatalog(id)
    }
    fun updateTerminalTheme(value: TerminalPalette) {palette=value;connections.values.forEach {it.updateTerminalTheme(value)}}
    fun changeAppearance(value: Appearance) {appearance=value;preferences.edit {putString("appearance",value.name)}}
    private var replacementTimeout: Job? = null

    internal fun activityStopped(replacing: Boolean) {
        replacementTimeout?.cancel()
        if (!replacing) {
            BackgroundAlerts.foreground.value = false
            pause()
            return
        }
        connections.values.forEach { it.detachInput() }
        // A recreation can be interrupted before the replacement reaches onStart.
        replacementTimeout = viewModelScope.launch {
            delay(1_000)
            BackgroundAlerts.foreground.value = false
            pause()
        }
    }

    fun pause() {
        foreground=false;updateActivity();networkJob?.cancel();networkMonitor.stop();connections.values.forEach {it.pause()}
        requests.clear()
    }
    fun resume() {
        replacementTimeout?.cancel()
        replacementTimeout = null
        networkMonitor.start()
        foreground = true
        connections.values.sortedBy { it !== activeClient }.forEach {
            it.syncAttentionSeen()
            it.resume(networkAvailable)
        }
        tryOpenAlert()
        updateActivity()
        BackgroundAlerts.reconcile(getApplication())
    }
    override fun onCleared() {
        if(replacementTimeout != null) BackgroundAlerts.foreground.value=false
        if(publishesAlerts) BackgroundAlerts.workspaceFeeds.value=emptyMap();images.close();preferences.unregisterOnSharedPreferenceChangeListener(alertsListener);networkJob?.cancel();networkMonitor.stop();observers.values.forEach {it.cancel()};connections.values.forEach {it.close()}}
}
