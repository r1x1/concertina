package io.github.r1x1.concertina


import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

class MainActivity : ComponentActivity() {
    private val model: RexModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        AlertDestinations(BackgroundAlerts.preferences(this)).consume(intent?.data)?.let(model::openAlert)
        intent?.data=null
    }
    override fun onNewIntent(intent: Intent) {super.onNewIntent(intent);consumeAlert(intent)}
    override fun onWindowFocusChanged(hasFocus: Boolean) {super.onWindowFocusChanged(hasFocus);model.windowFocusChanged(hasFocus)}
    override fun onStart(){super.onStart();BackgroundAlerts.foreground.value=true;model.resume()}
    override fun onStop(){if(!isChangingConfigurations) BackgroundAlerts.foreground.value=false;model.pause();super.onStop()}
}

@Composable internal fun ConcertinaTheme(dark: Boolean,theme: AppTheme,content: @Composable ()->Unit) {
    val colors = theme.resolveColors(dark)
    CompositionLocalProvider(LocalTerminalPalette provides colors.terminal) {
        MaterialTheme(colorScheme=colors.scheme,content=content)
    }
}

private enum class Page { WORKSPACE, ACTIONS, PREFERENCES, APPEARANCE, FONT, KEYBOARD, CTRL, VIM, ALERTS, ABOUT, SERVERS, SERVER_EDITOR, FORWARDS, NETWORK, SSH }

@Composable internal fun ConcertinaApp(model: RexModel) {
    FloatingNoticeLayer { ConcertinaContent(model) }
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
    val imageCommit: (android.net.Uri,()->Unit)->Boolean={uri,release->
        val target=model.imageTarget()
        if(target==null) model.attachImage(uri,target,release)
        else {withUploadNetwork({model.attachImage(uri,target,release)}) {
            release()
            model.images.notice="Allow local network access to attach this file."
        };true}
    }
    val photoPicker=rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {uri->
        val target=model.pendingImageTarget;model.pendingImageTarget=null
        if(uri!=null) withUploadNetwork({model.attachImage(uri,target)})
    }
    fun chooseImage() {
        val target=model.imageTarget()
        if(target==null) {model.images.notice="Take control of a pane before attaching a file.";return}
        model.pendingImageTarget=target
        try {
            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: android.content.ActivityNotFoundException) {
            model.pendingImageTarget=null
            model.images.notice="Android couldn't open the image picker."
        }
    }
    // Rex accepts any file type, so the document picker allows everything.
    val filePicker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {uri->
        val target=model.pendingImageTarget;model.pendingImageTarget=null
        if(uri!=null) withUploadNetwork({model.attachImage(uri,target)})
    }
    fun chooseFile() {
        val target=model.imageTarget()
        if(target==null) {model.images.notice="Take control of a pane before attaching a file.";return}
        model.pendingImageTarget=target
        try {
            filePicker.launch(arrayOf("*/*"))
        } catch (_: android.content.ActivityNotFoundException) {
            model.pendingImageTarget=null
            model.images.notice="Android couldn't open the file picker."
        }
    }

    val browserState=rememberSaveableStateHolder()
    var browserQuery by rememberSaveable { mutableStateOf("") }
    CompositionLocalProvider(LocalKeepScreenAwake provides model.keepScreenAwake) {
        key(model.activeServerId, model.activeServer.endpoint) {
            ConcertinaWorkspace(model,model.activeClient,browserState,browserQuery,{browserQuery=it},imageCommit,::chooseImage,::chooseFile) { action ->
                withUploadNetwork(action)
            }
        }
    }
    model.images.state?.let { upload ->
        val outcome = upload.phase.takeIf { it == ImagePhase.SUCCESS || it == ImagePhase.FAILED }
        FloatingNotice(upload.target to outcome, timeout = if (outcome == ImagePhase.FAILED) 12_000L else null,
            onDismiss = { if (outcome == ImagePhase.FAILED && model.images.state == upload) model.images.cancel() }) {
            ImageUploadOverlay(upload, model.images::retry, model.images::cancel, retryable = model.images.retryable)
        }
    }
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
    MessageNotice(model.notificationNotice) { model.notificationNotice = "" }
    MessageNotice(model.images.notice) { model.images.notice = "" }
    MessageNotice(model.sessionActionError, error = true) { model.sessionActionError = "" }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun ConcertinaWorkspace(
    model: RexModel, client: RexConnection,
    browserState: SaveableStateHolder, browserQuery: String, onBrowserQuery: (String)->Unit,
    imageCommit: (android.net.Uri,()->Unit)->Boolean, chooseImage: ()->Unit, chooseFile: ()->Unit,
    withUploadNetwork: (()->Unit)->Unit,
) {
    val state by client.chromeState.collectAsState()
    val nav=client.navigationRequest
    val session=nav.session ?: state.selectedSession
    val preview=state.phase=="preview"
    val selected=nav.block ?: state.selectedBlock.ifBlank {if(preview) "preview" else ""}
    val windows=when {
        preview -> listOf(WindowItem("preview","Preview",listOf(BlockItem("preview","Shell"))))
        session!=state.selectedSession -> emptyList()
        else -> client.orderedWindows(state)
    }
    val sessionLabel=if(preview) "Preview" else state.sessions.firstOrNull {it.id==session}?.label.orEmpty()
    val window=windows.firstOrNull {w->w.blocks.any {it.id==selected}}
    val block=window?.blocks?.firstOrNull {it.id==selected}
    val program=state.programs[selected] ?: ProgramIdentity.Terminal
    val title=program.paneTitle(block?.label.orEmpty(),state.titles[selected].orEmpty())
    val ready=state.connected && !nav.pending && !state.creating
    val controlled=ready && state.controlled && client.hasScreen
    val phase=if(model.activeConnectionRequested && state.phase in listOf("disconnected","paused")) {
        if(client.hasScreen) "reconnecting" else "connecting"
    } else state.phase
    var browserOpen by rememberSaveable {mutableStateOf(!model.openFocusedPane)}
    val noPane = ready && selected.isBlank()
    val browsing = (browserOpen && !model.openFocusedPane) || noPane
    val workspaceMotion = Modifier.navigateSurface(if (browsing) 0 else 1)
    LaunchedEffect(noPane) { if (noPane) browserOpen = true }
    var page by rememberSaveable {mutableStateOf(Page.WORKSPACE)}
    var editingServerId by rememberSaveable {mutableStateOf<String?>(null)}
    var preferencePage by rememberSaveable {mutableStateOf(PreferencesPage.INDEX)}
    var parents by rememberSaveable { mutableStateOf<List<Page>>(emptyList()) }
    var newSessionServer by remember {mutableStateOf<ServerProfile?>(null)}
    var closeTarget by remember(session) {mutableStateOf<TerminalCloseTarget?>(null)}
    var terminalView by remember {mutableStateOf<TerminalView?>(null)}
    val keyboardShown=WindowInsets.isImeVisible
    val focusManager=LocalFocusManager.current
    val ime=LocalSoftwareKeyboardController.current
    val palette=LocalTerminalPalette.current
    val context=LocalContext.current
    ConnectionNotice(phase, model.networkAvailable, client::retryNow, state.error)
    if (connectionMessage(phase, model.networkAvailable) == null) MessageNotice(state.error, error = true)
    CloseNotice(state, ready, client::undoClose)
    fun dismissInput() {
        terminalView?.flushComposingText()
        terminalView?.hideKeyboard()
        focusManager.clearFocus()
        ime?.hide()
        client.cancelKeyRepeats()
    }
    fun go(destination: Page) {
        dismissInput()
        if(destination==Page.PREFERENCES) preferencePage=PreferencesPage.INDEX
        if (destination == Page.WORKSPACE) parents = emptyList()
        else if (page != destination && page != Page.ACTIONS) parents = parents + page
        page=destination
    }
    fun back() {
        page = parents.lastOrNull() ?: Page.WORKSPACE
        parents = parents.dropLast(1)
    }
    fun openServerEditor(id: String?) {
        editingServerId = id
        go(Page.SERVER_EDITOR)
    }
    fun showBrowser() {
        go(Page.WORKSPACE)
        browserOpen=true
    }
    fun focusPaneTarget(id: String): Boolean {
        if (!preview && !client.focusPane(id)) return false
        if (browsing) dismissInput()
        parents = emptyList()
        page=Page.WORKSPACE
        browserOpen=false
        return true
    }
    fun openPane(id: String) { focusPaneTarget(id) }
    LaunchedEffect(model.openFocusedPane) {
        if(model.openFocusedPane) {
            dismissInput()
            browserOpen=false
            parents=emptyList()
            page=Page.WORKSPACE
            model.openFocusedPane=false
        }
    }
    LaunchedEffect(palette) {model.updateTerminalTheme(palette)}
    val workspaceVisible=page==Page.WORKSPACE && newSessionServer==null && closeTarget==null
    val showingPane=!browsing && workspaceVisible
    val hasFrame by client.displayLayout.collectAsState()
    DisposableEffect(model,model.activeServerId,session,selected,ready,showingPane,hasFrame.hasScreen) {
        model.setVisibleActivityPanes(if(ready && showingPane && selected==state.selectedBlock && hasFrame.hasScreen)
            WatchedPanes(model.activeServerId,model.activeServer.endpoint,session,selected,setOf(selected)) else null)
        onDispose {model.setVisibleActivityPanes(null)}
    }
    BackHandler(enabled=workspaceVisible && !keyboardShown && (!browsing || browserQuery.isNotEmpty())) {
        if(browsing) onBrowserQuery("") else showBrowser()
    }
    LaunchedEffect(ready,selected,showingPane,terminalView,hasFrame.hasScreen) {
        if(ready && showingPane && terminalView!=null) client.claimActivePane()
    }
    fun pasteClipboard(): Boolean = runCatching {
        pasteTerminalClipboard(context,{uri->imageCommit(uri,{})},client::paste)
    }.getOrElse {model.images.notice="Could not read the clipboard file. Try Attach file instead.";false}
    fun openLink(url: String) {
        val path=TerminalLinks.filePath(url)
        val local=LoopbackLink.parse(url)
        val active=ready && showingPane && selected==state.selectedBlock && session.isNotBlank()
        val server=model.activeServer
        when {
            path!=null && active -> model.downloads.offer(FileDownloadTarget(server,session,selected,path))
            path!=null -> model.downloads.notice="Reconnect to download this file."
            local==null -> PortForwards.openBrowser(context,url)
            active -> withUploadNetwork({if(model.servers.any {it.id==server.id && it.endpoint==server.endpoint}) PortForwards.openLink(server,session,local)})
            else -> model.images.notice="Reconnect to forward this link."
        }
    }
    fun keyboard() {
        if(controlled && keyboardShown) terminalView?.hideKeyboard()
        else if(controlled) terminalView?.keyboard() else client.takeControl()
    }
    val workspaceAvailable=preview || state.connected || client.hasScreen || model.hasRequestedConnections || model.connectedCount>0
    Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal+WindowInsetsSides.Top))
            .imePadding().navigationBarsPadding()) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    !workspaceAvailable -> {
                        if(model.servers.isEmpty()) EmptyServerContent(onAdd={openServerEditor(null)},onPreview={model.previewServer(model.activeServerId)})
                        else {
                            val colors=MaterialTheme.colorScheme
                            val cardShape=RoundedCornerShape(20.dp)
                            Box(Modifier.fillMaxSize().padding(24.dp),contentAlignment=Alignment.Center) {
                                Column(
                                    Modifier
                                        .widthIn(max=340.dp)
                                        .fillMaxWidth()
                                        .clip(cardShape)
                                        .background(colors.surfaceContainer)
                                        .border(1.dp,colors.outline.copy(alpha=0.48f),cardShape)
                                        .padding(horizontal=24.dp,vertical=28.dp),
                                    verticalArrangement=Arrangement.spacedBy(10.dp),
                                    horizontalAlignment=Alignment.CenterHorizontally,
                                ) {
                                    Box(
                                        Modifier
                                            .size(56.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(colors.surfaceContainerHigh)
                                            .border(1.dp,colors.outline.copy(alpha=0.45f),RoundedCornerShape(16.dp)),
                                        contentAlignment=Alignment.Center,
                                    ) {
                                        ServerGlyph(model.activeServer.icon,Modifier.size(28.dp),colors.onSurface)
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        model.activeServer.label,
                                        style=SettingsType.title,
                                        textAlign=TextAlign.Center,
                                        maxLines=2,
                                        overflow=TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        model.activeServer.endpoint,
                                        style=SettingsType.detail.copy(fontFamily=MonoUi,fontSize=12.5.sp),
                                        color=colors.onSurfaceVariant,
                                        textAlign=TextAlign.Center,
                                        maxLines=2,
                                        overflow=TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Button(
                                        onClick={model.connectServer(model.activeServerId)},
                                        modifier=Modifier.fillMaxWidth(),
                                        shape=RoundedCornerShape(12.dp),
                                        contentPadding=PaddingValues(vertical=12.dp),
                                    ) { Text("Connect",style=SettingsType.paneTitle) }
                                    TextButton(
                                        onClick={go(Page.SERVERS)},
                                        shape=RoundedCornerShape(12.dp),
                                    ) { Text("Servers",style=SettingsType.row) }
                                }
                            }
                        }
                    }
                    browsing -> Column(workspaceMotion) {
                        browserState.SaveableStateProvider("workspaceBrowser") {
                            WorkspaceBrowser(model,client,state,windows,session,selected,sessionLabel,ready,browserQuery,onBrowserQuery,
                                onPane=::openPane,onOpenCatalog=model::openCatalogPane,onSelectSession=model::selectSessionTarget,
                                onServers={go(Page.SERVERS)},onEditServer=::openServerEditor,onNewSession={server->dismissInput();newSessionServer=server},
                                onMenu={go(Page.ACTIONS)},onClose={closeTarget=it},visibleToUser=workspaceVisible)
                        }
                    }
                    else -> Column(workspaceMotion) {
                        val visibleBlocks = window?.visiblePanes().orEmpty()
                        val siblings = visibleBlocks.map { it.id }
                        val swipeTabs = remember(windows, state.programs, state.titles) {
                            buildSwipeTabs(windows, state)
                        }
                        val canNavigatePanes = (state.connected && !state.creating) || preview
                        val steadyControlled = rememberSteadyFlag(controlled, state.connected || preview)
                        val activityByBlock = remember(state.activity, session) {
                            state.activity
                                .filter { it.session == session }
                                .groupBy { it.block }
                                .mapValues { (_, items) -> items.minByOrNull { it.state.priority } }
                        }
                        val paneStatus = paneTileStatus(state, activityByBlock[selected], selected, unread = 0)
                        val siblingItems = visibleBlocks.map { item ->
                            val siblingProgram = state.programs[item.id] ?: ProgramIdentity.Terminal
                            val siblingTitle = siblingProgram.paneTitle(item.label, state.titles[item.id].orEmpty())
                            val siblingStatus = paneTileStatus(state, activityByBlock[item.id], item.id, unread = 0)
                            PaneSibling(item.id, siblingTitle, siblingProgram, siblingStatus)
                        }
                        PaneStatusBar(
                            title = title,
                            program = program,
                            status = paneStatus,
                            phase = phase,
                            networkAvailable = model.networkAvailable,
                            ready = ready,
                            controlled = steadyControlled,
                            directory = state.directories[selected].orEmpty(),
                            sessionLabel = sessionLabel,
                            siblings = siblingItems,
                            selectedId = selected,
                            onBrowser = ::showBrowser,
                            onSelectPane = ::openPane,
                            onMenu = { go(Page.ACTIONS) },
                        )
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            FocusedPane(
                                client, state, selected, model.fontSize, controlled, showingPane, model.enterSubmits,
                                imageCommit, ::pasteClipboard, ::openLink, { terminalView = it },
                                onSwipe = { step ->
                                    if (canNavigatePanes) {
                                        resolveSwipeNeighbor(swipeTabs, selected, step)?.let { focusPaneTarget(it.pane.id) }
                                    }
                                },
                                panes = if (canNavigatePanes) siblings else emptyList(),
                                onNotice = { model.notificationNotice = it },
                                tabs = if (canNavigatePanes) swipeTabs else emptyList(),
                                onOpenPane = ::focusPaneTarget,
                            )
                            if(ready && showingPane && model.neovimShortcutsEnabled && program.kind==ProgramKind.NEOVIM &&
                                selected !in state.cachedPrograms && model.neovimShortcuts.isNotEmpty()) {
                                NeovimShortcutButton(model.neovimShortcuts,client.keyTarget(),controlled,
                                    onChoose=client::neovimShortcut,onCustomize={go(Page.VIM)},layout=model.neovimShortcutLayout,
                                    effect=model.neovimShortcutEffect,hapticsEnabled=model.neovimShortcutHaptics,
                                    modifier=Modifier.fillMaxSize(),position=model.neovimShortcutPosition,onPosition=model::moveNeovimShortcut,bottomInset=4.dp)
                            }
                            OtherOwnerNotice(selected,state.otherOwner && !controlled,ready,client.screenDimensions,{client.takeControl(false)})
                        }
                        PaneInputRow(
                            model, client, state, title, controlled, ready, keyboardShown,
                            ::showBrowser, ::keyboard, { go(Page.ACTIONS) }, ::pasteClipboard,
                            onCustomizeToolbar = { go(Page.KEYBOARD) },
                        )
                    }
                }
                CalmActivityHairline(state.creating || nav.pending)
            }
        }
    }
    if(page==Page.ACTIONS) {
        val resume=ready && !browsing && state.supportsProgramResume && block!=null
        if(resume) DisposableEffect(client,session,selected,state.connectionEpoch,state.navigationId) {
            client.watchProgramResume(state,true);onDispose {client.watchProgramResume(state,false)}
        }
        WorkspaceActions(if(browsing) "Workspace" else title,if(preview) "Preview" else model.activeServer.label,
            pane=!browsing && block!=null, controlled=controlled, ready=ready, dimensions=client.screenDimensions,
            onControl={if(controlled) client.releaseControl() else client.takeControl(false)},onPaste=::pasteClipboard,
            onImage=chooseImage,onFile=chooseFile,onCopy={client.terminal.value?.let { screen->
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Terminal",screen.visibleText()))
            }},onServers={go(Page.SERVERS)},onPreferences={go(Page.PREFERENCES)},onForwards={go(Page.FORWARDS)},
            onBrowser=if(browsing) null else ::showBrowser,onDismiss=::back,
            onClosePane=block?.let { {closeTarget=TerminalCloseTarget(session,it.id,title,false,listOf(it.id))} },
            programResume=if(resume) state.programResume else null)
    }
    if (page != Page.WORKSPACE && page != Page.ACTIONS) SettingsWindow(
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
                onControlItems={go(Page.CTRL)},onNeovim={go(Page.VIM)},onNetwork={go(Page.NETWORK)},onSshKeys={go(Page.SSH)},
                onAlerts={go(Page.ALERTS)},onAbout={go(Page.ABOUT)},onClose=::back,page=preferencePage,onPage={preferencePage=it})
            Page.APPEARANCE -> AppearanceSheet(model.appearance,model.themes,model.theme(false),model.theme(true),model::changeAppearance,model::chooseTheme,onClose=::back)
            Page.FONT -> FontSizeDialog(model.fontSize,model::changeFontSize,onClose=::back)
            Page.CTRL -> ControlShortcutsSheet(model.controlItems,model::saveControlShortcuts,onClose=::back)
            Page.KEYBOARD -> KeyboardToolbarSheet(model.toolbarKeys,model::changeToolbar,onClose=::back)
            Page.VIM -> NeovimShortcutsSheet(model.neovimShortcuts,model::saveNeovimShortcuts,onClose=::back,
                enabled=model.neovimShortcutsEnabled,onEnabled=model::enableNeovimShortcuts,layout=model.neovimShortcutLayout,
                onLayout=model::changeNeovimShortcutLayout,effect=model.neovimShortcutEffect,onEffect=model::changeNeovimShortcutEffect,
                hapticsEnabled=model.neovimShortcutHaptics,onHaptics=model::changeNeovimShortcutHaptics)
            Page.NETWORK -> NetworkSheet(model.activeServer,state.connected,onClose=::back)
            Page.SSH -> SshKeysSheet(onClose=::back)
            Page.ABOUT -> AboutSheet(onClose=::back, onNotice={model.notificationNotice=it})
            Page.ALERTS -> BackgroundAlertsSheet(model,onClose=::back)
            Page.SERVERS -> ServersSheet(model,serverListState,onEditor=::openServerEditor,onDismiss=::back)
            Page.SERVER_EDITOR -> {
                val server = model.servers.firstOrNull { it.id == editingServerId }
                if (editingServerId != null && server == null) {
                    LaunchedEffect(editingServerId) { back() }
                } else {
                    ServerEditor(server, onClose = ::back, status = model.serverStatuses[server?.id] ?: ServerStatus(),
                        backDescription = if (parents.lastOrNull() == Page.SERVERS) "Back to servers" else "Back to workspace",
                        onRemove = server?.let { profile -> { model.forgetServer(profile.id) } },
                        onSave = { label, url, icon -> model.saveServer(server?.id, label, url, icon) })
                }
            }
            Page.FORWARDS -> PortForwardSheet(model.forwardServers(),model.activeServerId,onClose=::back,onStart={id->
                withUploadNetwork({
                    val saved=PortForwards.items.firstOrNull {it.id==id}
                    val target=saved?.let {connectedForwardServer(model.forwardServers(),it.serverId,it.endpoint)}
                    if(saved!=null && target!=null) {
                        PortForwards.update(saved.copy(session=target.session,server=target.profile.label))
                        PortForwards.requestStart(id)
                    } else PortForwards.notice=if(saved==null) "That saved forward is no longer available."
                        else "Connect ${saved.server} to start this forward."
                })
            }) {requested,host,port,local->
                val serverId=requested.profile.id
                val endpoint=requested.profile.endpoint
                withUploadNetwork({
                    val target=connectedForwardServer(model.forwardServers(),serverId,endpoint)
                    if(target!=null) PortForwards.start(target.profile,target.session,host,port,local)
                    else PortForwards.notice="Reconnect ${requested.profile.label} before adding this forward."
                })
            }
            else -> Unit
        }
    }
    newSessionServer?.let {server->
        val connected=model.servers.any {it.id==server.id && it.endpoint==server.endpoint} && model.serverStatuses[server.id]?.connected==true
        NewSessionDialog(server.label,connected && (server.id!=model.activeServerId || ready),
            {label->model.createSessionOn(server,label)}) {newSessionServer=null}
    }
    closeTarget?.let {target->
        val objectName=if(target.tab) "tab" else "pane"
        val canClose=target.matches(state)
        AlertDialog(onDismissRequest={closeTarget=null},title={Text("Close ${target.label}?")},
            text={Text(if(!canClose) "This $objectName has changed. Open its menu again to review it."
                else if(state.supportsUndoClose) "You can briefly undo closing this $objectName."
                else if(target.tab) "This ends the programs in all ${target.blocks.size} panes." else "This ends the program running in this pane.")},
            confirmButton={TextButton(enabled=ready && canClose,onClick={
                closeTarget=null
                if(target.matches(client.state.value)) {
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
