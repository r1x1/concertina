package io.github.r1x1.concertina

import android.app.Application
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import androidx.core.content.edit

internal class RexConnection(application: Application, private val scope: CoroutineScope, val savedEndpoint: String, private val preferences: SharedPreferences = application.getSharedPreferences("rex",0)) {
    var windowsShell: WindowsShell = WindowsShell.WSL
    var lastSessionId by mutableStateOf(preferences.getString("last_session:$savedEndpoint","").orEmpty())
        private set
    var paneFrames by mutableStateOf<Map<String,TerminalScreen>>(emptyMap())
        private set
    var hasSemanticPrompts by mutableStateOf(false)
        private set
    private val clipboardDelivery=TerminalClipboardDelivery({text->TextClipProvider.share(application,"Share terminal text",text)}) {text->application.copyPreviewText("Terminal",text)}
    private var tabMoveSerial=0L
    private var pendingTabOrder by mutableStateOf<PendingTabOrder?>(null)
    private var paneMoveSerial=0L
    private var pendingPaneOrder by mutableStateOf<PendingPaneOrder?>(null)
    fun orderedWindows(value: AppState): List<WindowItem> = pendingPaneOrder?.apply(value,pendingTabOrder?.apply(value) ?: value.windows) ?: pendingTabOrder?.apply(value) ?: value.windows
    internal fun moveSession(id: String, before: String?): Boolean {
        val current = state.value
        val sessions = sessionOrder.move(current.sessions, id, before) ?: return false
        setState(current.copy(sessions = sessions))
        return true
    }
    fun editTerminal(session: String,window: String,id: String,type: String,label: String="",anchor: String="",split: PaneSplit=PaneSplit.RIGHT): Boolean {
        val current=state.value
        if(!visible || !foreground || !current.connected || current.creating || navigationRequest.pending || current.selectedSession!=session) return false
        val tab=current.windows.firstOrNull {it.id==window} ?: return false
        if(type=="rename_tab") {if(id!=window) return false} else if(tab.blocks.none {it.id==id}) return false
        return command(type,"session" to session,"window" to window,"id" to id,"label" to label.trim(),"anchor" to anchor,"direction" to split.name.lowercase())
    }
    internal fun minimizeFloating(session: String,window: String,pane: PanePlacement): Boolean {
        val current=state.value
        if(!visible || !foreground || !current.connected || current.creating || navigationRequest.pending ||
            current.selectedSession!=session || pane.layerId.isBlank()) return false
        val tab=current.windows.firstOrNull {it.id==window} ?: return false
        if(tab.blocks.none {it.id==current.selectedBlock} ||
            tab.layout.none {it.id==pane.id && it.floating && !it.minimized && it.layerId==pane.layerId}) return false
        return command("minimize_floating","session" to session,"window" to window,"id" to pane.id,"layerId" to pane.layerId)
    }
    fun movePane(window: String,id: String,before: String?): Boolean {
        val current=state.value
        if(handle==0L || !visible || !foreground || !current.connected || current.creating || navigationRequest.pending) return false
        val old=orderedWindows(current).firstOrNull {it.id==window}?.blocks?.map {it.id} ?: return false
        val order=moveTabBefore(old,id,before) ?: return false
        if(order==old) return false
        pendingPaneOrder=PendingPaneOrder(current.selectedSession,window,++paneMoveSerial,order)
        return command("move_pane","session" to current.selectedSession,"window" to window,"id" to id,"before" to before.orEmpty(),"blocks" to org.json.JSONArray(old),"requestId" to paneMoveSerial)
    }
    fun transferTab(source: String, tab: String, destination: String, before: String? = null): Boolean {
        val current = state.value
        if (!visible || !foreground || navigationRequest.pending || current.selectedSession != source ||
            current.tabDestinations(tab).none { it.id == destination } ||
            !current.canInsertTab(destination, before)) return false
        val active = current.windows.first { it.id == tab }.blocks.any { it.id == current.selectedBlock }
        val args = arrayOf("session" to source, "id" to tab, "destination" to destination, "before" to before.orEmpty(),
            "connectionEpoch" to current.connectionEpoch)
        if (!active) return command("transfer_tab", *args)

        presentation.flush()
        cancelDisplay()
        cancelKeyRepeats()
        resizeJob?.cancel()
        resetModifiers()
        keyboardRequest = ""
        activation.navigate()
        restoreWorkspace = false
        navigationRequest = NavigationRequest(destination, current.selectedBlock, ++navigationSerial)
        return command("transfer_tab", *args, "block" to current.selectedBlock, "navigationId" to navigationSerial)
    }

    fun moveTab(id: String,before: String?): Boolean {
        val current=state.value
        if(handle==0L || !visible || !foreground || !current.connected || current.creating || navigationRequest.pending) return false
        val old=orderedWindows(current).map {it.id}
        val order=moveTabBefore(old,id,before) ?: return false
        if(order==old) return false
        pendingTabOrder=PendingTabOrder(current.selectedSession,++tabMoveSerial,order)
        return command("move_tab","session" to current.selectedSession,"id" to id,"before" to before.orEmpty(),"requestId" to tabMoveSerial)
    }
    private val mutableState = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = mutableState
    private val mutableChrome=MutableStateFlow(AppState())
    val chromeState: StateFlow<AppState> = mutableChrome
    private val mutableTerminal=MutableStateFlow<TerminalScreen?>(null)
    val terminal: StateFlow<TerminalScreen?> = mutableTerminal
    private val mutableDisplayLayout=MutableStateFlow(TerminalDisplayLayout())
    val displayLayout: StateFlow<TerminalDisplayLayout> = mutableDisplayLayout
    private data class DisplayFrame(val target: String,val screen: TerminalScreen,val token: String)
    private var queuedScreen: TerminalScreen?=null
    private var queuedTarget=""
    private var displayedToken: String?=null
    private var displayedTarget=""
    private var boundTarget=""
    private var boundInteractive=false
    private var boundView: java.lang.ref.WeakReference<TerminalView>?=null
    private val displayFrames by lazy {LatestDisplayFrame<DisplayFrame>(AndroidDisplayFrameClock()) {frame->
        queuedScreen=null;queuedTarget=""
        if(!closed && foreground && visible && !navigationRequest.pending && frame.target==frameTarget(state.value)) {
            android.os.Trace.beginSection("Concertina.present.${frame.token}")
            try {
                displayedTarget=frame.target;displayedToken=frame.token
                if(boundTarget==frame.target) boundView?.get()?.let {view->if(view.isAttachedToWindow) view.presentFrame(frame.screen,frame.token)}
                if (state.value.connected && !state.value.restoringStream) lastUpdateMs = System.currentTimeMillis()
                mutableTerminal.value=frame.screen
                mutableDisplayLayout.value=TerminalDisplayLayout(frame.target,true,frame.screen.columns,frame.screen.rows,frame.screen.scroll.below>0)
            } finally {android.os.Trace.endSection()}
        }
    }}
    private fun frameTarget(value: AppState)="${value.endpoint}:${value.connectionEpoch}:${value.navigationId}:${value.selectedSession}:${value.selectedBlock}"
    private fun cancelDisplay() {displayFrames.clear();queuedScreen=null;queuedTarget=""}
    private fun queueDisplay(next: AppState) {
        val target=frameTarget(next)
        if(next.screen==null || (displayedTarget.isNotEmpty() && displayedTarget!=target)) {
            cancelDisplay();displayedTarget="";mutableTerminal.value=null;mutableDisplayLayout.value=TerminalDisplayLayout(target=target)
        }
        if(target==displayedTarget && next.screen==mutableTerminal.value) {displayFrames.clear();queuedScreen=null;queuedTarget="";return}
        if(target==queuedTarget && next.screen==queuedScreen) return
        if(next.screen!=null && foreground && visible && !navigationRequest.pending) {
            queuedScreen=next.screen;queuedTarget=target
            displayFrames.offer(DisplayFrame(target,next.screen,"$handle.${next.revision}"))
        }
    }
    // Compose observes geometry/scroll affordances; live pixels are pushed to
    // the Android view. This snapshot is only for mounting/previews.
    fun screenForLayout(layout: TerminalDisplayLayout): TerminalScreen? =
        mutableTerminal.value.takeIf {layout.hasScreen && layout.target==displayedTarget}
    internal fun unbindTerminalView(view: TerminalView) {
        if(boundView?.get() !== view) return
        boundView=null;boundTarget="";boundInteractive=false
        resizeJob?.cancel()
    }
    fun bindTerminalView(block: String,view: TerminalView,interactive: Boolean): Boolean {
        val current=state.value
        val live=current.selectedBlock.ifBlank {if(current.phase=="preview") "preview" else ""}
        if(block!=live) return false
        view.onImeSubmit = {
            if (boundView?.get() === view && boundInteractive && boundTarget == frameTarget(state.value)) {
                sendInput(TerminalInput.key("enter"), submit = true)
            }
        }
        view.onSemanticCopy={frame,col,row,output->
            val active=state.value
            if(!visible || !foreground || navigationRequest.pending || active.selectedBlock!=block) false
            else command("copy_semantic","session" to active.selectedSession,"block" to block,
                "navigationId" to active.navigationId,"connectionEpoch" to active.connectionEpoch,
                "columns" to frame.columns,"rows" to frame.rows,"scrollTotal" to frame.scroll.total,
                "scrollOffset" to frame.scroll.offset,"viewport" to frame.plainText(),"col" to col,"row" to row,"output" to output)
        }
        view.onLongSelection={selected,share->
            val active=state.value
            fun end(point: TerminalSelection.Point,text: String?)=org.json.JSONObject().put("row",selected.frame.scroll.offset+point.row)
                .put("col",point.column).putOpt("text",text)
            if(!visible || !foreground || navigationRequest.pending || active.selectedBlock!=block) false
            else command("select_text","session" to active.selectedSession,"block" to block,
                "navigationId" to active.navigationId,"connectionEpoch" to active.connectionEpoch,"columns" to selected.frame.columns,
                "all" to selected.whole,"from" to end(selected.first,selected.firstText),"to" to end(selected.last,selected.lastText),"share" to share)
        }
        view.allowPictureTaps=current.programs[block]?.kind==ProgramKind.CODEX
        view.allowHiddenCursorInput=current.programs[block]?.supportsHiddenCursorInput==true
        view.onCursorTap={
            val active=state.value
            // Program identity must be live, not the last-known chrome cache.
            if(visible && foreground && active.connected && active.controlled && !active.creating && !navigationRequest.pending &&
                active.selectedBlock==block && active.programs[block]?.supportsHiddenCursorInput==true) view.keyboard()
        }
        boundTarget=frameTarget(current);boundView=java.lang.ref.WeakReference(view);boundInteractive=interactive
        val latest=mutableTerminal.value.takeIf {displayedTarget==boundTarget} ?: return false
        view.presentFrame(latest,displayedToken)
        return true
    }
    var screenDimensions by mutableStateOf<Pair<Int,Int>?>(null)
        private set
    var keyboardRequest by mutableStateOf("")
        private set
    var hasScreen by mutableStateOf(false)
        private set
    private var controlState by mutableStateOf(ModifierKeyState())
    private var altState by mutableStateOf(ModifierKeyState())
    private var shiftState by mutableStateOf(ModifierKeyState())
    val controlModifier: Boolean get() = controlState.active
    val altModifier: Boolean get() = altState.active
    val shiftModifier: Boolean get() = shiftState.active
    val controlUsed: Boolean get() = controlState.used
    var navigationRequest by mutableStateOf(NavigationRequest())
        private set
    private val workspace=SavedWorkspace(preferences,savedEndpoint)
    private val presentation=SavedWorkspacePresentation(preferences,savedEndpoint)
    private val sessionOrder=SavedSessionOrder(preferences,savedEndpoint)
    private val navigation=workspace.navigation
    private var restoreWorkspace=true
    internal var lastUpdateMs = 0L
        private set
    internal var endedSession: String? by mutableStateOf(null)
        private set
    internal fun rememberedPane(session: String, tab: String) = navigation.rememberedPane(session, tab)
    internal val rememberedLabel get() = workspace.label
    internal val reopenPane get() = workspace.focused && workspace.session.isNotBlank()
    internal fun rememberFocus(focused: Boolean) { workspace.focused = focused }
    internal var restoringPane by mutableStateOf(false)
        private set
    private var creationSerial = 0L
    private var pendingCreation by mutableStateOf<Long?>(null)
    internal val openingSession get() = pendingCreation != null

    internal fun dismissUnconfirmedInput(current: AppState) {
        val epoch = current.uncertainInput ?: return
        command("dismiss_uncertain", "connectionEpoch" to epoch,
            "session" to current.selectedSession, "block" to current.selectedBlock)
    }

    // JNI can refuse admission before the native actor sees the paste.
    private var refusedPasteTarget by mutableStateOf<String?>(null)
    internal fun pasteRejected(current: AppState) =
        current.pasteRejected || (refusedPasteTarget != null && refusedPasteTarget == imageInputTarget())

    internal fun dismissRejectedPaste(current: AppState) {
        if (current.pasteRejected) command("dismiss_paste", "connectionEpoch" to current.connectionEpoch,
            "session" to current.selectedSession, "block" to current.selectedBlock, "navigationId" to current.navigationId)
        refusedPasteTarget = null
    }

    private fun updateRecovery(old: AppState, next: AppState) {
        if (!next.connected || (pendingCreation == next.creationId &&
            (next.panePresented || next.error.isNotBlank() || next.selectedBlock.isBlank()))) {
            pendingCreation = null
        }
        if (next.connected && next.selectedSession.isNotBlank()) endedSession = null
        if (next.connected && next.selectedSession.isBlank() && !next.creating &&
            (!navigationRequest.pending || next.staleSession == navigationRequest.session)) {
            val missing = next.staleSession.ifBlank {
                workspace.session.takeIf { restoringPane && it.isNotBlank() && next.sessions.none { item -> item.id == it } }.orEmpty()
            }
            if (missing.isNotBlank() && endedSession == null) {
                endedSession = old.sessions.firstOrNull { it.id == missing }?.label ?: workspace.label
                workspace.forgetSession(missing)
            }
        }
        if (next.connected && !next.creating && !navigationRequest.pending &&
            (next.panePresented || endedSession != null || next.sessions.isEmpty() ||
                next.error.isNotBlank() || next.awaitingPaneSelection ||
                (next.selectedSession.isNotBlank() && next.selectedBlock.isBlank() && next.windows.none { it.visiblePanes().isNotEmpty() }))) {
            restoringPane = false
        }
        if (next.restoringStream || !next.connected || openingSession || next.activeBlock?.details?.renderable == false) suspendInput()
    }

    private fun suspendInput() {
        if (!boundInteractive) return
        boundInteractive = false
        boundView?.get()?.let { view ->
            view.interactive = false
            view.controlled = false
            view.hideKeyboard()
        }
        cancelKeyRepeats()
        keyboardRequest = ""
        resizeJob?.cancel()
    }
    private val activation=PaneActivation()
    private var navigationSerial = 0L
    private var keyEpoch by mutableStateOf(0L)
    fun cancelKeyRepeats() {keyEpoch++}
    internal val selectionVersion: Long get()=navigationSerial
    internal fun imageInputTarget(): String = "$navigationSerial:${state.value.connectionEpoch}:${state.value.selectedSession}:${state.value.selectedBlock}"
    fun keyTarget(): String = "$keyEpoch:$navigationSerial:${state.value.selectedSession}:${state.value.selectedBlock}"
    fun keyForTarget(name: String,target: String) {
        if(target==keyTarget()) type(TerminalInput.key(name))
    }
    internal fun macroForTarget(macro: FnMacro, target: String) {
        if (target != keyTarget()) return
        val input = FnMacroConfig.terminalInput(macro.sequence) ?: return
        sendInput(input, applyModifiers = false)
    }
    internal fun toolbarEnter(action: ToolbarEnterAction, target: String) {
        if (target != keyTarget()) return
        sendInput(action.input, submit = action != ToolbarEnterAction.NEWLINE)
    }
    private var seen=runCatching {JSONObject(preferences.getString("activity_seen:$savedEndpoint","{}").orEmpty())}.getOrDefault(JSONObject())
    private var deferredTheme: TerminalPalette? = null
    internal var reviewing = false
        set(value) {
            if (value == field) return
            field = value
            if (value) detachInput() else {
                deferredTheme?.let(::updateTerminalTheme)
                if (foreground && restoreWorkspace) openPreferredTerminal()
            }
        }
    private var openSerial = 0L
    internal suspend fun verifyOpen(epoch: Long, id: String): Long? {
        val nonce = ++openSerial
        if (!foreground || !command("client_check","connectionEpoch" to epoch,"callId" to id,"nonce" to nonce))
            return null
        val checked = state.first { value ->
            !value.connected || value.connectionEpoch != epoch ||
                value.requests.none { it.id == id && it.verified != nonce }
        }
        return nonce.takeIf {
            foreground && checked.connected && checked.connectionEpoch == epoch &&
                checked.requests.any { it.id == id && it.verified == nonce }
        }
    }
    internal fun respond(epoch: Long, id: String, result: JSONObject?, refusal: String?, nonce: Long): Boolean {
        val current = state.value
        if (!foreground || !current.connected || epoch != current.connectionEpoch || current.requests.none { it.id == id }) return false
        val payload = when {
            refusal != null -> "error" to refusal
            result != null -> "result" to result
            else -> "result" to JSONObject.NULL
        }
        return command("client_reply", "connectionEpoch" to epoch, "callId" to id, "nonce" to nonce, payload)
    }
    internal fun watchActivity(open: Boolean) = command("activity", "open" to open)
    fun isActivitySeen(record: ActivityRecord)=record.attentionKey.isNotBlank() && seen.optString(record.attentionKey)==record.attentionVersion
    fun syncAttentionSeen() {
        val disk=runCatching {JSONObject(preferences.getString("activity_seen:$savedEndpoint","{}").orEmpty())}.getOrDefault(JSONObject())
        if(disk.toString()!=seen.toString()) {
            seen=disk
            command("activity_seen","items" to seen)
        }
    }
    fun markActivitySeen(records: List<ActivityRecord>) {
        for(record in records) if(record.attentionKey.isNotBlank() && record.attentionVersion.isNotBlank()) seen.put(record.attentionKey,record.attentionVersion)
        saveAttentionSeen()
    }
    private fun saveAttentionSeen() {
        if(seen.length()>2048) {val keys=seen.keys().asSequence().toList();keys.take(keys.size-2048).forEach {seen.remove(it)}}
        preferences.edit {putString("activity_seen:$savedEndpoint",seen.toString())};command("activity_seen","items" to seen)
    }
    fun retryNow(scheduled: Boolean = false) {
        if (!foreground || savedEndpoint.isBlank()) return
        val current = state.value
        if (scheduled && !canRetryServer(current.phase, current.retryAtMs)) return
        cancelKeyRepeats()
        resizeJob?.cancel()
        activation.resume()
        command("retry", "scheduled" to scheduled)
    }
    fun networkChanged(change: NetworkChange) {
        if(foreground && (!change.available || change.reroute || !state.value.connected)) {cancelKeyRepeats();resizeJob?.cancel();command("network","online" to change.available,"force" to change.reroute)}
    }
    private var handle = 0L
    private var resizeJob: Job? = null
    private var lastSize = 0 to 0
    private val foregroundState=MutableStateFlow(true)
    private var foreground: Boolean
        get()=foregroundState.value
        set(value) {foregroundState.value=value}
    @Volatile private var closed = false
    @Volatile var visible = true
        set(value) {if(field!=value){field=value;if(!value) {pendingTabOrder=null;pendingPaneOrder=null;cancelDisplay();resetModifiers();cancelKeyRepeats();resizeJob?.cancel()} else {activation.navigate();queueDisplay(state.value)};command("visibility","visible" to value)}}
    private var pollJob: Job? = null

    init {
        try {
            handle = NativeBridge.create()
            check(handle != 0L) { "Could not start native terminal" }
            command("activity_seen","items" to seen)
            pollJob = scope.launch(Dispatchers.IO) {
                val decoder=TerminalUpdates()
                while (!closed) {
                    if (!foreground) foregroundState.first {it}
                    val update=NativeBridge.awaitUpdate(handle,decoder.revision,0)
                    if(update<0) break
                    if(update>decoder.revision) {
                        try {
                            android.os.Trace.beginSection("Concertina.decodeUpdate")
                            val decoded=try {decoder.decodeUpdate(NativeBridge.readUpdate(handle,decoder.revision))} finally {android.os.Trace.endSection()}
                            android.os.Trace.beginSection("Concertina.ready.$handle.${decoder.revision}");android.os.Trace.endSection()
                            withContext(Dispatchers.Main.immediate) {
                                val next=when(decoded) {
                                    is TerminalUpdate.PaneFrames -> {
                                        android.os.Trace.beginSection("Concertina.previewCache")
                                        try {paneFrames=updatePaneFrames(paneFrames,decoded.frames)} finally {android.os.Trace.endSection()}
                                        return@withContext
                                    }
                                    is TerminalUpdate.Full -> decoded.state
                                }
                                navigationRequest = navigationRequest.acknowledge(next)
                                pendingSwipeHistory?.let { (intent, origin, apply) ->
                                    if (navigationRequest.id != intent.id || !navigationRequest.pending) {
                                        pendingSwipeHistory = null
                                        if (navigationRequest.id == intent.id && next.navigationId == intent.id && next.error.isBlank() && next.connected &&
                                            next.selectedSession == intent.session && next.selectedBlock == intent.block && next.panePresented &&
                                            origin != next.selectedSession) apply(origin)
                                    }
                                }
                                pendingTabOrder=pendingTabOrder?.keepFor(next)
                                pendingPaneOrder=pendingPaneOrder?.keepFor(next)
                                clipboardDelivery.deliver(next,visible && foreground && !reviewing && !navigationRequest.pending,
                                    NetworkSettings.remoteClipboardAllowed(savedEndpoint))?.let {serial->
                                    command("clipboard_consumed","serial" to serial)
                                }
                                val old=state.value
                                if(old.selectedSession!=next.selectedSession) presentation.flush()
                                if(old.connectionEpoch!=next.connectionEpoch) {
                                    activation.resume();cancelKeyRepeats();resetModifiers()
                                    navigationRequest=NavigationRequest();restoreWorkspace=true
                                }
                                updateRecovery(old, next)
                                val endedSession=next.staleSession.takeIf {it.isNotBlank() && it!=old.staleSession}
                                if(endedSession!=null) {
                                    workspace.forgetSession(endedSession)
                                    if(lastSessionId==endedSession) {
                                        lastSessionId=""
                                        preferences.edit {remove("last_session:${next.endpoint}")}
                                    }
                                    if(navigationRequest.session==endedSession ||
                                        (navigationRequest.session==null && next.selectedSession.isBlank())) {
                                        navigationRequest=NavigationRequest()
                                    }
                                }
                                android.os.Trace.beginSection("Concertina.previewCache")
                                try {
                                    paneFrames = when {
                                        endedSession != null -> emptyMap()
                                        old.selectedSession != next.selectedSession || old.connectionEpoch != next.connectionEpoch -> updatePaneFrames(emptyMap(), next.previewFrames)
                                        else -> updatePaneFrames(paneFrames,old,next)
                                    }
                                } finally {android.os.Trace.endSection()}
                                if(!restoreWorkspace && next.selectedSession.isNotBlank() && next.selectedSession!=state.value.selectedSession &&
                                    (navigationRequest.session==null || navigationRequest.session==next.selectedSession)) {
                                    val old=state.value.selectedSession
                                    if(old.isNotBlank() && !navigationRequest.pending) {
                                        lastSessionId=old
                                        preferences.edit {putString("last_session:${next.endpoint}",old)}
                                    }
                                    workspace.selectSession(next.selectedSession)
                                }
                                if(old.controlled!=next.controlled || old.selectedBlock!=next.selectedBlock || old.phase!=next.phase) cancelKeyRepeats()
                                if(!next.controlled || old.selectedBlock!=next.selectedBlock) resetModifiers()
                                publishActivityState(next)
                                queueDisplay(next)
                                hasSemanticPrompts=next.screen?.hasSemanticPrompt==true
                                hasScreen=next.screen!=null
                                screenDimensions=next.screen?.let {it.columns to it.rows}

                                if (!reviewing) {
                                    openPreferredTerminal()
                                    rememberCurrentTerminal()
                                    claimActivePane()
                                }
                            }
                        } catch (error: Exception) {
                            withContext(Dispatchers.Main.immediate) {
                                navigationRequest = NavigationRequest()
                                setState(state.value.copy(error = "Could not read terminal state: ${error.message}", errorCommand = ""))
                            }
                        }
                    }

                }
            }
        } catch (error: Throwable) {
            setState(AppState(phase = "error", error = "Native terminal could not start: ${error.message}"))
        }
    }
    private var rawActivityState: AppState?=null
    private val retryFromNotification = { retryNow(scheduled = true) }
    fun alertFeed(): BackgroundAlerts.Feed? {
        val current = state.value
        // The foreground client owns any pending handshake, including its retry timer.
        if (current.phase in listOf("connecting", "reconnecting", "offline")) {
            return BackgroundAlerts.Feed(savedEndpoint, emptyList(), false, current.phase,
                current.retryAtMs, current.retryCount, retryFromNotification)
        }
        return rawActivityState?.takeIf {
            it.connected && current.connected && it.activityInitialized && it.activityError.isBlank()
        }?.let { BackgroundAlerts.Feed(savedEndpoint,it.activity,!it.activityPartial) }
    }
    private var policyInput: List<ActivityRecord>?=null
    private var policyOutput: List<ActivityRecord> = emptyList()
    private var policyEnabled=false
    private var policyForeground=false
    private var inferredBlocks: Set<String> = emptySet()
    internal fun refreshActivityPolicy() {policyInput=null;rawActivityState?.let {publishActivityState(state.value.copy(activity=it.activity,workingBlocks=it.workingBlocks))}}
    private fun publishActivityState(raw: AppState) {
        rawActivityState=raw
        val enabled=preferences.getBoolean(CodexAttentionPolicy.ENABLED,false)
        if(policyInput!==raw.activity || policyEnabled!=enabled || policyForeground!=foreground) {
            policyInput=raw.activity;policyEnabled=enabled;policyForeground=foreground
            policyOutput=CodexAttentionPolicy.apply(preferences,savedEndpoint,raw.activity,foreground)
            inferredBlocks=policyOutput.filter {it.state==ActivityState.BLOCKED && it.codexTitleAttention}.map {it.block}.toSet()
        }
        val stableSessions = sessionOrder.stabilize(raw.sessions, raw.connected)
        val stableRaw = if (stableSessions === raw.sessions) raw else raw.copy(sessions = stableSessions)
        val value=if(policyOutput===stableRaw.activity && inferredBlocks.isEmpty()) stableRaw else stableRaw.copy(activity=policyOutput,
            workingBlocks=if(inferredBlocks.isEmpty()) stableRaw.workingBlocks else stableRaw.workingBlocks-inferredBlocks)
        mutableState.value=value
        mutableChrome.value=presentation.chrome(value)
    }
    private fun setState(next: AppState) {mutableState.value=next;mutableChrome.value=presentation.chrome(next)}
    private fun command(type: String, vararg args: Pair<String, Any>): Boolean {
        if (handle == 0L) return false
        if (reviewing && type in listOf("input","paste","click","wheel","take","resize","mirror","theme")) return false
        val request = JSONObject().put("type", type)
        args.forEach { (key, value) -> request.put(key, value) }
        val error = NativeBridge.command(handle, request.toString())
        if (error.isNotEmpty()) {
            navigationRequest = NavigationRequest()
            pendingTabOrder=null;pendingPaneOrder=null
            setState(state.value.copy(error=error, errorCommand=type))
            return false
        }
        return true
    }
    /** A pane shown beside the focused one in the multi-pane layout, and the grid that fits it. */
    private fun resetModifiers() {
        controlState = ModifierKeyState()
        altState = ModifierKeyState()
        shiftState = ModifierKeyState()
    }
    fun connect(server: String,online: Boolean?=null) {
        restoreWorkspace=true
        restoringPane = reopenPane
        endedSession = null
        lastUpdateMs = 0L
        pendingTabOrder=null;pendingPaneOrder=null
        cancelDisplay();cancelKeyRepeats();resizeJob?.cancel();activation.navigate()
        resetModifiers()
        val value = server.trim()
        navigationRequest = NavigationRequest()
        keyboardRequest=""
        paneFrames=emptyMap()
        lastSessionId=preferences.getString("last_session:$value","").orEmpty()
        preferences.edit { putString("endpoint", value) }
        val target = if (restoringPane && value == savedEndpoint) navigation.startupTarget(workspace.session) else null
        if(command("connect", "server" to value, "online" to (online != false),
                "restoreSession" to target?.session.orEmpty(), "restoreBlock" to target?.block.orEmpty())) {
            setState(AppState(phase="connecting",endpoint=value))
        }
    }
    fun disconnect() { pendingTabOrder=null;pendingPaneOrder=null;cancelDisplay();cancelKeyRepeats();resetModifiers(); navigationRequest = NavigationRequest(); command("disconnect") }
    fun preview() = command("preview")
    fun selectSession(id: String) {
        presentation.flush()
        if(id.isBlank()) return
        workspace.selectSession(id)
        if(!state.value.connected) {navigationRequest=NavigationRequest();restoreWorkspace=true;return}
        restoreWorkspace=false
        if (id == (navigationRequest.session ?: state.value.selectedSession)) return
        pendingTabOrder=null;pendingPaneOrder=null
        val old=navigationRequest.session ?: state.value.selectedSession
        if(old.isNotBlank() && old!=id) {
            lastSessionId=old
            preferences.edit { putString("last_session:${state.value.endpoint}",old) }
        }
        cancelDisplay();cancelKeyRepeats();resizeJob?.cancel();activation.navigate()
        navigationRequest = NavigationRequest(session = id, id = ++navigationSerial)
        resetModifiers();keyboardRequest=""
        command("session", "id" to id, "navigationId" to navigationRequest.id)
    }
    fun selectBlock(id: String): Boolean = selectBlock(id,null)
    fun focusPane(id: String): Boolean {
        if(id == state.value.selectedBlock && !navigationRequest.pending) activation.navigate()
        return selectBlock(id,null,restoreMinimized=true)
    }
    internal fun selectBlock(id: String,grid: Pair<Int,Int>?,keepTiled: Boolean=false,restoreMinimized: Boolean=false): Boolean {
        val current = state.value
        if(!visible || !foreground || !current.connected || current.creating) return false
        if (navigationRequest.session != null && navigationRequest.session != current.selectedSession) return false
        val needsRestore=restoreMinimized && current.windows.any { w -> w.layout.any { it.id==id && it.minimized } }
        if (id == navigationRequest.block || (id == current.selectedBlock && !navigationRequest.pending && !needsRestore)) return true
        if (current.windows.none { window -> window.blocks.any { it.id == id } }) return false
        cancelDisplay();cancelKeyRepeats();resizeJob?.cancel();activation.navigate()
        val history = currentSwipeHistory()
        navigationRequest = NavigationRequest(block = id, id = ++navigationSerial)
        pendingSwipeHistory = history?.copy(intent = navigationRequest.copy(session = current.selectedSession))
        resetModifiers();keyboardRequest=""
        restoreWorkspace=false
        workspace.remember(current.selectedSession,current.windows,id)
        if(grid!=null) lastSize=grid
        return command("block", "id" to id, "navigationId" to navigationRequest.id,"keepTiled" to keepTiled,
            "restoreMinimized" to restoreMinimized)
    }
    private data class SwipeHistory(val intent: NavigationRequest, val origin: String, val apply: (String) -> Unit)
    private var pendingSwipeHistory: SwipeHistory? = null
    // Remember the last live session, even when several swipes replace a loading destination.
    private fun currentSwipeHistory() = pendingSwipeHistory?.takeIf { it.intent.id == navigationRequest.id }

    fun openPane(session: String,block: String,requireVisibleTab: String? = null,onOpened: ((String) -> Unit)? = null): Boolean {
        val current=state.value
        if(handle == 0L || !visible || !foreground || !current.connected || current.creating) return false
        presentation.flush()
        if(requireVisibleTab == null && current.selectedSession.isNotBlank() && current.selectedSession!=session) {
            lastSessionId=current.selectedSession;preferences.edit {putString("last_session:${current.endpoint}",lastSessionId)}
        }
        cancelDisplay();cancelKeyRepeats();resizeJob?.cancel();activation.navigate();resetModifiers();keyboardRequest=""
        restoreWorkspace=false
        if (requireVisibleTab == null) workspace.request(session,block)
        val origin = currentSwipeHistory()?.origin ?: current.selectedSession
        navigationRequest=NavigationRequest(session=session,block=block,id=++navigationSerial)
        return if (requireVisibleTab == null) {
            command("session", "id" to session, "block" to block, "navigationId" to navigationRequest.id, "restoreMinimized" to true)
        } else {
            val intent = navigationRequest
            val sent = command("session", "id" to session, "block" to block, "navigationId" to intent.id, "requireVisibleTab" to requireVisibleTab)
            if (sent && onOpened != null) pendingSwipeHistory = SwipeHistory(intent, origin, onOpened)
            sent
        }
    }
    fun rememberCurrentTerminal() {
        val current=state.value
        if(current.connected && !current.creating && !restoreWorkspace && !navigationRequest.pending && current.selectedBlock.isNotBlank()) {
            workspace.remember(current.selectedSession,current.windows,current.selectedBlock)
            current.sessions.firstOrNull { it.id == current.selectedSession }?.let { workspace.rememberLabel(it.label) }
        }
    }
    fun openPreferredTerminal() {
        val current=state.value
        if(!current.connected || current.creating || navigationRequest.pending || endedSession != null || openingSession) return
        if(!restoreWorkspace && current.selectedSession.isNotBlank() && current.selectedBlock.isNotBlank()) return
        val target=workspace.target(current)
        restoreWorkspace=false
        if(target!=null) {
            if(target.session!=current.selectedSession) selectSession(target.session)
            else target.block?.let(::selectBlock)
        }
    }
    fun updateTerminalTheme(palette: TerminalPalette) {
        deferredTheme = palette.takeIf { reviewing }
        if (reviewing) return
        fun hex(color: Int) = "#%06x".format(java.util.Locale.ROOT, color and 0xffffff)
        command("theme", "args" to JSONObject()
            .put("scheme", if(palette.dark) "dark" else "light")
            .put("background", hex(palette.background)).put("foreground", hex(palette.foreground))
            .put("cursor", hex(palette.accent))
            .put("palette", org.json.JSONArray(palette.ansi.mapIndexed { index, color -> "$index=${hex(color)}" })))
    }
    fun jumpLastSession() { if(state.value.sessions.any { it.id==lastSessionId }) selectSession(lastSessionId) }
    fun refreshSessionDetails() { if(state.value.connected) command("sessions_info") }
    private var browserCatalogOpen = false
    private var swipeCatalogOpen = false
    internal fun requestPaneCatalog(open: Boolean, refresh: Boolean=false) {
        browserCatalogOpen = open
        command("pane_catalog", "open" to (open || swipeCatalogOpen), "refresh" to refresh)
    }
    internal fun watchSessionSwipeEdges(open: Boolean) {
        swipeCatalogOpen = open
        if (!browserCatalogOpen) command("pane_catalog", "open" to open)
    }
    /** Retry a missing destination on demand without opening the browser or queuing navigation. */
    internal fun refreshMissingSwipeDestination(session: String, step: Int): Boolean {
        val current = chromeState.value
        if (!swipeCatalogOpen || !current.connected || current.creating) return false
        val index = current.sessions.indexOfFirst { it.id == session }
        if (index < 0 || index + step !in current.sessions.indices) return false
        val catalog = current.paneCatalog
        if (current.paneCatalogLoading) return true
        if (catalog != null && !catalog.partial && !catalog.error) return false
        return command("pane_catalog", "open" to true, "refresh" to true)
    }
    fun renameSession(id: String,label: String): Boolean {
        val current=state.value
        if(!current.connected || current.creating || current.sessions.none {it.id==id} || sessionNameError(label)!=null) return false
        return command("rename_session","id" to id,"label" to label.trim())
    }
    private var sessionEditSerial=0L
    /** Change a terminal in a session that isn't on screen. Returns the ID its result will carry, or null. */
    internal fun editSessionTerminal(session: String,edit: TerminalEdit): Long? {
        val current=state.value
        if(!current.connected || current.creating || session==current.selectedSession || current.sessions.none {it.id==session}) return null
        val id=++sessionEditSerial
        return id.takeIf {command("edit_session_terminal","session" to session,"window" to edit.window,"id" to edit.id,"action" to edit.action,
            "label" to edit.label,"destination" to edit.destination,"before" to edit.before,
            "blocks" to org.json.JSONArray(edit.blocks),"requestId" to id)}
    }
    fun closeSession(id: String): Boolean {
        val current=state.value
        if(!current.connected || current.creating || navigationRequest.pending || current.sessions.none {it.id==id}) return false
        return command("close_session","id" to id)
    }
    fun createSession(label: String, launch: BlockLaunch? = null): Boolean {
        val name=label.trim()
        if(openingSession || !state.value.connected || state.value.restoringStream || state.value.creating ||
            navigationRequest.pending || optionalSessionNameError(name)!=null) return false
        activation.navigate();resizeJob?.cancel();cancelKeyRepeats()
        val id = ++creationSerial
        if (!command("new_session", "label" to name, "launch" to (launch?.json() ?: JSONObject.NULL), "windowsShell" to windowsShell.key, "requestId" to id)) return false
        pendingCreation = id
        suspendInput()
        restoreWorkspace = false
        resetModifiers()
        return true
    }
    fun createTab(afterTab: String? = null, shell: WindowsShell? = null): Boolean {
        val current = state.value
        if (current.connected && !current.creating && !navigationRequest.pending && current.selectedSession.isNotBlank()) {
            activation.navigate();resizeJob?.cancel();cancelKeyRepeats()
            val launch = current.newTabLaunch()
            return command("new_tab", "session" to current.selectedSession, "windowsShell" to (shell ?: windowsShell).key,
                "afterTab" to afterTab.orEmpty(), "launch" to (launch?.json() ?: JSONObject.NULL))
        }
        return false
    }
    fun createPane(anchor: String, keepTiled: Boolean = false, launch: BlockLaunch? = null): Boolean {
        val current = state.value
        if (!current.connected || current.creating || navigationRequest.pending || current.selectedSession.isBlank() ||
            current.windows.none { window -> window.blocks.any { it.id == anchor } }) return false
        activation.navigate()
        resizeJob?.cancel()
        cancelKeyRepeats()
        return command("new_pane", "launch" to (launch?.json() ?: JSONObject.NULL), "session" to current.selectedSession, "anchor" to anchor,
            "direction" to PaneSplit.preferred(preferences).direction, "keepTiled" to keepTiled,
            "windowsShell" to windowsShell.key)
    }
    fun runPaneAction(target: AppState, action: RexPaneAction): Boolean {
        val current = state.value
        if (!foreground || !visible || !current.connected || current.creating || navigationRequest.pending ||
            current.connectionEpoch != target.connectionEpoch || current.navigationId != target.navigationId ||
            current.selectedSession != target.selectedSession || current.selectedBlock != target.selectedBlock ||
            current.catalog.generation != target.catalog.generation) return false
        val block = current.activeBlock ?: return false
        if (action !in current.catalog.forBlock(block.details) || action.restart.isBlank() && !current.controlled) return false
        return command("pane_action", "session" to target.selectedSession, "block" to target.selectedBlock,
            "navigationId" to target.navigationId, "connectionEpoch" to target.connectionEpoch,
            "generation" to target.catalog.generation, "action" to action.id,
            "restart" to (action.restart.takeIf(String::isNotBlank) ?: JSONObject.NULL))
    }
    fun closePane(session: String,id: String) {
        val current=state.value
        if(current.connected && !current.creating && !navigationRequest.pending && session==current.selectedSession) {
            if(id==current.selectedBlock) {activation.navigate();resizeJob?.cancel();cancelKeyRepeats();resetModifiers();keyboardRequest=""}
            command("close_pane","session" to session,"id" to id)
        }
    }
    fun closeTab(session: String,id: String,blocks: List<String>) {
        val current=state.value
        if(current.connected && !current.creating && !navigationRequest.pending && session==current.selectedSession) {
            if(current.selectedBlock in blocks) {activation.navigate();resizeJob?.cancel();cancelKeyRepeats();resetModifiers();keyboardRequest=""}
            command("close_tab","session" to session,"id" to id,"blocks" to org.json.JSONArray(blocks))
        }
    }
    internal fun watchProgramResume(target: AppState, watch: Boolean) = watchPane("program_resume", target, watch)
    internal fun watchPorts(target: AppState, watch: Boolean) = watchPane("ports", target, watch)

    private fun watchPane(type: String, target: AppState, watch: Boolean) {
        command(type, "watch" to watch, "session" to target.selectedSession,
            "block" to target.selectedBlock, "connectionEpoch" to target.connectionEpoch,
            "navigationId" to target.navigationId)
    }

    internal fun undoClose(serial: Long) {
        val current=state.value
        if(!visible || !foreground || !current.connected || current.creating || navigationRequest.pending ||
            current.undoClose?.serial!=serial) return
        activation.navigate();resizeJob?.cancel();cancelKeyRepeats()
        resetModifiers();keyboardRequest=""
        command("undo_close","serial" to serial,"session" to current.selectedSession,
            "connectionEpoch" to current.connectionEpoch,"navigationId" to current.navigationId)
    }
    fun refresh() = command("refresh")
    fun claimActivePane() {
        val current=state.value
        if(!reviewing && !restoreWorkspace && activation.shouldTake(current,navigationRequest,
            visible && foreground && boundInteractive && boundTarget==frameTarget(current) && boundView?.get()?.isAttachedToWindow==true,lastSize)) sendTake(current)
    }
    private fun sendTake(current: AppState) = command("take","session" to current.selectedSession,"block" to current.selectedBlock,
        "navigationId" to current.navigationId,"columns" to lastSize.first,"rows" to lastSize.second)
    fun takeControl(showKeyboard: Boolean=true) {
        val current=state.value
        if(visible && current.connected && !current.restoringStream && !current.creating && !navigationRequest.pending && current.activeBlock?.details?.renderable == true) {
            if(showKeyboard) keyboardRequest=current.selectedBlock
            sendTake(current)
        }
    }
    fun keyboardShown() {keyboardRequest=""}
    fun click(col: Int,row: Int,cw: Int,ch: Int) {
        flushImeComposition()
        val current=state.value
        if(visible && foreground && current.connected && current.controlled && !current.creating && !navigationRequest.pending && current.screen?.mouseTracking==true)
            command("click","session" to current.selectedSession,"block" to current.selectedBlock,"navigationId" to current.navigationId,
                "connectionEpoch" to current.connectionEpoch,"col" to col,"row" to row,"cw" to cw,"ch" to ch)
    }
    fun wheel(lines: Int,col: Int,row: Int,cw: Int,ch: Int) {
        val current=state.value
        if(visible && foreground && !openingSession && current.connected && !current.restoringStream && !current.creating && !navigationRequest.pending && current.screen!=null)
            command("wheel","session" to current.selectedSession,"block" to current.selectedBlock,
                "navigationId" to current.navigationId,"connectionEpoch" to current.connectionEpoch,
                "lines" to lines,"col" to col,"row" to row,"cw" to cw,"ch" to ch,"columns" to lastSize.first,"rows" to lastSize.second)
    }
    fun releaseControl() { activation.release();resizeJob?.cancel();cancelKeyRepeats();resetModifiers();keyboardRequest=""; if(state.value.selectedBlock.isNotBlank()) command("release") }
    internal fun detachInput() {
        boundView?.get()?.let { view ->
            view.interactive = false
            view.controlled = false
            unbindTerminalView(view)
        }
        cancelKeyRepeats()
        resetModifiers()
        keyboardRequest = ""
        resizeJob?.cancel()
        command("detach_input")
    }

    fun pause() {
        suspendInput()
        presentation.flush()
        pendingCreation=null
        pendingTabOrder=null;pendingPaneOrder=null
        cancelDisplay();cancelKeyRepeats()
        navigationRequest = NavigationRequest()
        foreground = false; resizeJob?.cancel(); resetModifiers();keyboardRequest=""
        setState(state.value.copy(controlled = false, phase = if (state.value.connected) "paused" else state.value.phase))
        command("pause")
    }
    fun resume(online: Boolean? = null) {
        if(foreground) return
        policyInput=null
        activation.resume()
        restoreWorkspace=true
        foreground=true
        command("resume", "online" to (online != false))
    }
    fun toggleControl() { controlState = ModifierKeyState(latched = !controlModifier) }
    fun toggleAlt() { altState = ModifierKeyState(latched = !altModifier) }
    fun toggleShift() { shiftState = ModifierKeyState(latched = !shiftModifier) }
    fun pressCtrl() { controlState = controlState.press() }
    fun releaseCtrl(cancelled: Boolean) { controlState = controlState.release(cancelled) }
    fun pressAlt() { altState = altState.press() }
    fun releaseAlt(cancelled: Boolean) { altState = altState.release(cancelled) }
    fun pressShift() { shiftState = shiftState.press() }
    fun releaseShift(cancelled: Boolean) { shiftState = shiftState.release(cancelled) }
    fun controlShortcut(keys: String,target: String=keyTarget()) {
        if(target!=keyTarget() || !visible || !state.value.controlled || state.value.creating || navigationRequest.pending) return
        val input=runCatching {ControlShortcutConfig.decode(keys)}.getOrNull() ?: return
        resetModifiers();type(input)
    }
    private fun flushImeComposition() {
        val view=boundView?.get() ?: return
        val control=controlState;val alt=altState;val shift=shiftState
        resetModifiers()
        try {view.flushComposingText()} finally {controlState=control;altState=alt;shiftState=shift}
    }
    fun type(text: String) = sendInput(text)

    private fun sendInput(text: String, submit: Boolean = false, applyModifiers: Boolean = true) {
        if (reviewing || pasteRejected(state.value)) return
        if (!visible || !foreground || openingSession || !state.value.connected || !state.value.controlled || state.value.creating || navigationRequest.pending || text.isEmpty()) return
        flushImeComposition()
        val hideKeyboard = submit && !controlModifier && !altModifier && !shiftModifier &&
            preferences.getBoolean(HIDE_KEYBOARD_AFTER_SENDING, false)
        val input = if (applyModifiers) TerminalInput.modified(text, controlModifier, altModifier, shiftModifier) else text
        controlState = controlState.consume()
        altState = altState.consume()
        shiftState = shiftState.consume()
        keyboardRequest=""
        val sent = command("input", "text" to input,"session" to state.value.selectedSession,"block" to state.value.selectedBlock,"navigationId" to state.value.navigationId,"connectionEpoch" to state.value.connectionEpoch)
        if (sent && hideKeyboard) boundView?.get()?.hideKeyboard()
    }
    fun scrollPrompt(direction: Int) {
        val current=state.value
        if(visible && foreground && !navigationRequest.pending && current.screen!=null) command("scroll_prompt",
            "session" to current.selectedSession,"block" to current.selectedBlock,"navigationId" to current.navigationId,
            "connectionEpoch" to current.connectionEpoch,"direction" to direction.coerceIn(-1,1))
    }
    /** Stream the other panes of a split at the size each has on this screen. */
    internal fun mirror(session: String,window: String,panes: List<Pair<String,Pair<Int,Int>>>) {
        if(session.isBlank()) return
        command("mirror","session" to session,"window" to window,"panes" to org.json.JSONArray(panes.map {(block,size)->
            org.json.JSONObject().put("block",block).put("columns",size.first).put("rows",size.second)
        }))
    }
    internal fun scrollMirror(window: String,block: String,lines: Int) {
        val current=state.value
        if(!navigationRequest.pending) command("scroll","mirror" to true,"session" to current.selectedSession,"window" to window,"block" to block,
            "navigationId" to current.navigationId,"connectionEpoch" to current.connectionEpoch,"lines" to lines)
    }
    private fun findCommand(type: String,vararg args: Pair<String,Any>) {
        val current=state.value
        if(visible && !navigationRequest.pending && current.selectedBlock.isNotBlank()) command(type,"session" to current.selectedSession,
            "block" to current.selectedBlock,"navigationId" to current.navigationId,"connectionEpoch" to current.connectionEpoch,*args)
    }
    internal fun find(query: String)=findCommand("find","query" to query)
    internal fun findStep(older: Boolean)=findCommand("find_step","older" to older)
    fun scroll(lines: Int) {if(!navigationRequest.pending && state.value.screen!=null) command("scroll","block" to state.value.selectedBlock,"lines" to lines)}
    fun scrollToBottom() {if(!navigationRequest.pending && state.value.screen!=null) command("scroll","block" to state.value.selectedBlock,"bottom" to true)}
    fun paste(text: String) = paste(text, 0L)
    private fun paste(text: String, promptId: Long) {
        val current = state.value
        if (reviewing || !visible || !foreground || openingSession || !current.connected || current.creating ||
            !current.controlled || navigationRequest.pending || pasteRejected(current)) return
        flushImeComposition()
        if (!command("paste", "text" to text, "promptId" to promptId, "session" to current.selectedSession, "block" to current.selectedBlock,
                "navigationId" to current.navigationId, "connectionEpoch" to current.connectionEpoch)) {
            refusedPasteTarget = imageInputTarget()
        }
    }
    /**
     * Pastes [text], then presses Enter on its own so a program can tell the two apart.
     * The engine drops that Enter if it refuses the paste.
     */
    internal fun sendPrompt(text: String, submit: Boolean, promptId: Long): Boolean {
        val current = state.value
        if (reviewing || !visible || !foreground || openingSession || !current.connected || current.creating ||
            !current.controlled || navigationRequest.pending || pasteRejected(current)) return false
        resetModifiers()
        if (text.isNotEmpty()) {
            paste(text, promptId)
            if (pasteRejected(state.value)) return false
        }
        if (submit) {
            val target = imageInputTarget()
            scope.launch {
                if (text.isNotEmpty()) delay(PromptSubmitDelay)
                if (target == imageInputTarget()) sendInput(TerminalInput.key("enter"), submit = true, applyModifiers = false)
            }
        }
        return true
    }
    fun resize(columns: Int, rows: Int) {
        resize(columns, rows, settleMillis = 150)
    }
    internal fun cancelResizeForIme() {resizeJob?.cancel()}
    internal fun resizeAfterIme(columns: Int, rows: Int) {
        resize(columns, rows, settleMillis = 0)
    }
    private fun resize(columns: Int, rows: Int, settleMillis: Long) {
        val size = terminalResizeGrid(columns, rows)
        lastSize = size
        resizeJob?.cancel()
        claimActivePane()
        val current=state.value
        if (reviewing || !visible || !foreground || !current.controlled || navigationRequest.pending) return
        resizeJob = scope.launch {
            if (settleMillis > 0) delay(settleMillis)
            val latest=state.value
            if(reviewing || !visible || !foreground || !latest.controlled || navigationRequest.pending || lastSize!=size ||
                frameTarget(latest)!=frameTarget(current) || boundTarget!=frameTarget(current) || boundView?.get()?.isAttachedToWindow!=true) return@launch
            command("resize", "session" to latest.selectedSession,"block" to latest.selectedBlock,"navigationId" to latest.navigationId,
                "columns" to size.first, "rows" to size.second)
        }
    }
    fun close() {
        presentation.flush()
        cancelDisplay()
        closed=true;pollJob?.cancel();resizeJob?.cancel()
        if (handle != 0L) NativeBridge.destroy(handle)
        handle = 0
    }
}

private const val PromptSubmitDelay = 80L

internal fun terminalResizeGrid(columns: Int, rows: Int): Pair<Int, Int> = columns.coerceIn(1, 512) to rows.coerceIn(1, 256)
