package io.github.r1x1.concertina


import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.ui.platform.LocalContext
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val model: RexModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The manifest keeps phones upright. Tablets and open foldables follow the way they are held.
        requestedOrientation = if (resources.configuration.smallestScreenWidthDp >= 600) ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        // A restored activity gets its first intent again. That share was already handled.
        if (savedInstanceState != null && intent?.isShare() == true) intent.action = null
        consumeAlert(intent)
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),navigationBarStyle=SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            val dark=when(model.appearance) {Appearance.SYSTEM->isSystemInDarkTheme();Appearance.DARK->true;Appearance.LIGHT->false}
            val immersive=model.immersiveStatusBar
            LaunchedEffect(immersive) {window.applyImmersiveStatusBar(immersive)}
            SideEffect {WindowCompat.getInsetsController(window,window.decorView).apply {
                isAppearanceLightStatusBars=!dark
                isAppearanceLightNavigationBars=!dark
            }}
            CompositionLocalProvider(LocalImmersiveStatusBar provides immersive) {
                ConcertinaTheme(dark,model.theme(dark)) {ConcertinaApp(model)}
            }
        }
    }
    private fun consumeAlert(intent: Intent?) {
        if (intent?.isShare() == true) {
            model.receiveShare(intent.sharedText(), intent.sharedFiles(packageName))
            intent.action = null
            intent.replaceExtras(Bundle())
            return
        }
        val data=intent?.data
        val action=intent?.action
        val alert=AlertDestinations(BackgroundAlerts.preferences(this)).consume(data)
        if(alert!=null) {
            model.openAlert(alert)
            intent?.data=null
            return
        }
        when(action) {
            BackgroundAlerts.ACTION_OPEN_MONITOR -> {
                model.pendingNotificationRoute=RexModel.NotificationRoute.WORKSPACE
                intent.action=null
            }
            BackgroundAlerts.ACTION_OPEN_ALERT_SETTINGS -> {
                model.pendingNotificationRoute=RexModel.NotificationRoute.ALERTS
                intent.action=null
            }
            BackgroundAlerts.ACTION_OPEN_FORWARDS -> {
                model.pendingNotificationRoute=RexModel.NotificationRoute.FORWARDS
                intent.action=null
            }
        }
        intent?.data=null
    }
    override fun onNewIntent(intent: Intent) {super.onNewIntent(intent);consumeAlert(intent)}
    override fun onWindowFocusChanged(hasFocus: Boolean) {super.onWindowFocusChanged(hasFocus);model.windowFocusChanged(hasFocus)}
    override fun onStart(){super.onStart();BackgroundAlerts.foreground.value=true;model.resume()}
    override fun onStop() {
        model.activityStopped(isChangingConfigurations)
        super.onStop()
    }
}

@Composable internal fun ConcertinaTheme(dark: Boolean,theme: AppTheme,content: @Composable ()->Unit) {
    val colors = theme.resolveColors(dark)
    CompositionLocalProvider(LocalTerminalPalette provides colors.terminal) {
        MaterialTheme(colorScheme=colors.scheme,content=content)
    }
}

private enum class Page { WORKSPACE, PREFERENCES, APPEARANCE, FONT, KEYBOARD, CTRL, FN_MENU, FN_MACROS, ALERTS, ABOUT, SERVERS, SERVER_EDITOR, FORWARDS, FILES, NETWORK, SSH, SHARE }

@Composable internal fun ConcertinaApp(model: RexModel) {
    ProvideFileHandling(model) {
        FloatingNoticeLayer { ConcertinaContent(model) }
    }
}

@Composable private fun ConcertinaContent(model: RexModel) {
    val context=LocalContext.current
    var networkAction by remember {mutableStateOf<(() ->Unit)?>(null)}
    var networkDenied by remember {mutableStateOf<(() ->Unit)?>(null)}
    val localNetwork=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {granted->
        val action=networkAction;val denied=networkDenied;networkAction=null;networkDenied=null
        if(granted) action?.invoke() else denied?.invoke()
    }
    DisposableEffect(Unit) {onDispose {networkDenied?.invoke();networkAction=null;networkDenied=null}}
    fun withUploadNetwork(action: ()->Unit,onDenied: ()->Unit={model.images.notice="Allow local network access to connect to Rex."}) {
        if(Build.VERSION.SDK_INT>=37 && context.checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK")!=PackageManager.PERMISSION_GRANTED) {
            if(networkAction!=null) {onDenied();return}
            networkAction=action;networkDenied=onDenied;localNetwork.launch("android.permission.ACCESS_LOCAL_NETWORK")
        } else action()
    }
    val imageCommit: (Uri,()->Unit)->Boolean={uri,release->
        val target=model.imageTarget()
        if(target==null) model.attachImage(uri,target,release)
        else {withUploadNetwork({model.attachImage(uri,target,release)}) {
            release()
            model.images.notice="Allow local network access to attach this file."
        };true}
    }
    SaveComposerDrafts(model.drafts)
    val draftScope = rememberCoroutineScope()
    fun attachSelection(uris: List<Uri>) {
        val target = model.pendingImageTarget
        model.pendingImageTarget = null
        val draft = model.pendingDraft
        model.pendingDraft = null
        if (draft != null) {
            draftScope.launch {
                val files = withContext(Dispatchers.IO) { uris.map { draftFile(context, it) } }
                model.drafts.edit(draft).apply { add(files); show() }
            }
            return
        }
        if (uris.isNotEmpty()) withUploadNetwork({ model.attachFiles(uris, target) })
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(), ::attachSelection)
    fun chooseImage(draft: DraftKey? = null) {
        val target=model.imageTarget()
        if(target==null) {model.terminalNotice="Take control of the terminal before attaching a file.";return}
        model.pendingImageTarget=target
        model.pendingDraft=draft
        try {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: android.content.ActivityNotFoundException) {
            model.pendingImageTarget=null
            model.pendingDraft=null
            model.terminalNotice="Android couldn't open the image picker."
        }
    }
    // Rex accepts any file type, so the document picker allows everything.
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), ::attachSelection)
    fun chooseFile(draft: DraftKey? = null) {
        val target=model.imageTarget()
        if(target==null) {model.terminalNotice="Take control of the terminal before attaching a file.";return}
        model.pendingImageTarget=target
        model.pendingDraft=draft
        try {
            filePicker.launch(arrayOf("*/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            model.pendingImageTarget=null
            model.pendingDraft=null
            model.terminalNotice="Android couldn't open the file picker."
        }
    }

    val browserState=rememberSaveableStateHolder()
    var browserQuery by rememberSaveable { mutableStateOf("") }
    CompositionLocalProvider(LocalKeepScreenAwake provides model.keepScreenAwake) {
        key(model.activeServerId) {
            // URL edits replace the client while the user stays in this profile's settings.
            val pages = rememberSaveable { mutableStateOf(listOf(Page.WORKSPACE)) }
            key(model.activeServer.endpoint) {
                ConcertinaWorkspace(model,model.activeClient,pages,browserState,browserQuery,{browserQuery=it},imageCommit,{ chooseImage(it) },{ chooseFile(it) }) { action ->
                    withUploadNetwork(action)
                }
            }
        }
    }
    model.images.state?.let { upload ->
        val outcome = upload.phase.takeIf { it == ImagePhase.SUCCESS || it == ImagePhase.FAILED }
        FloatingNotice(upload.target to outcome, timeout = if (outcome == ImagePhase.FAILED && upload.totalFiles == 1) 12_000L else null,
            onDismiss = { if (outcome == ImagePhase.FAILED && model.images.state == upload) model.images.cancel() }) {
            ImageUploadOverlay(upload, model.images::retry, model.images::cancel, retryable = model.images.retryable)
        }
    }
    RemoteTransferNotices(model.transfers)
    ForwardLinkUi()
    MessageNotice(PortForwards.notice, error = true) {
        PortForwards.notice = null
    }
    NetworkPrompts()
    FileDownloadDialogs(model.downloads) {action->
        withUploadNetwork(action) {
            model.downloads.prompt=null
            model.downloads.notice="Allow local network access to download this file."
        }
    }
    MessageNotice(model.images.notice) { model.images.notice = "" }
    ClientRequestUi(model,::withUploadNetwork)
}

@Composable internal fun RejectedPasteNotice(dismiss: () -> Unit) {
    NoticeSurface(Modifier.widthIn(max = 360.dp)) {
        NoticeLine("Paste failed", ChromeIcon.PASTE, error = true,
            detail = "Check the command before pressing Enter. Try pasting less text or attach a file.") {
            NoticeAction("Resume typing", primary = true, onClick = dismiss)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ConcertinaWorkspace(
    model: RexModel, client: RexConnection, pages: MutableState<List<Page>>,
    browserState: SaveableStateHolder, browserQuery: String, onBrowserQuery: (String)->Unit,
    imageCommit: (Uri,()->Unit)->Boolean, chooseImage: (DraftKey?)->Unit, chooseFile: (DraftKey?)->Unit,
    withUploadNetwork: (()->Unit)->Unit,
) {
    val state by client.chromeState.collectAsState()
    val nav=client.navigationRequest
    val session=nav.session ?: state.selectedSession
    val preview=state.phase=="preview"
    val selected = nav.block ?: when {
        preview -> "preview"
        session == state.selectedSession -> state.selectedBlock
        else -> ""
    }
    val windows=when {
        preview -> listOf(WindowItem("preview","Shell",listOf(BlockItem("preview","Shell"))))
        session!=state.selectedSession -> emptyList()
        else -> client.orderedWindows(state)
    }
    val sessionLabel=if(preview) "Preview" else state.sessions.firstOrNull {it.id==session}?.label.orEmpty()
    val window=windows.firstOrNull {w->w.blocks.any {it.id==selected}}
    val block=window?.blocks?.firstOrNull {it.id==selected}
    val currentSession = preview || session == state.selectedSession
    val pendingTab = remember(client, nav.id, session, selected) {
        if (currentSession || selected.isBlank()) null
        else model.paneCatalogSources.firstOrNull { it.server == model.activeServer }
            ?.pendingTerminal(session, selected)
    }
    val program = if (currentSession) state.programs[selected] ?: ProgramIdentity.Terminal
        else pendingTab?.program ?: ProgramIdentity.Terminal
    val paneTitle = program.paneTitle(block?.label.orEmpty(), state.titles[selected].takeIf { currentSession }.orEmpty())
    val title = when {
        !currentSession -> pendingTab?.title ?: sessionLabel.ifBlank { program.title }
        window == null -> paneTitle
        window.blocks.size == 1 -> program.tabTitle(window.label, block?.label.orEmpty(), windows.indexOf(window) + 1, state.titles[selected].orEmpty())
        else -> window.label.takeUnless(ProgramIdentity::genericTitle) ?: paneTitle
    }
    val layout by client.displayLayout.collectAsState()
    val recovery = recoveryKind(state, model.activeConnectionRequested, model.networkAvailable,
        client.hasScreen, client.openingSession, client.endedSession != null, client.restoringPane)
    val ready = state.connected && !nav.pending && !state.creating && !client.openingSession && !state.restoringStream
    val controlled = ready && state.controlled && client.hasScreen && layout.hasScreen
    var browserOpen by rememberSaveable {
        mutableStateOf(!model.openFocusedPane && !(model.activeConnectionRequested && client.reopenPane))
    }
    var browserReturnTarget by rememberSaveable {mutableStateOf<Pair<String,String>?>(null)}
    var swipeSidebar by rememberSaveable { mutableStateOf(false) }
    val paneTarget = session to selected
    val noPane = ready && selected.isBlank() && recovery == null
    val disconnected = !model.activeServer.enabled ||
        (!preview && !state.connected && !client.hasScreen && !model.hasRequestedConnections)
    val windowSize = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.let { it.width / density to it.height / density } }
    val wide = windowSize.first >= WideWorkspaceWidth
    val pinned = wide && model.sidebarShown
    val browsing = (browserOpen && !model.openFocusedPane && !pinned) || noPane || disconnected
    val activityShown = model.activityTab && !preview && (browsing || pinned)
    LaunchedEffect(model, pinned, activityShown, model.activityOpen) {
        // Close Activity before unpinning, and pin before opening it, so the terminal never loses input.
        if (!activityShown) model.showActivity(false)
        model.pinWorkspace(pinned)
        model.showActivity(activityShown)
    }
    val canReturnToPane = browserReturnTarget == paneTarget && when {
        recovery != null -> true
        ready || preview -> block != null
        else -> swipeSidebar && !disconnected
    }
    val sidebarOverPane = browsing && canReturnToPane
    LaunchedEffect(noPane, disconnected, paneTarget, block?.id, ready, recovery) {
        if (noPane || disconnected) browserOpen = true
        if (disconnected || browserReturnTarget != paneTarget || (ready && block == null && recovery == null)) {
            browserReturnTarget = null
        }
    }
    val page = pages.value.last()
    val parents = pages.value.dropLast(1)
    var editingServerId by rememberSaveable {mutableStateOf<String?>(null)}
    var preferencePage by rememberSaveable {mutableStateOf(PreferencesPage.INDEX)}
    var newSessionServer by remember {mutableStateOf<ServerProfile?>(null)}
    var creationTarget by remember(client) { mutableStateOf<CreationTarget?>(null) }
    var actionTarget by remember(client) { mutableStateOf<AppState?>(null) }
    var closeTarget by remember(session) {mutableStateOf<TerminalCloseTarget?>(null)}
    var lastClosedLabel by remember(session) {mutableStateOf("")}
    var terminalView by remember {mutableStateOf<TerminalView?>(null)}
    val keyboardShown=WindowInsets.isImeVisible
    val focusManager=LocalFocusManager.current
    val ime=LocalSoftwareKeyboardController.current
    val palette=LocalTerminalPalette.current
    val context=LocalContext.current
    fun dismissInput() {
        if (controlled) terminalView?.flushComposingText()
        terminalView?.hideKeyboard()
        focusManager.clearFocus()
        ime?.hide()
        client.cancelKeyRepeats()
    }
    fun go(destination: Page) {
        dismissInput()
        if(destination==Page.PREFERENCES) preferencePage=PreferencesPage.INDEX
        if (destination == Page.WORKSPACE) pages.value = listOf(Page.WORKSPACE)
        else if (page != destination) pages.value = pages.value + destination
    }
    fun back() {
        pages.value = parents.ifEmpty { listOf(Page.WORKSPACE) }
    }
    fun openServerEditor(id: String?) {
        editingServerId = id
        go(Page.SERVER_EDITOR)
    }
    fun showBrowser(returnTarget: Pair<String,String>? = null, fromSwipe: Boolean = false) {
        if (wide) {
            go(Page.WORKSPACE)
            model.showSidebar(true)
            return
        }
        swipeSidebar = fromSwipe
        go(Page.WORKSPACE)
        browserReturnTarget=returnTarget
        browserOpen=true
        if (!preview) client.rememberFocus(false)
    }
    fun openWorkspaceFromPane() = showBrowser(paneTarget.takeIf { recovery != null || block != null && (ready || preview) })
    if (recovery == null || browsing) {
        CloseNotice(state, ready, client::undoClose, closedLabel = lastClosedLabel, browsing = browsing)
    }
    if (ready && !browsing && client.pasteRejected(state)) {
        val dismiss = { client.dismissRejectedPaste(state) }
        androidx.compose.ui.window.Dialog(onDismissRequest = dismiss) { RejectedPasteNotice(dismiss) }
    }
    fun showPane() {
        if (!pinned) model.showActivity(false)
        browserReturnTarget=null
        pages.value = listOf(Page.WORKSPACE)
        browserOpen=false
    }
    fun returnToPane() {
        dismissInput()
        if (sidebarOverPane) onBrowserQuery("")
        showPane()
    }
    val showPaneOptions = state.catalog.customizable || !state.serverInfo.paneHostsKnown
    fun splitPane(anchor: String) {
        if (!showPaneOptions) {
            client.createPane(anchor)
            return
        }
        dismissInput()
        val source = windows.firstNotNullOfOrNull { w -> w.blocks.find { it.id == anchor } }
        creationTarget = CreationTarget(CreationKind.SPLIT, model.activeServer, state.connectionEpoch, session, anchor,
            source?.details?.host?.takeIf { state.serverInfo.paneHostsKnown }.orEmpty())
    }
    fun focusPaneTarget(id: String): Boolean {
        if (!preview && !client.focusPane(id)) return false
        if (browsing) dismissInput()
        if (sidebarOverPane) onBrowserQuery("")
        showPane()
        return true
    }
    fun openPane(id: String) { focusPaneTarget(id) }
    LaunchedEffect(model.openFocusedPane) {
        if(model.openFocusedPane) {
            dismissInput()
            showPane()
            model.openFocusedPane=false
        }
    }
    LaunchedEffect(model.shared) {
        if (model.shared != null) go(Page.SHARE)
    }
    LaunchedEffect(model.pendingNotificationRoute) {
        when(model.pendingNotificationRoute) {
            RexModel.NotificationRoute.WORKSPACE -> {
                model.pendingNotificationRoute=null
                showBrowser(paneTarget.takeIf { block != null && (ready || preview) })
            }
            RexModel.NotificationRoute.ALERTS -> {
                model.pendingNotificationRoute=null
                go(Page.ALERTS)
            }
            RexModel.NotificationRoute.FORWARDS -> {
                model.pendingNotificationRoute=null
                go(Page.FORWARDS)
            }
            null -> Unit
        }
    }
    // The Activity tab shows the same reports with a count.
    LaunchedEffect(browsing) { if (browsing) model.taskNotices.clear() }
    LaunchedEffect(palette) {model.updateTerminalTheme(palette)}
    val workspaceVisible=page==Page.WORKSPACE && newSessionServer==null && closeTarget==null &&
        creationTarget == null && actionTarget == null && model.requests.selected == null
    val showingPane=!browsing && workspaceVisible
    if (state.connected && (recovery == null || browsing)) {
        key(state.errorCommand) {
            MessageNotice(state.error, error = true, active = workspaceVisible && state.showCommandError(browsing))
        }
    }
    model.appNotice?.let { notice ->
        MessageNotice(
            text = notice.title,
            tone = notice.tone,
            detail = notice.detail,
            actionLabel = "Browse".takeUnless { browsing && workspaceVisible },
            onAction = notice.onBrowse,
            onDismiss = { if (model.appNotice == notice) model.appNotice = null },
        )
    }
    WaitingTaskNotice(model.taskNotices.waiting, active = showingPane, onDismiss = model.taskNotices::clear,
        onOpen = { model.openAlert(AlertDestination(it.server, it.record)) },
        onShowAll = { dismissInput(); openWorkspaceFromPane(); model.selectActivityTab(true) })
    if (showingPane) {
        DisposableEffect(client, paneTarget) { onDispose { model.terminalNotice = "" } }
        MessageNotice(model.terminalNotice) { model.terminalNotice = "" }
    }
    val visibleBlocks = remember(window) { window?.visiblePanes().orEmpty() }
    val tiles = remember(window, selected, windowSize, pinned) {
        window?.paneTiles(selected, windowSize.first - if (pinned) PinnedWorkspaceWidth else 0f, windowSize.second)
    }.takeIf { currentSession && recovery == null }
    val frozen = if (recovery != null && !nav.pending && selected.isNotBlank()) {
        remember(client, session, selected) { client.screenForLayout(layout) }
    } else null
    val restoreFrame = key(client, session, selected) {
        if (showingPane && !nav.pending && state.uncertainInput == null)
            rememberRestoringFrame(recovery, frozen, ready, controlled, layout)
        else null
    }
    val restoring = restoreFrame != null
    val paneReady = ready && !restoring
    val paneControlled = controlled && !restoring
    val canInspect = showingPane && recovery == null && !restoring && visibleBlocks.any { it.id == selected }
    var overviewOpen by remember(client, session, window?.id, canInspect) { mutableStateOf(false) }
    LaunchedEffect(showingPane, ready, selected) {
        if (showingPane && ready && selected.isNotBlank()) client.rememberFocus(true)
    }
    DisposableEffect(model,model.activeServerId,session,selected,paneReady,showingPane,layout.hasScreen,tiles) {
        model.setVisibleActivityPanes(if(paneReady && showingPane && selected==state.selectedBlock && layout.hasScreen)
            WatchedPanes(model.activeServerId,model.activeServer.endpoint,session,selected,
                setOf(selected) + tiles.orEmpty().map { it.id }.filter { it in client.paneFrames }) else null)
        onDispose {model.setVisibleActivityPanes(null)}
    }
    BackHandler(enabled=workspaceVisible && !keyboardShown && (!browsing && !wide || browserQuery.isNotEmpty() || sidebarOverPane)) {
        when {
            !browsing && !wide -> showBrowser()
            browserQuery.isNotEmpty() -> onBrowserQuery("")
            sidebarOverPane -> returnToPane()
        }
    }
    val terminalInteractive = showingPane && !overviewOpen && block?.details?.renderable != false
    val draftKey = model.draftKey(session, selected)
    val draft = model.drafts.find(draftKey)
    val composer = draft?.takeIf { it.open && recovery == null && !restoring && block?.details?.renderable != false }
    state.rejectedPromptId?.let { id ->
        LaunchedEffect(draft, id) {
            draft?.restoreRejected(id, android.os.SystemClock.elapsedRealtime())
        }
    }
    var finding by remember(client, draftKey) { mutableStateOf<FindText?>(null) }
    val find = finding?.takeIf { recovery == null && !restoring && block?.details?.renderable != false }
    if (find != null) {
        LaunchedEffect(find, find.query, state.connectionEpoch, state.navigationId) {
            if (find.query.isNotEmpty()) delay(120)
            client.find(find.query)
        }
        DisposableEffect(find) { onDispose { client.find("") } }
    }
    BackHandler(enabled = find != null && workspaceVisible && !browsing && !keyboardShown && !overviewOpen) { finding = null }
    BackHandler(enabled = find == null && composer != null && workspaceVisible && !browsing && !keyboardShown && !overviewOpen) { composer?.open = false }
    val motionScope = rememberCoroutineScope()
    val motion = remember(client, terminalInteractive, state.connectionEpoch) { PaneSwipe(motionScope) }
    val tabOrder = remember(windows) { windows.map { it.id } }
    val transition = rememberTerminalTransition(
        TerminalLocation(session, window?.id, selected, tabOrder), state.connectionEpoch, motion,
        enabled = showingPane && recovery == null && !preview, openingServer = model.openFocusedPane,
    ) { old -> terminalView?.screen ?: client.paneFrames[old] }
    LaunchedEffect(ready,selected,terminalInteractive,terminalView,layout.hasScreen) {
        if(ready && terminalInteractive && terminalView!=null) client.claimActivePane()
    }
    fun pasteClipboard(): Boolean = runCatching {
        pasteTerminalClipboard(context,{uri->imageCommit(uri,{})},client::paste)
    }.getOrElse {model.terminalNotice="Could not read the clipboard file. Try Attach file instead.";false}
    fun attachImageFromPane() {
        dismissInput()
        chooseImage(null)
    }
    fun attachFileFromPane() {
        dismissInput()
        chooseFile(null)
    }
    fun copyViewport() {
        client.terminal.value?.let { screen ->
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(
                ClipData.newPlainText("Terminal", screen.visibleText()),
            )
        }
    }
    fun openLink(url: String,save: Boolean=false) {
        val file=TerminalLinks.fileReference(url)
        val local=LoopbackLink.parse(url)
        val active=ready && showingPane && selected==state.selectedBlock && session.isNotBlank()
        val server=model.activeServer
        when {
            (file!=null || local!=null) && active && !state.serverInfo.paneHostsKnown ->
                model.terminalNotice=UnknownPaneHost
            file!=null && active && block?.details?.shell != true ->
                model.terminalNotice="Open this file from a shell pane."
            file!=null && active && block != null -> {
                val target=FileDownloadTarget(server,session,selected,file.path,state.usesWsl(server,selected),file.line,file.endLine,block.details.route)
                if(save) model.downloads.offer(target)
                else withUploadNetwork {
                    if(model.servers.any {it.enabled && it.id==server.id && it.endpoint==server.endpoint}) model.downloads.open(target)
                }
            }
            file!=null -> model.terminalNotice="Reconnect to open this file."
            local==null -> PortForwards.openBrowser(context,url) { model.terminalNotice = it }
            active && block != null -> withUploadNetwork {
                if (model.servers.any { it.enabled && it.id == server.id && it.endpoint == server.endpoint })
                    PortForwards.openLink(server, session, local, block.details.route)
            }
            else -> model.terminalNotice="Reconnect to forward this link."
        }
    }
    fun keyboard() {
        if(controlled && keyboardShown) terminalView?.hideKeyboard()
        else if(controlled) terminalView?.keyboard() else client.takeControl()
    }
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal+WindowInsetsSides.Top))
            .imePadding().navigationBarsPadding()) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                val firstRun = model.servers.isEmpty() && !preview
                if (firstRun) {
                    EmptyServerContent(onAdd = { openServerEditor(null) }, onPreview = { model.previewServer(model.activeServerId) })
                } else WorkspaceDrawer(
                    open = browsing,
                    gesturesEnabled = showingPane && recovery == null && !restoring && !overviewOpen,
                    onOpen = { showBrowser(paneTarget, fromSwipe = true) },
                    sidebar = sidebarOverPane,
                    pinned = pinned,
                    onReturn = ::returnToPane,
                    pane = pane@{ swipe ->
                        if (recovery != null && !restoring) {
                            val destination = model.activeServer
                            RecoveryScreen(
                                RecoveryPane(recovery, destination.label,
                                    client.endedSession ?: sessionLabel.ifBlank { client.rememberedLabel },
                                    title, state.directories[selected].orEmpty(), client.lastUpdateMs, state.retryAtMs,
                                    state.uncertainInput != null && !client.openingSession, state.error),
                                frozen, model.fontSize, ::openWorkspaceFromPane,
                                onRetry = { model.retryServer(destination.id) },
                                onNewSession = { model.createSessionOn(destination, "") },
                            )
                            return@pane
                        }
                        val swipeTabs = if (currentSession) {
                            remember(windows, state.programs, state.titles) { buildSwipeTabs(windows, state) }
                        } else remember(session, state.paneCatalog) { state.paneCatalog?.swipeTabs(session).orEmpty() }
                        val currentSwipeSession = remember(state.sessions, session) { swipeSessionPosition(state.sessions, session) }
                        val boundaryTab = remember(swipeTabs, selected) {
                            swipeTabs.firstOrNull { tab -> tab.panes.any { it.id == selected } }
                        }
                        val currentPane = boundaryTab?.panes?.firstOrNull { it.id == selected }
                        val atSessionEdge = currentSwipeSession != null && boundaryTab != null && (
                            (currentSwipeSession.index > 0 && boundaryTab.index == 0) ||
                            (currentSwipeSession.index < currentSwipeSession.totalSessions - 1 && boundaryTab.index == boundaryTab.totalTabs - 1))
                        // Reopening the catalog queues behind the tab's data connection. Keep it
                        // available across the whole session so the next swipe never waits for that tab.
                        val watchEdges = showingPane && state.connected && !preview && (state.sessions.size > 1 || !currentSession)
                        DisposableEffect(client, state.connectionEpoch, watchEdges) {
                            if (watchEdges) client.watchSessionSwipeEdges(true)
                            onDispose { if (watchEdges) client.watchSessionSwipeEdges(false) }
                        }
                        val sessionEdges = remember(watchEdges, atSessionEdge, state.sessions, session, state.paneCatalog) {
                            if (watchEdges && atSessionEdge) listOf(-1, 1).associateWith { step ->
                                adjacentSessionPane(state.sessions, session, state.paneCatalog, step, client::rememberedPane)
                            } else emptyMap()
                        }
                        var pickerSelection by remember(client) { mutableStateOf<SwipePickerSelection?>(null) }
                        var sessionSwipe by remember(client, state.connectionEpoch) { mutableStateOf<SwipeNeighbor?>(null) }
                        val destination = sessionSwipe?.takeIf {
                            nav.pending && it.session?.id == session && it.pane.id == selected
                        }
                        if (sessionSwipe != null && destination == null) SideEffect { sessionSwipe = null }
                        var actionsOpen by remember(paneTarget, showingPane, block != null, restoring) { mutableStateOf(false) }
                        val canNavigatePanes = (state.connected && !state.creating) || preview
                        val steadyControlled = rememberSteadyFlag(controlled, state.connected || preview)
                        val activityByBlock = remember(state.activity, session) {
                            state.activity
                                .filter { it.session == session }
                                .groupBy { it.block }
                                .mapValues { (_, items) -> items.minByOrNull { it.state.priority } }
                        }
                        val paneStatus = if (currentSession) paneTileStatus(state, activityByBlock[selected], selected, unread = 0) else PaneTileStatus(null, "", null, false, 0, null)
                        val siblingItems = visibleBlocks.map { item ->
                            val siblingProgram = state.programs[item.id] ?: ProgramIdentity.Terminal
                            val siblingTitle = siblingProgram.paneTitle(item.label, state.titles[item.id].orEmpty())
                            val siblingStatus = paneTileStatus(state, activityByBlock[item.id], item.id, unread = 0)
                            PaneSibling(item.id, siblingTitle, siblingProgram, siblingStatus)
                        }
                        PaneStatusBar(
                            modifier = swipe,
                            title = destination?.tab?.label ?: title,
                            program = destination?.pane?.program ?: program,
                            sessionId = session,
                            direction = destination?.sessionStep ?: 0,
                            motion = motion, transition = transition,
                            status = paneStatus,
                            phase = if (restoring) "paused" else state.phase,
                            networkAvailable = model.networkAvailable,
                            ready = paneReady,
                            controlled = steadyControlled,
                            restoring = restoring,
                            directory = block?.details?.subtitle(state.directories[selected].orEmpty())
                                ?: destination?.pane?.directory ?: pendingTab?.directory.orEmpty(),
                            sessionLabel = sessionLabel,
                            siblings = if (tiles == null) siblingItems else emptyList(),
                            others = remember(model.activitySources, model.visibleActivityPanes) {
                                otherTasks(model.activitySources, model.visibleActivityPanes)
                            },
                            selectedId = selected,
                            overviewExpanded = overviewOpen,
                            onOverview = if (canInspect) ({
                                actionsOpen = false
                                if (!overviewOpen) dismissInput()
                                overviewOpen = !overviewOpen
                            }) else null,
                            defaultShell = state.newTabWindowsShell(model.activeServer),
                            onNewTab = { overviewOpen = false; client.createTab(afterTab = window?.id, shell = it) },
                            onBrowser = { if (pinned) model.showSidebar(false) else openWorkspaceFromPane() },
                            onSelectPane = { id ->
                                overviewOpen = false
                                if (id != selected && focusPaneTarget(id)) {
                                    swipeLocation(swipeTabs, id, currentSwipeSession)?.let { location ->
                                        pickerSelection = SwipePickerSelection((pickerSelection?.serial ?: 0L) + 1L, location)
                                    }
                                }
                            },
                            onMenu = if (showingPane && !restoring && block != null) ({
                                overviewOpen = false
                                actionsOpen = !actionsOpen
                            }) else null,
                            menu = { trigger ->
                                if (actionsOpen && block != null) {
                                    val resume = ready && state.supportsProgramResume
                                    if (resume) DisposableEffect(client, session, selected, state.connectionEpoch, state.navigationId) {
                                        client.watchProgramResume(state, true)
                                        onDispose { client.watchProgramResume(state, false) }
                                    }
                                    TerminalActions(
                                        title = title,
                                        server = if (preview) "Preview" else model.activeServer.label,
                                        controlled = controlled,
                                        ready = ready,
                                        dimensions = client.screenDimensions,
                                        onControl = { if (controlled) client.releaseControl() else client.takeControl(false) },
                                        onPaste = ::pasteClipboard,
                                        onImage = ::attachImageFromPane,
                                        onFile = ::attachFileFromPane,
                                        onCopy = ::copyViewport,
                                        onFind = { finding = FindText() },
                                        onForwards = { go(Page.FORWARDS) },
                                        onFiles = {
                                            val server = model.activeServer
                                            val pane = RemotePane(server, session, block.id, state.usesWsl(server, block.id),
                                                block.details.route, block.details.hostId)
                                            withUploadNetwork {
                                                if (model.activeServer == server) {
                                                    model.files = RemoteBrowser(pane, settings = model.filesSettings)
                                                    go(Page.FILES)
                                                }
                                            }
                                        },
                                        onDismiss = { actionsOpen = false },
                                        close = window.terminalCloseTarget(session, block.id, title, paneTitle),
                                        onClose = {
                                            dismissInput()
                                            closeTarget = it
                                        },
                                        programResume = if (resume) state.programResume else null,
                                        triggerBounds = trigger,
                                        block = block.details,
                                        hostKnown = state.serverInfo.paneHostsKnown,
                                        onSplit = if (showPaneOptions) ({ splitPane(block.id) }) else null,
                                        onActions = if (state.catalog.forBlock(block.details).isNotEmpty())
                                            ({ dismissInput(); actionTarget = state }) else null,
                                    )
                                }
                            },
                        )
                        var noticeHeight by remember { mutableIntStateOf(0) }
                        var pinching by remember { mutableStateOf(false) }
                        PaneBody(Modifier.terminalPinch(model.fontSize, model::changeFontSize) { pinching = it }.then(swipe),
                            restoring = restoring, terminal = terminal@{
                            if (recovery == null && block != null && !block.details.renderable) {
                                BlockPlaceholder(block) { client.refresh() }
                                return@terminal
                            }
                            if (recovery == null) PaneTiles(client, state, window, tiles, selected, siblingItems, model.fontSize,
                                streaming = paneControlled && showingPane && !nav.pending, onSelect = { focusPaneTarget(it) }) {
                                FocusedPane(
                                    client, state, selected, model.fontSize, paneControlled, terminalInteractive, model.enterSubmits,
                                    imageCommit, ::pasteClipboard, {openLink(it)}, { terminalView = it },
                                    onSaveFile = {openLink(it,save=true)},
                                    onSwipe = { step ->
                                        if (canNavigatePanes) {
                                            resolveSwipeNeighbor(swipeTabs, selected, step) { client.rememberedPane(session, it) }
                                                ?.let { focusPaneTarget(it.pane.id) }
                                        }
                                    },
                                    onNotice = { if (showingPane) model.terminalNotice = it },
                                    motion = motion, transition = transition,
                                    pendingTab = pendingTab,
                                    onTextEntry = find?.let { text -> { text.wantsFocus = true } } ?: composer?.let { it::show },
                                    tabs = if (canNavigatePanes) swipeTabs else emptyList(),
                                    onOpenPane = ::focusPaneTarget,
                                    swipeSession = currentSwipeSession,
                                    adjacentSession = { step -> sessionEdges[step] },
                                    onOpenSwipe = { target ->
                                        if (target.crossesSession || nav.session != null) model.openSessionSwipe(client, paneTarget, target).also {
                                            if (it) sessionSwipe = target
                                        }
                                        else focusPaneTarget(target.pane.id)
                                    },
                                    swipeThumbnail = { id, pane -> client.paneFrames[catalogThumbnailKey(id, pane)] },
                                    pickerSelection = pickerSelection,
                                    swipeIndicatorTop = with(LocalDensity.current) { noticeHeight.toDp() },
                                    terminalVoiceTyping = model.terminalVoiceTyping,
                                )
                            }
                            if (restoreFrame != null) {
                                FocusedPanePreview(restoreFrame, model.fontSize, program.supportsHiddenCursorInput)
                                return@terminal
                            }
                            if (pinching) FontSizeLabel(model.fontSize, Modifier.align(Alignment.Center))
                            OtherOwnerNotice(selected, state.otherOwner && !controlled, ready, client.screenDimensions,
                                onTake = { client.takeControl(false) }, showingPane = showingPane)
                            Column(Modifier.align(Alignment.TopCenter).onSizeChanged { noticeHeight = it.height }) {
                                if (!browsing && state.uncertainInput != null) {
                                    UnconfirmedInputNotice { client.dismissUnconfirmedInput(state) }
                                }
                                if (!browsing) ContentNoticeHost()
                            }
                        }, overview = {
                            if (window != null && boundaryTab != null && currentPane != null) {
                                PaneOverviewDropdown(overviewOpen, onDismiss = { overviewOpen = false }) {
                                    val frame by client.terminal.collectAsState()
                                    PaneOverviewContent(
                                        details = PaneOverview(boundaryTab, currentPane, sessionLabel, state,
                                            model.activeServer, paneStatus, activityByBlock[selected], ready, controlled),
                                        window = window,
                                        programs = state.programs,
                                        titles = state.titles,
                                        screen = frame.takeIf { !nav.pending && (preview || selected == state.selectedBlock) },
                                        frames = client.paneFrames,
                                        onSelect = ::openPane,
                                    )
                                }
                            }
                        }, toolbar = {
                            if (find != null) FindBar(find, state.find, client::findStep, onClose = { finding = null })
                            else if (composer != null && draftKey != null) PromptComposer(
                                composer, state.programs[selected] ?: ProgramIdentity.Terminal, enabled = paneControlled,
                                canAttach = state.serverInfo.paneHostsKnown && block?.details?.shell == true,
                                onAttachImage = { chooseImage(draftKey) },
                                onAttachFile = { chooseFile(draftKey) },
                                onClose = {
                                    composer.open = false
                                    // Keep the keyboard up and hand it back to the terminal.
                                    if (keyboardShown) terminalView?.let { view -> view.post { view.onKeyboard = { false }; view.keyboard() } }
                                },
                                onDeliver = { submit -> model.deliverDraft(composer, submit) { withUploadNetwork(it) } },
                            ) else if (block?.details?.renderable != false) PaneInputRow(
                                model, client, state, paneControlled, paneReady, keyboardShown,
                                ::keyboard, ::pasteClipboard, restoring = restoring,
                                onAttachFile = ::attachFileFromPane,
                                onAttachImage = ::attachImageFromPane,
                                onCopyViewport = ::copyViewport,
                                onWrite = { draftKey?.let { model.drafts.edit(it).show() } },
                                hasDraft = draft?.isEmpty == false,
                                onKeyboardSettings = { destination ->
                                    go(when (destination) {
                                        KeyboardSettingsDestination.TOOLBAR -> Page.KEYBOARD
                                        KeyboardSettingsDestination.CTRL_SHORTCUTS -> Page.CTRL
                                        KeyboardSettingsDestination.FN_MENU -> Page.FN_MENU
                                        KeyboardSettingsDestination.FN_MACROS -> Page.FN_MACROS
                                    })
                                },
                            )
                        })
                    },
                ) { compact ->
                    // Keep the filtered rows in the departing drawer even after clearing the next search.
                    var lastQuery by remember { mutableStateOf(browserQuery) }
                    if (browsing || pinned) SideEffect { lastQuery = browserQuery }
                    browserState.SaveableStateProvider("workspaceBrowser") {
                        WorkspaceBrowser(model,client,state,windows,session,selected,sessionLabel,ready,
                            if (browsing || pinned) browserQuery else lastQuery, onBrowserQuery,
                            onPane=::openPane,onOpenCatalog={ target ->
                                model.openCatalogPane(target).also { if (it && sidebarOverPane) onBrowserQuery("") }
                            }, onSelectSession = { key ->
                                model.selectSessionTarget(key).also { opened ->
                                    if (opened) {
                                        if (sidebarOverPane) onBrowserQuery("")
                                        model.openFocusedPane = true
                                    }
                                }
                            },
                            onCreateTab = { if (client.createTab(shell = it)) returnToPane() },
                            onCreatePane = ::splitPane,
                            onServers={go(Page.SERVERS)},onPreferences={go(Page.PREFERENCES)},onForwards={go(Page.FORWARDS)},
                            onEditServer=::openServerEditor,
                            onNewSession={server->dismissInput();newSessionServer=server},
                            onClose={closeTarget=it},visibleToUser=workspaceVisible && (browsing || pinned),besideTerminal=pinned && !browsing,
                            onReturnToTerminal=if(!pinned && (compact || canReturnToPane)) ::returnToPane else null)
                    }
                }
                CalmActivityHairline(recovery == null && (state.creating || nav.pending))
            }
        }
    }
    val discoverPorts = page == Page.FORWARDS && ready && state.serverInfo.paneHostsKnown &&
        block?.details?.shell == true && currentSession &&
        selected == state.selectedBlock && !preview
    if (discoverPorts) DisposableEffect(client, session, selected, state.connectionEpoch, state.navigationId) {
        client.watchPorts(state, true)
        onDispose { client.watchPorts(state, false) }
    }
    if (page != Page.WORKSPACE) SettingsWindow(
        depth=parents.size + if (Page.PREFERENCES in parents) preferencePage.depth else 0,
        backDescription=when (parents.lastOrNull()) {
            Page.PREFERENCES -> "Back to ${preferencePage.title.lowercase()}"
            Page.SERVERS -> "Back to servers"
            else -> null
        },
    ) {
        val serverListState = rememberLazyListState()
        when(page) {
            Page.PREFERENCES -> PreferencesSheet(model,onAppearance={go(Page.APPEARANCE)},onFont={go(Page.FONT)},onToolbar={go(Page.KEYBOARD)},
                onControlItems={go(Page.CTRL)},onFnMenu={go(Page.FN_MENU)},onFnMacros={go(Page.FN_MACROS)},onNetwork={go(Page.NETWORK)},onSshKeys={go(Page.SSH)},
                onAlerts={go(Page.ALERTS)},onAbout={go(Page.ABOUT)},onClose=::back,page=preferencePage,onPage={preferencePage=it})
            Page.APPEARANCE -> AppearanceSheet(model.appearance,model.themes,model.theme(false),model.theme(true),model::changeAppearance,model::chooseTheme,onClose=::back)
            Page.FONT -> FontSizeDialog(model.fontSize,model::changeFontSize,onClose=::back)
            Page.CTRL -> ControlShortcutsSheet(model.controlItems,model::saveControlShortcuts,onClose=::back)
            Page.FN_MENU -> FnMenuSheet(model.fnMenu, model.fnMenuButtons, model::changeFnMenu, onClose = ::back)
            Page.FN_MACROS -> FnMacrosSheet(model.fnMacros,model::saveFnMacros,onClose=::back)
            Page.KEYBOARD -> KeyboardToolbarSheet(model.toolbarRows, model.toolbarButtons, model::changeToolbar, onClose = ::back)
            Page.NETWORK -> NetworkSheet(model.activeServer,state.connected,onClose=::back)
            Page.SSH -> SshKeysSheet(onClose=::back)
            Page.ABOUT -> AboutSheet(onClose=::back)
            Page.SHARE -> {
                val shared = model.shared
                if (shared == null) LaunchedEffect(Unit) { back() }
                else SharePicker(model, shared) { model.shared = null; back() }
            }
            Page.ALERTS -> BackgroundAlertsSheet(model,onClose=::back)
            Page.SERVERS -> ServersSheet(model,serverListState,onEditor=::openServerEditor,onDismiss=::back)
            Page.SERVER_EDITOR -> {
                val server = model.servers.firstOrNull { it.id == editingServerId }
                if (editingServerId != null && server == null) {
                    LaunchedEffect(editingServerId) { back() }
                } else {
                    ServerEditor(server, onClose = ::back, status = model.serverStatuses[server?.id] ?: ServerStatus(),
                        disabledEndpoints = model.servers.filterNot { it.enabled }.map { it.endpoint }.toSet(),
                        backDescription = if (parents.lastOrNull() == Page.SERVERS) "Back to servers" else "Back to workspace",
                        onDisconnect = server?.takeIf { model.connectionRequested(it.id) || model.serverStatuses[it.id]?.maintained == true }
                            ?.let { profile -> { model.disconnectServer(profile.id) } },
                        onRemove = server?.let { profile -> { model.forgetServer(profile.id) } },
                        urlChangeImpact = model::serverUrlChangeImpact,
                        onSave = { profile ->
                            model.saveServer(server?.id, profile.label, profile.endpoint, profile.icon, profile.windowsShell,
                                profile.wslDistribution, profile.enabled)
                        })
                }
            }
            Page.FILES -> {
                val files = model.files
                if (files == null || files.pane.server.id != model.activeServerId ||
                    files.pane.server.endpoint != model.activeServer.endpoint) {
                    LaunchedEffect(Unit) { back() }
                } else RemoteFilesSheet(files, model.downloads, model.transfers, withUploadNetwork) {
                    model.files = null
                    back()
                }
            }
            Page.FORWARDS -> PortForwardSheet(model.forwardServers(),model.activeServerId,onClose=::back,
                discovery=if (discoverPorts) state.ports ?: PortDiscovery("loading") else null,
                onRefresh={client.watchPorts(state, true)},onStart={id->
                withUploadNetwork({
                    val saved=PortForwards.items.firstOrNull {it.id==id}
                    val target=saved?.let {connectedForwardServer(model.forwardServers(),it.serverId,it.endpoint)}
                    if(saved!=null && target!=null) {
                        val route = target.resolve(saved.route.id)
                        if (route == null) {
                            PortForwards.notice = "The Rex host for ${saved.location} is unavailable."
                            return@withUploadNetwork
                        }
                        PortForwards.update(saved.copy(session=target.session,server=target.profile.label,route=route))
                        PortForwards.requestStart(id)
                    } else PortForwards.notice=if(saved==null) "That saved forward is no longer available."
                        else "Connect ${saved.server} to start this forward."
                })
            }) {requested,host,port,local->
                val serverId=requested.profile.id
                val endpoint=requested.profile.endpoint
                withUploadNetwork({
                    val target=connectedForwardServer(model.forwardServers(),serverId,endpoint)
                    val route = target?.resolve(requested.route.id)
                    if (target != null && route != null) PortForwards.start(target.profile,target.session,host,port,local,route)
                    else if (target != null) PortForwards.notice="The selected Rex host is no longer available."
                    else PortForwards.notice="Reconnect ${requested.profile.label} before adding this forward."
                })
            }
            else -> Unit
        }
    }
    newSessionServer?.let {server->
        val connected=model.servers.any {it.id==server.id && it.endpoint==server.endpoint} && model.serverStatuses[server.id]?.connected==true
        val source = model.existingClient(server)?.chromeState?.collectAsState()?.value
        val enabled = connected && (server.id != model.activeServerId || ready)
        if (source != null && source.catalog.customizable) {
            val target = remember(server) { CreationTarget(CreationKind.SESSION, server, source.connectionEpoch) }
            BlockLaunchDialog(target, source, { label, launch ->
                enabled && model.createSessionOn(server, label, launch)
            }) { newSessionServer = null }
        } else NewSessionDialog(server.label,enabled,
            {label->model.createSessionOn(server,label)}) {newSessionServer=null}
    }
    creationTarget?.let { target ->
        BlockLaunchDialog(target, state, { _, launch ->
            ready && model.activeServer == target.server && client.createPane(target.anchor, launch = launch)
        }) { creationTarget = null }
    }
    actionTarget?.let { target ->
        PaneActionDialog(target, { client.runPaneAction(target, it) }) { actionTarget = null }
    }
    closeTarget?.let {target->
        val objectName=if(target.tab) "tab" else "pane"
        val remote=target.remote
        val canClose=remote!=null || target.matches(state)
        AlertDialog(onDismissRequest={closeTarget=null},title={Text("Close ${target.label}?")},
            text={Text(if(!canClose) "This $objectName has changed. Open its menu again to review it."
                else if(remote==null && !target.tab && state.supportsUndoClose) "You can briefly undo closing this pane."
                else if(target.tab && target.blocks.size > 1) "This ends the programs in all ${target.blocks.size} panes."
                else "This ends the program running in this $objectName.")},
            confirmButton={TextButton(enabled=canClose && (remote!=null || ready),onClick={
                closeTarget=null
                if(remote!=null) remote.edit(TerminalEdit(if(target.tab) "close_tab" else "close_pane",target.window,target.id,target.label,blocks=target.blocks))
                else if(target.matches(client.state.value)) {
                    val serverSuffix=model.activeServer.label.takeIf {it.isNotBlank()}
                    lastClosedLabel=when {
                        target.tab && target.blocks.size>1 -> "${target.label} · ${target.blocks.size} panes"
                        serverSuffix!=null -> "${target.label} · $serverSuffix"
                        else -> target.label
                    }
                    if(target.tab) client.closeTab(target.session,target.id,target.blocks) else client.closePane(target.session,target.id)
                }
            }) {Text("Close $objectName",color=MaterialTheme.colorScheme.error)}},dismissButton={TextButton(onClick={closeTarget=null}) {Text("Cancel")}})
    }
}

internal fun TerminalCloseTarget.matches(state: AppState): Boolean {
    if (session != state.selectedSession) return false
    if (!tab) return state.windows.any { window -> window.blocks.any { it.id == id } }
    val window = state.windows.firstOrNull { it.id == id } ?: return false
    return window.blocks.map { it.id }.toSet() == blocks.toSet()
}
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun KeyboardToolbarTheme(
    enabled: Boolean,
    ime: WindowInsets=WindowInsets.ime,
    source: WindowInsets=WindowInsets.imeAnimationSource,
    target: WindowInsets=WindowInsets.imeAnimationTarget,
    navigation: WindowInsets=WindowInsets.navigationBars,
    content: @Composable ()->Unit,
) {
    if(!enabled || Build.VERSION.SDK_INT<Build.VERSION_CODES.S) {
        content()
        return
    }
    val systemColors=systemColorScheme(isSystemInDarkTheme())
    val appColors=MaterialTheme.colorScheme
    val density=LocalDensity.current
    // Keep the fade in step with the keyboard's movement.
    val blend by remember(ime,source,target,navigation,density) {
        derivedStateOf {
            val nav=navigation.getBottom(density)
            val current=(ime.getBottom(density)-nav).coerceAtLeast(0)
            val before=(source.getBottom(density)-nav).coerceAtLeast(0)
            val after=(target.getBottom(density)-nav).coerceAtLeast(0)
            when {
                current==0 -> 0f
                before>0 && after>0 -> 1f
                else -> (current.toFloat()/maxOf(1,before,after)).coerceAtMost(1f)
            }
        }
    }
    val toolbarColors=when(blend) {
        0f -> appColors
        1f -> systemColors
        else -> appColors.copy(
            surface=lerp(appColors.surface,systemColors.surface,blend),
            surfaceVariant=lerp(appColors.surfaceVariant,systemColors.surfaceVariant,blend),
            surfaceContainer=lerp(appColors.surfaceContainer,systemColors.surfaceContainer,blend),
            surfaceContainerLow=lerp(appColors.surfaceContainerLow,systemColors.surfaceContainerLow,blend),
            surfaceContainerHigh=lerp(appColors.surfaceContainerHigh,systemColors.surfaceContainerHigh,blend),
            surfaceContainerHighest=lerp(appColors.surfaceContainerHighest,systemColors.surfaceContainerHighest,blend),
            onSurface=lerp(appColors.onSurface,systemColors.onSurface,blend),
            onSurfaceVariant=lerp(appColors.onSurfaceVariant,systemColors.onSurfaceVariant,blend),
            primary=lerp(appColors.primary,systemColors.primary,blend),
            onPrimary=lerp(appColors.onPrimary,systemColors.onPrimary,blend),
            primaryContainer=lerp(appColors.primaryContainer,systemColors.primaryContainer,blend),
            onPrimaryContainer=lerp(appColors.onPrimaryContainer,systemColors.onPrimaryContainer,blend),
            outline=lerp(appColors.outline,systemColors.outline,blend),
            outlineVariant=lerp(appColors.outlineVariant,systemColors.outlineVariant,blend),
        )
    }
    val background=lerp(appColors.surface,systemColors.surfaceContainer,blend)
    MaterialTheme(colorScheme=toolbarColors) {
        Box(Modifier.background(background)) {content()}
    }
}
