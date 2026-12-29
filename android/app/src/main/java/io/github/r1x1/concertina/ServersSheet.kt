package io.github.r1x1.concertina

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable internal fun EmptyServerContent(onAdd: ()->Unit)=EmptyServerContent(onAdd,null)

@Composable internal fun EmptyServerContent(onAdd: ()->Unit,onPreview: (()->Unit)?) {
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
        Column(Modifier.widthIn(max=368.dp).verticalScroll(rememberScrollState()).padding(horizontal=24.dp,vertical=32.dp),horizontalAlignment=Alignment.CenterHorizontally,
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Image(painterResource(R.drawable.concertina_mark),contentDescription=null,modifier=Modifier.size(52.dp))
            Text("Connect a Rex server",style=SettingsType.title,textAlign=TextAlign.Center)
            Spacer(Modifier.height(4.dp))
            Button(onClick=onAdd) {
                ChromeSymbol(ChromeIcon.ADD,Modifier.size(18.dp),color=LocalContentColor.current)
                Spacer(Modifier.width(6.dp))
                Text("Add server")
            }
            onPreview?.let {preview->TextButton(onClick=preview) {Text("Try preview")}}
        }
    }
}

@Composable internal fun ServersSheet(model: RexModel,scroll: LazyListState,onEditor: (String?)->Unit,onDismiss: ()->Unit) {
    var reordering by rememberSaveable { mutableStateOf(false) }
    val order = rememberInlineReorder(scroll, if (reordering) model.servers.map { it.id } else emptyList(), model::moveServer)
    LaunchedEffect(order != null) { if (order == null) reordering = false }
    val subtitle="${model.connectedCount} of ${model.servers.size} connected"
    val activity=remember(model.activitySources) {model.activitySources.associateBy {it.server.id}}
    SettingsDrawer("Servers","Close servers",onDismiss,
        onBack = if (order != null) ({ reordering = false }) else null,
        backDescription = "Finish reordering servers",
        subtitle = if (order != null) "Drag the grips to reorder" else subtitle,
        headerActions = {
            if (model.servers.size > 1) TextButton(onClick = { reordering = !reordering }) {
                Text(if (order == null) "Reorder" else "Done", style = SettingsType.row)
            }
            if (order == null) ChromeButton(ChromeIcon.ADD, "Add server") { onEditor(null) }
        },
    ) {
        InlineNotices {
            MessageNotice("The list changed. Try moving the item again.".takeIf { order?.failed == true }, error = true)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f).inlineReorderGestures(order),state=scroll,
            contentPadding=PaddingValues(bottom=20.dp)) {
            if(model.servers.isEmpty()) item {
                Text("Add a server to start terminal sessions.",Modifier.padding(16.dp),style=SettingsType.detail,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val servers = order?.displayOrder(model.servers) { it.id } ?: model.servers
            items(servers,key={it.id}) {server->
                val source=activity[server.id]?.takeIf {it.connected}
                InlineReorderRow(order, server.id, server.label) {
                    ServerDrawerRow(
                        server,model.serverStatuses[server.id] ?: ServerStatus(),server.id==model.activeServerId,
                        unread=source?.items?.any {it.notifiable && it.key !in source.seen}==true,
                        working=source?.items?.any {it.state==ActivityState.WORKING}==true,
                        onSelect={onDismiss();model.connectServer(server.id)},
                        onEdit={onEditor(server.id)},
                        reordering = order != null,
                    )
                }
            }
        }
    }
}

@Composable internal fun ServerDrawerRow(
    server: ServerProfile,status: ServerStatus,selected: Boolean,unread: Boolean,working: Boolean,
    onSelect: ()->Unit,onEdit: ()->Unit,reordering: Boolean = false,
) {
    val colors=MaterialTheme.colorScheme
    val failed=status.phase=="error"
    val connection=if (server.enabled) status.label else "Disabled"
    val accessibilityStatus=listOfNotNull(connection,"Viewing".takeIf {selected},"Working".takeIf {working},
        "Unread activity".takeIf {unread}).joinToString(", ")
    val labelColor=if(selected) colors.primary else colors.onSurface
    Row(Modifier.fillMaxWidth().background(colors.surface).padding(end=12.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min=64.dp)
            .selectable(selected,enabled = server.enabled && !reordering,role=Role.RadioButton,onClick=onSelect)
            .semantics {
                contentDescription="Server ${server.label}"
                stateDescription=accessibilityStatus
            }
            .padding(start=12.dp,end=8.dp,top=10.dp,bottom=10.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Box(Modifier.width(3.dp).height(22.dp)
                .then(if(selected) Modifier.background(colors.primary,RoundedCornerShape(2.dp)) else Modifier))
            Box(Modifier.size(36.dp),contentAlignment=Alignment.Center) {
                ServerGlyph(server.icon,Modifier.size(22.dp),if(selected || working) colors.primary else labelColor)
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(1.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(server.label,Modifier.weight(1f),style=SettingsType.paneTitle,
                        color=labelColor,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(status.version.takeIf {server.enabled && status.connected && it.isNotBlank()} ?: connection,
                        Modifier.widthIn(max=118.dp),style=SettingsType.paneDetail,
                        color=if(failed) colors.error else colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(server.endpoint,Modifier.weight(1f),style=SettingsType.paneDetail,fontFamily=MonoUi,
                        color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                    if(unread) Text("New activity",style=SettingsType.paneDetail,color=colors.primary)
                }
                if(failed && status.error.isNotBlank()) {
                    Text(status.error,style=SettingsType.paneDetail,color=colors.error,maxLines=2,overflow=TextOverflow.Ellipsis)
                }
            }
        }
        if (!reordering) ChromeButton(ChromeIcon.EDIT,"Edit server ${server.label}",onClick=onEdit)
    }
    HorizontalDivider(Modifier.padding(start=56.dp),color=colors.outlineVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun ServerEditor(
    server: ServerProfile?,onClose: ()->Unit,status: ServerStatus=ServerStatus(),
    onDisconnect: (() -> Unit)?=null,onRemove: (() -> Unit)?=null,backDescription: String="Back to servers",
    urlChangeImpact: (String)->ServerUrlChangeImpact={ServerUrlChangeImpact()},
    disabledEndpoints: Set<String> = emptySet(),
    onSave: (ServerProfile)->String?,
) {
    fun tailnetRunning(status: org.json.JSONObject)=status.optJSONObject("tailscale")?.optString("BackendState")=="Running"
    val tailnetConnected by remember {NetworkSettings.tailState.map {tailnetRunning(it)}}
        .collectAsStateWithLifecycle(false)
    val savedRoute=remember(server?.endpoint) {NetworkSettings.route(server?.endpoint.orEmpty())}
    val savedKey=remember(server?.endpoint) {NetworkSettings.selectedKey(server?.endpoint.orEmpty())}
    var name by rememberSaveable(server?.id) {mutableStateOf(server?.label.orEmpty())}
    var enabled by rememberSaveable(server?.id) { mutableStateOf(server?.enabled ?: true) }
    var endpoint by rememberSaveable(server?.id) {mutableStateOf(server?.endpoint.orEmpty())}
    var icon by rememberSaveable(server?.id) {mutableStateOf(server?.icon ?: ServerIcon.GLOBE)}
    var distribution by rememberSaveable(server?.id) { mutableStateOf(server?.wslDistribution ?: DEFAULT_WSL_DISTRIBUTION) }
    var shellChoice by rememberSaveable(server?.id) { mutableStateOf(server?.windowsShell ?: WindowsShell.WSL) }
    var shellEndpoint by rememberSaveable(server?.id) { mutableStateOf(server?.endpoint) }
    var error by remember {mutableStateOf<String?>(null)}
    var route by rememberSaveable(server?.id) {mutableStateOf(savedRoute)}
    var selectedKey by rememberSaveable(server?.id) {mutableStateOf(savedKey)}
    var routesOpen by remember {mutableStateOf(false)}
    var networkOpen by rememberSaveable {mutableStateOf(false)}
    var confirmation by remember(server?.id) {mutableStateOf<ServerConfirmation?>(null)}
    var pendingUrlChange by remember(server?.id) {mutableStateOf<ServerProfile?>(null)}
    var busy by remember {mutableStateOf(false)}
    val scope=rememberCoroutineScope()
    val scroll=rememberScrollState()
    val colors=MaterialTheme.colorScheme
    val shape=RoundedCornerShape(10.dp)
    val normalized=remember(endpoint) {runCatching {ServerProfile.normalizeEndpoint(endpoint)}.getOrNull()}
    val ssh=normalized?.startsWith("ssh://")==true
    val changeImpact=server?.takeIf {normalized!=null && normalized!=it.endpoint}?.let {urlChangeImpact(it.id)}
    val savedConnection=normalized!=null && normalized==server?.endpoint &&
        route==savedRoute && (!ssh || selectedKey==savedKey)
    val reachable = status.connected && savedConnection
    val windowsShell = shellChoice.takeIf { shellEndpoint == normalized } ?: WindowsShell.WSL

    // A draft cannot lift the saved restriction before Save, even in Add server.
    val checkAllowed=enabled && server?.enabled != false && normalized!=null &&
        normalized !in disabledEndpoints && !busy && !networkOpen
    val checkingKey=selectedKey.takeIf {ssh}
    var urlCheck by remember(normalized,route,checkingKey,checkAllowed,tailnetConnected) {
        mutableStateOf<ServerUrlCheck>(ServerUrlCheck.Editing)
    }
    var checkAttempt by remember {mutableIntStateOf(0)}
    LaunchedEffect(normalized,route,checkingKey,checkAllowed,tailnetConnected,reachable,checkAttempt) {
        if(normalized==null || !checkAllowed || reachable) return@LaunchedEffect
        urlCheck=ServerUrlCheck.Editing
        delay(700)
        if(route==ServerNetworkRoute.BUILTIN && !tailnetConnected) {
            urlCheck=ServerUrlCheck.Error("Connect to built-in Tailscale first")
        } else {
            urlCheck=ServerUrlCheck.Checking
            urlCheck=NetworkSettings.checkServer(normalized,route,checkingKey)
        }
    }
    val urlState = if (reachable) ServerUrlCheck.Reachable(status.info) else urlCheck
    val info = (urlState as? ServerUrlCheck.Reachable)?.info ?: status.info.takeIf { savedConnection }

    fun save(profile: ServerProfile) {
        if(busy) return
        val requestedRoute=route
        val requestedKey=selectedKey
        val usesKey=profile.endpoint.startsWith("ssh://")
        busy=true
        error=null
        scope.launch {
            val previousRoute=NetworkSettings.route(profile.endpoint)
            val previousKey=NetworkSettings.selectedKey(profile.endpoint)
            var committed=false
            try {
                error=NetworkSettings.saveRoute(profile.endpoint,requestedRoute) ?:
                    (if(usesKey) NetworkSettings.assignKey(profile.endpoint,requestedKey) else null) ?:
                    onSave(profile)
                committed=error==null
            } catch(cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch(failure: Exception) {
                error=failure.message ?: "Could not save server"
            } finally {
                if(!committed) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    if(previousRoute!=requestedRoute) NetworkSettings.saveRoute(profile.endpoint,previousRoute)
                    if(usesKey && previousKey!=requestedKey) NetworkSettings.assignKey(profile.endpoint,previousKey)
                }
                busy=false
            }
            if(committed) onClose()
        }
    }

    fun requestSave() {
        if(busy) return
        val profile = runCatching {
            ServerProfile.create(name, endpoint, icon = icon, windowsShell = windowsShell,
                wslDistribution = distribution.trim().ifEmpty {DEFAULT_WSL_DISTRIBUTION}, enabled = enabled)
        }.getOrElse { error = it.message; return }
        if(server!=null && profile.endpoint!=server.endpoint && urlChangeImpact(server.id).requiresConfirmation) {
            pendingUrlChange=profile
        } else save(profile)
    }

    if(networkOpen) {
        NetworkSheet(depth=1,onClose={networkOpen=false})
        return
    }

    SettingsDrawer(if(server==null) "Add server" else "Edit server","Close server editor",onClose,
        onBack=onClose.takeIf {server!=null},backDescription=backDescription,surfaceColor=colors.surface,
        dismissEnabled=!busy,headerActions={
            TextButton(::requestSave,enabled=endpoint.isNotBlank() && !busy,modifier=Modifier.padding(end=4.dp),
                contentPadding=PaddingValues(horizontal=12.dp,vertical=6.dp)) {
                Text(if(busy) "Saving…" else if(server==null) "Save & connect" else "Save",style=SettingsType.row)
            }
        }) {
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll)
            .padding(horizontal=16.dp).padding(top=12.dp,bottom=if(server==null) 28.dp else 12.dp),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                ServerIconPicker(icon,compact=true,enabled=!busy) {icon=it}
                OutlinedTextField(name,{name=it;error=null},Modifier.weight(1f),
                    label={Text(if(server==null) "Name (optional)" else "Name")},singleLine=true,
                    enabled=!busy,textStyle=SettingsType.body,shape=shape)
            }
            if (server != null) {
                ServerEnabledRow(server.enabled, enabled, busy) { enabled = it }
            }
            val connectionNetwork: @Composable ()->Unit = {
                Column {
                    ExposedDropdownMenuBox(routesOpen,{if(!busy) routesOpen=it}) {
                        OutlinedTextField(route.label,{},Modifier.fillMaxWidth()
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable,enabled=!busy),
                            readOnly=true,enabled=!busy,singleLine=true,shape=shape,textStyle=SettingsType.body,
                            label={Text("Connection network")},trailingIcon={ExposedDropdownMenuDefaults.TrailingIcon(routesOpen)},
                            supportingText={Text(if(route==ServerNetworkRoute.BUILTIN)
                                "Use a tailnet IP or device name." else "Use this phone's network and existing VPN.",style=SettingsType.detail)})
                        ExposedDropdownMenu(routesOpen,{routesOpen=false},shape=RaisedMenuShape,
                            containerColor=colors.surfaceContainerHigh,border=colors.raisedMenuBorder()) {
                            ServerNetworkRoute.entries.forEach {choice->
                                DropdownMenuItem(text={Text(choice.label,style=SettingsType.row)},
                                    modifier=Modifier.semantics {selected=route==choice},
                                    trailingIcon={if(route==choice) ChromeSymbol(ChromeIcon.CHECK,Modifier.size(16.dp),colors.primary)},
                                    onClick={route=choice;routesOpen=false;error=null})
                            }
                        }
                    }
                    if(route==ServerNetworkRoute.BUILTIN) TextButton(onClick={networkOpen=true},enabled=!busy,
                        modifier=Modifier.padding(start=6.dp)) {
                        Text("Tailscale settings",style=SettingsType.detail)
                    }
                }
            }
            if(server!=null && normalized!=null) connectionNetwork()
            OutlinedTextField(endpoint,{endpoint=it;error=null},Modifier.fillMaxWidth(),label={Text("Server URL")},singleLine=true,
                enabled=!busy,isError=urlState is ServerUrlCheck.Error,textStyle=SettingsType.body.copy(fontFamily=MonoUi),shape=shape,
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri),
                placeholder={Text("https://host.tailnet.ts.net",style=SettingsType.detail,fontFamily=MonoUi)},
                supportingText={Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    ServerUrlStatus(urlState)
                    changeImpact?.let {Text(it.description,style=SettingsType.detail,color=colors.onSurfaceVariant)}
                }})
            if(route==ServerNetworkRoute.PHONE && urlState is ServerUrlCheck.Error)
                LocalNetworkPermissionAction(onGranted={checkAttempt++})
            if (info != null) {
                ServerDetails(
                    info, status.identity.takeIf { reachable }.orEmpty(),
                    Modifier.fillMaxWidth().background(colors.surfaceContainerLow, shape).padding(12.dp),
                )
                if (info.windows) {
                    WindowsShellField(windowsShell, enabled = !busy) { choice ->
                        shellChoice = choice
                        shellEndpoint = normalized
                        error = null
                    }
                    OutlinedTextField(distribution,{distribution=it;error=null},Modifier.fillMaxWidth(),
                        label={Text("WSL distribution for file links")},enabled=!busy,singleLine=true,
                        placeholder={Text(DEFAULT_WSL_DISTRIBUTION)},shape=shape,textStyle=SettingsType.body)
                }
            }
            if(server==null && endpoint.isBlank()) {
                if(tailnetConnected) {
                    val network by NetworkSettings.status.collectAsStateWithLifecycle()
                    val tailnet=network.optJSONObject("tailscale")
                    TailscaleDevicePicker(remember(tailnet) {tailscaleDevices(tailnet)},loading=tailnet?.has("Peer")!=true) {device->
                        endpoint="https://${device.address}"
                        route=ServerNetworkRoute.BUILTIN
                        if(name.isBlank()) name=device.name
                    }
                } else TextButton(onClick={networkOpen=true},enabled=!busy) {
                    Text("Choose from Tailscale devices",style=SettingsType.row)
                }
            }
            if(server==null && normalized!=null) connectionNetwork()
            if(ssh) SshKeyEditor(selectedKey,enabled=!busy) {selectedKey=it}
            error?.let {Text(it,color=colors.error,style=SettingsType.detail)}
            if(server!=null && ((enabled && onDisconnect!=null) || onRemove!=null)) {
                HorizontalDivider(color=colors.outlineVariant.copy(alpha=.55f))
                Column {
                    if(enabled && onDisconnect!=null) TextButton(onClick={confirmation=ServerConfirmation.DISCONNECT},enabled=!busy) {
                        ChromeSymbol(ChromeIcon.UNPLUG,Modifier.size(18.dp),LocalContentColor.current)
                        Spacer(Modifier.width(8.dp))
                        Text("Disconnect server",style=SettingsType.row)
                    }
                    if(onRemove!=null) TextButton(onClick={confirmation=ServerConfirmation.REMOVE},enabled=!busy,
                        colors=ButtonDefaults.textButtonColors(contentColor=colors.error)) {
                        ChromeSymbol(ChromeIcon.DELETE,Modifier.size(18.dp),LocalContentColor.current)
                        Spacer(Modifier.width(8.dp))
                        Text("Remove server",style=SettingsType.row)
                    }
                }
            }
        }
    }
    val action=confirmation
    if(action!=null && server!=null) {
        ServerConfirmationDialog(server,action,onCancel={confirmation=null},onConfirm={
            confirmation=null
            when(action) {
                ServerConfirmation.DISCONNECT -> onDisconnect?.invoke()
                ServerConfirmation.REMOVE -> onRemove?.let {it();onClose()}
            }
        })
    }
    pendingUrlChange?.let {profile->
        AlertDialog(onDismissRequest={pendingUrlChange=null},title={Text("Change server URL?",style=SettingsType.title)},
            text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(profile.endpoint,style=SettingsType.detail.copy(fontFamily=MonoUi))
                changeImpact?.let {Text(it.description,style=SettingsType.body)}
            }},
            confirmButton={TextButton(onClick={pendingUrlChange=null;save(profile)}) {Text("Change URL")}},
            dismissButton={TextButton(onClick={pendingUrlChange=null}) {Text("Cancel")}})
    }
}

@Composable internal fun ServerEnabledRow(saved: Boolean, checked: Boolean, busy: Boolean, onChange: (Boolean) -> Unit) {
    val detail = when {
        saved && !checked -> "Saving stops connections, transfers and port forwards."
        !saved && checked -> "Save to allow connections again."
        !checked -> "Visible in Workspace. Connections are off."
        else -> ""
    }
    Box(Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(10.dp))) {
        SettingsToggleRow("Server enabled", detail, checked, enabled = !busy, onChange = onChange)
    }
}

@Composable internal fun ServerDetails(
    info: RexServerInfo,
    identity: String,
    modifier: Modifier = Modifier,
    showVersion: Boolean = false,
) {
    val rows = remember(info, identity, showVersion) {
        listOf(
            "Rex version" to info.version.takeIf { showVersion }.orEmpty(),
            "Platform" to info.platformLabel,
            "API revision" to info.apiRevision?.toString().orEmpty(),
            "Build" to info.buildLabel,
            "Connected as" to identity,
        ).filter { (_, value) -> value.isNotBlank() }
    }
    if (rows.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Column(
        modifier,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        rows.forEach { (label, value) ->
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, Modifier.padding(end = 12.dp), style = SettingsType.row, color = colors.onSurfaceVariant)
                Text(value, style = SettingsType.row)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun WindowsShellField(shell: WindowsShell, enabled: Boolean, onSelect: (WindowsShell)->Unit) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    ExposedDropdownMenuBox(open, { if (enabled) open = it }) {
        OutlinedTextField(
            shell.label, {}, Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable, enabled = enabled),
            readOnly = true, enabled = enabled, singleLine = true, shape = RoundedCornerShape(10.dp),
            textStyle = SettingsType.body, label = { Text("Default shell") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            supportingText = {
                Text(
                    when (shell) {
                        WindowsShell.POWERSHELL_7 -> "Requires PowerShell 7 on the server."
                        WindowsShell.WSL_ADMIN, WindowsShell.POWERSHELL_ADMIN ->
                            "Requires Windows Sudo in Inline mode. Approve the prompt on the server."
                        else -> "Used for new terminals."
                    },
                    style = SettingsType.detail,
                )
            },
        )
        ExposedDropdownMenu(open, { open = false }, shape = RaisedMenuShape,
            containerColor = colors.surfaceContainerHigh, border = colors.raisedMenuBorder()) {
            WindowsShellItems(shell) { open = false; onSelect(it) }
        }
    }
}

@Composable private fun ServerUrlStatus(status: ServerUrlCheck) {
    val colors=MaterialTheme.colorScheme
    val success=colors.primary
    when(status) {
        ServerUrlCheck.Editing -> Text("HTTPS address or ssh://user@host",style=SettingsType.detail)
        else -> Row(Modifier.padding(top=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            when(status) {
                ServerUrlCheck.Checking -> {
                    OperationSpinner(size = 14.dp, color = colors.onSurfaceVariant, indeterminateSemantics = true)
                    Text("Checking…",style=SettingsType.detail,color=colors.onSurfaceVariant)
                }
                is ServerUrlCheck.Reachable -> {
                    ChromeSymbol(ChromeIcon.CHECK,Modifier.size(14.dp),success)
                    Text(buildAnnotatedString {
                        withStyle(SpanStyle(color=success)) {append("Reachable")}
                        if(status.info.version.isNotBlank()) withStyle(SpanStyle(color=colors.onSurfaceVariant)) {
                            append(" · Rex ${status.info.version}")
                        }
                    },style=SettingsType.detail)
                }
                is ServerUrlCheck.Error -> {
                    ChromeSymbol(ChromeIcon.CLOSE,Modifier.size(14.dp),colors.error)
                    Text("Can't reach server · ${status.reason}",style=SettingsType.detail,color=colors.error)
                }
                ServerUrlCheck.Editing -> Unit
            }
        }
    }
}

private enum class ServerConfirmation(val label: String) { DISCONNECT("Disconnect"), REMOVE("Remove") }

@Composable private fun ServerConfirmationDialog(
    server: ServerProfile,action: ServerConfirmation,onCancel: ()->Unit,onConfirm: ()->Unit,
) {
    AlertDialog(onDismissRequest=onCancel,title={Text("${action.label} server?")},
        text={Text(when(action) {
            ServerConfirmation.DISCONNECT -> "Disconnect from \"${server.label}\" on this phone?"
            ServerConfirmation.REMOVE -> if(server.endpoint.startsWith("ssh://"))
                "Remove \"${server.label}\" from this phone? Its saved SSH key stays in SSH keys, where you can delete it."
                else "Remove \"${server.label}\" from this phone?"
        })},
        confirmButton={TextButton(onClick=onConfirm) {
            Text(action.label,color=if(action==ServerConfirmation.REMOVE) MaterialTheme.colorScheme.error else LocalContentColor.current)
        }},
        dismissButton={TextButton(onClick=onCancel) {Text("Cancel")}})
}

@Composable internal fun WindowsShellItems(shell: WindowsShell, onSelect: (WindowsShell) -> Unit) {
    val colors = MaterialTheme.colorScheme
    WindowsShell.entries.forEach { choice ->
        DropdownMenuItem(
            text = { Text(choice.label, style = SettingsType.row) },
            modifier = Modifier.semantics { selected = shell == choice },
            trailingIcon = { if (shell == choice) ChromeSymbol(ChromeIcon.CHECK, Modifier.size(16.dp), colors.primary) },
            onClick = { onSelect(choice) },
        )
    }
}

@Composable internal fun NewTabMenu(
    defaultShell: WindowsShell?,
    onNewTab: (WindowsShell?) -> Unit,
    button: @Composable (onClick: () -> Unit, onLongClick: (() -> Unit)?) -> Unit,
) {
    var open by remember(defaultShell) { mutableStateOf(false) }
    Box {
        button({ onNewTab(null) }, if (defaultShell != null) ({ open = true }) else null)
        if (defaultShell != null) {
            RaisedDropdownMenu(open, { open = false }) {
                WindowsShellItems(defaultShell) { open = false; onNewTab(it) }
            }
        }
    }
}
