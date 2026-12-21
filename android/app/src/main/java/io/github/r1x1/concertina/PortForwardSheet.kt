package io.github.r1x1.concertina

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun PortForwardSheet(servers: List<ForwardServer>,selectedServer: String,onClose: ()->Unit,onStart: ((String)->Unit)?=null,
    discovery: PortDiscovery? = null, onRefresh: () -> Unit = {},
    onAdd: (ForwardServer,String,Int,Int)->Unit) {
    val context=LocalContext.current
    var editor by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    var expanded by rememberSaveable(selectedServer) { mutableStateOf(false) }
    val source = servers.firstOrNull { it.profile.id == selectedServer && it.connected && it.session.isNotBlank() }
    val listState=rememberLazyListState()
    val temporary=PortForwards.all.filter {it.temporary}
    val canAdd=servers.any {it.connected && it.session.isNotBlank()} && PortForwards.items.size<64
    if(editor == null) SettingsDrawer("Port forwarding","Close port forwarding",onClose,
        subtitle="${PortForwards.items.size} saved · ${PortForwards.all.count {it.running}} running",
        surfaceColor=MaterialTheme.colorScheme.surface,headerActions={
            ChromeButton(ChromeIcon.ADD,"Add port forward",enabled=canAdd) {editor="127.0.0.1" to ""}
        }) {
            if(PortForwards.all.isEmpty() && (discovery == null || source == null)) {
                Column(Modifier.fillMaxWidth().padding(horizontal=24.dp,vertical=28.dp),
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text("No forwarded ports",style=SettingsType.row)
                    Text(if(canAdd) "Open a localhost link in a terminal, or add a forward."
                        else "Connect to a server with a session to add a forward.",style=SettingsType.detail,
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f),state=listState,
                contentPadding=PaddingValues(bottom=20.dp)) {
                items(temporary,key={it.id}) { item ->
                    TemporaryForwardRow(item) {PortForwards.stop(context,item.id)}
                }
                if (discovery != null && source != null) {
                    detectedPorts(discovery, source.profile, PortForwards.items, expanded,
                        onExpand = { expanded = !expanded }, onRefresh = onRefresh, route = source.route,
                        onSelect = { editor = it.host to it.port.toString() })
                }
                PortForwards.items.groupBy {it.serverId.ifBlank {it.endpoint}}.forEach {(serverId,entries)->
                    val profile=servers.firstOrNull {it.profile.id==serverId}?.profile
                    item(key="server:$serverId") {
                        Row(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,top=14.dp,bottom=6.dp),
                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            ServerGlyph(profile?.icon ?: ServerIcon.GLOBE,Modifier.size(16.dp))
                            Text(profile?.label ?: entries.first().server,style=SettingsType.section,color=MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    items(entries,key={it.id}) {item->
                        val connection=connectedForwardServer(servers,item.serverId,item.endpoint)
                        val hostMissing = connection != null && connection.resolve(item.route.id) == null
                        val canStart=item.running || connection!=null && !hostMissing
                        Column(Modifier.fillMaxWidth()) {
                            Row(Modifier.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                                val stateColor=when(item.phase) {
                                    "active"->MaterialTheme.colorScheme.primary
                                    "connecting","reconnecting"->MaterialTheme.colorScheme.tertiary
                                    "failed"->MaterialTheme.colorScheme.error
                                    else->MaterialTheme.colorScheme.outline
                                }
                                // Match the host and URL inset even at fractional display densities.
                                Row(Modifier.width(68.dp), verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(enabled=canStart,onClick={
                                        if(item.running) PortForwards.stop(context,item.id) else (onStart ?: {id: String->PortForwards.requestStart(id)})(item.id)
                                    },modifier=Modifier.size(48.dp).semantics {contentDescription=if(item.running) "Stop" else "Start"}) {
                                        ChromeSymbol(if(item.running) ChromeIcon.STOP else ChromeIcon.PLAY,Modifier.size(19.dp),color=LocalContentColor.current)
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Box(Modifier.size(6.dp).background(stateColor,CircleShape).semantics {contentDescription="Forward ${item.phase}"})
                                }
                                Text("${item.boundPort.takeIf {it>0} ?: "auto"}",style=SettingsType.row.copy(fontFamily=MonoUi),color=MaterialTheme.colorScheme.onSurface)
                                ChromeSymbol(ChromeIcon.RIGHT,Modifier.padding(horizontal=4.dp).size(16.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(item.target,Modifier.weight(1f),style=SettingsType.row.copy(fontFamily=MonoUi),color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                                Spacer(Modifier.width(8.dp))
                                IconButton(onClick={PortForwards.remove(context,item.id)},modifier=Modifier.size(48.dp).semantics {contentDescription="Remove forward to ${item.target}"}) {
                                    ChromeSymbol(ChromeIcon.CLOSE,Modifier.size(18.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            if (item.route.id.isNotEmpty()) Text(
                                if (hostMissing) "${item.route.label} is unavailable" else item.route.label,
                                Modifier.padding(start=68.dp,end=16.dp,bottom=6.dp), style=SettingsType.detail,
                                color=if (hostMissing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                            if(item.error.isNotBlank()) Text(item.error,Modifier.padding(start=68.dp,bottom=4.dp),style=SettingsType.detail,color=MaterialTheme.colorScheme.error)
                            else if(!item.running && connection == null) Text(
                                if (profile?.enabled == false) "${profile.label} is disabled." else "Connect ${item.server} to start this forward.",
                                Modifier.padding(start=68.dp,end=16.dp,bottom=6.dp),style=SettingsType.detail,
                                color=MaterialTheme.colorScheme.onSurfaceVariant)
                            if(item.address.isNotBlank() && item.phase=="active") Row(Modifier.padding(start=68.dp).heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                                Text(item.url,Modifier.weight(1f),style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
                                TextButton(onClick={PortForwards.openBrowser(context,item.url)},contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)) {Text("Open",style=SettingsType.detail)}
                                IconButton(onClick={
                                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Forwarded URL",item.url))
                                },modifier=Modifier.size(48.dp).semantics {contentDescription="Copy forwarded URL"}) {
                                    ChromeSymbol(ChromeIcon.COPY,Modifier.size(19.dp),color=MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            HorizontalDivider(Modifier.padding(start=68.dp),color=MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
    }
    editor?.let { (host, port) ->
        ForwardEditor(servers, selectedServer, host, port, onClose = { editor = null }) { target, remoteHost, remotePort, local ->
            editor = null
            onAdd(target, remoteHost, remotePort, local)
        }
    }
}

private enum class ForwardError(val message: String) {
    REMOTE_PORT("Enter a remote port from 1 to 65535."),
    REMOTE_HOST("Enter a hostname or IP address."),
    PHONE_PORT("Enter a phone port from 0 to 65535."),
    SERVER_UNAVAILABLE("Connect a server first."),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ForwardEditor(
    servers: List<ForwardServer>,selectedServer: String,initialHost: String,initialPort: String,onClose: ()->Unit,onSave: (ForwardServer,String,Int,Int)->Unit,
) {
    var serverId by rememberSaveable {
        val available=servers.filter {it.connected && it.session.isNotBlank()}
        // Never silently redirect a detected service to another connected server.
        mutableStateOf(if (initialPort.isNotBlank() || available.any { it.profile.id == selectedServer })
            selectedServer else available.firstOrNull()?.profile?.id)
    }
    var serverMenu by remember {mutableStateOf(false)}
    val server=servers.firstOrNull {it.profile.id==serverId}
    var routeId by rememberSaveable(serverId) { mutableStateOf(server?.route?.id.orEmpty()) }
    val route = server?.resolve(routeId)
    var host by rememberSaveable {mutableStateOf(initialHost)}
    var port by rememberSaveable {mutableStateOf(initialPort)}
    var local by rememberSaveable {mutableStateOf("")}
    var validationError by rememberSaveable {mutableStateOf<ForwardError?>(null)}
    var submissionAttempt by remember {mutableIntStateOf(0)}
    var advanced by rememberSaveable {mutableStateOf(initialHost != "127.0.0.1")}
    val serverAvailable=server?.connected==true && server.session.isNotBlank()
    val visibleError=validationError.takeUnless {it==ForwardError.SERVER_UNAVAILABLE && serverAvailable}
    val errorLocations=remember {ForwardError.entries.associateWith {BringIntoViewRequester()}}
    val colors=MaterialTheme.colorScheme
    val shape=RoundedCornerShape(10.dp)

    fun forward() {
        val remote=port.toIntOrNull()
        val localPort=if(local.isBlank()) remote else local.toIntOrNull()
        val name=host.trim().removeSurrounding("[","]")
        val error=when {
            remote==null || remote !in 1..65535 -> ForwardError.REMOTE_PORT
            name.isBlank() || name.length>253 || name.any {it.isWhitespace() || it=='/' || it.isISOControl()} -> ForwardError.REMOTE_HOST
            localPort==null || localPort !in 0..65535 -> ForwardError.PHONE_PORT
            server==null || !serverAvailable || route==null -> ForwardError.SERVER_UNAVAILABLE
            else -> {onSave(server.copy(route=route),name,remote,localPort);return}
        }
        if(error==ForwardError.PHONE_PORT || error==ForwardError.REMOTE_HOST) advanced=true
        validationError=error
        submissionAttempt++
    }

    fun clearError(field: ForwardError) {
        if(validationError==field) validationError=null
    }

    LaunchedEffect(visibleError,submissionAttempt) {
        if(visibleError!=null && submissionAttempt>0) {
            withFrameNanos { }
            errorLocations.getValue(visibleError).bringIntoView()
        }
    }

    SettingsDrawer("Add port forward","Close port forward editor",onClose,
        backDescription="Back to port forwarding",surfaceColor=colors.surface,depth=1,
        headerActions={
            TextButton(::forward,modifier=Modifier.padding(end=4.dp),
                contentPadding=PaddingValues(horizontal=12.dp,vertical=6.dp)) {
                Text("Forward",style=SettingsType.row)
            }
        }) {
        Column(Modifier.fillMaxWidth().weight(1f)
            .verticalScroll(rememberScrollState()).padding(horizontal=16.dp).padding(top=12.dp,bottom=28.dp),
            verticalArrangement=Arrangement.spacedBy(10.dp)) {
            ExposedDropdownMenuBox(serverMenu,{serverMenu=it}) {
                OutlinedTextField(server?.profile?.label.orEmpty(),{},Modifier.fillMaxWidth()
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable),
                    readOnly=true,singleLine=true,label={Text("Server")},shape=shape,textStyle=SettingsType.body,
                    placeholder={Text("Choose server",style=SettingsType.detail)},
                    leadingIcon={server?.let {ServerGlyph(it.profile.icon,Modifier.size(20.dp))}},
                    trailingIcon={ExposedDropdownMenuDefaults.TrailingIcon(serverMenu)})
                ExposedDropdownMenu(serverMenu, { serverMenu = false }, shape = RaisedMenuShape,
                    containerColor = colors.surfaceContainerHigh, border = colors.raisedMenuBorder()) {
                    servers.forEach {target->
                        val available=target.connected && target.session.isNotBlank()
                        val label = when {
                            !target.profile.enabled -> "${target.profile.label} · disabled"
                            !available -> "${target.profile.label} · connect first"
                            else -> target.profile.label
                        }
                        DropdownMenuItem(text={Text(label,style=SettingsType.row)},
                            leadingIcon={ServerGlyph(target.profile.icon,Modifier.size(19.dp))},enabled=available,
                            onClick={serverId=target.profile.id;serverMenu=false;clearError(ForwardError.SERVER_UNAVAILABLE)})
                    }
                }
            }
            if (server != null && (server.hosts.isNotEmpty() || routeId.isNotEmpty())) {
                LaunchSelector("Run forward on", routeId, listOf("" to server.profile.label) +
                    server.hosts.map { it.id to it.label }) {
                    routeId = it
                    clearError(ForwardError.SERVER_UNAVAILABLE)
                }
                if (route == null) Text("This Rex host is unavailable. Choose another host.",
                    style=SettingsType.detail,color=colors.error)
            }
            if(visibleError==ForwardError.SERVER_UNAVAILABLE) {
                Text(visibleError.message,Modifier.bringIntoViewRequester(errorLocations.getValue(visibleError)),
                    style=SettingsType.detail,color=colors.error)
            }
            val remotePortError=visibleError==ForwardError.REMOTE_PORT
            OutlinedTextField(port,{port=it;clearError(ForwardError.REMOTE_PORT)},Modifier.fillMaxWidth()
                .bringIntoViewRequester(errorLocations.getValue(ForwardError.REMOTE_PORT)),
                label={Text("Remote port")},singleLine=true,isError=remotePortError,
                supportingText=if(remotePortError) ({Text(ForwardError.REMOTE_PORT.message,style=SettingsType.detail)}) else null,
                shape=shape,textStyle=SettingsType.body.copy(fontFamily=MonoUi),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
            TextButton(onClick={advanced=!advanced},contentPadding=PaddingValues(horizontal=12.dp)) {
                Text(if(advanced) "Hide advanced" else "Advanced",style=SettingsType.row)
            }
            if(advanced) {
                val hostError=visibleError==ForwardError.REMOTE_HOST
                OutlinedTextField(host,{host=it;clearError(ForwardError.REMOTE_HOST)},Modifier.fillMaxWidth()
                    .bringIntoViewRequester(errorLocations.getValue(ForwardError.REMOTE_HOST)),
                    label={Text("Remote host")},singleLine=true,isError=hostError,
                    supportingText=if(hostError) ({Text(ForwardError.REMOTE_HOST.message,style=SettingsType.detail)}) else null,
                    shape=shape,textStyle=SettingsType.body.copy(fontFamily=MonoUi))
                val phonePortError=visibleError==ForwardError.PHONE_PORT
                OutlinedTextField(local,{local=it;clearError(ForwardError.PHONE_PORT)},Modifier.fillMaxWidth()
                    .bringIntoViewRequester(errorLocations.getValue(ForwardError.PHONE_PORT)),
                    label={Text("Phone port")},isError=phonePortError,
                    placeholder={Text("Same as remote port",style=SettingsType.detail)},
                    supportingText={Text(if(phonePortError) ForwardError.PHONE_PORT.message else "Use 0 to choose an available port.",
                        style=SettingsType.detail)},singleLine=true,
                    shape=shape,textStyle=SettingsType.body.copy(fontFamily=MonoUi),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
            }
        }
    }
}

internal fun LazyListScope.detectedPorts(
    discovery: PortDiscovery,
    server: ServerProfile,
    saved: List<PortForward>,
    expanded: Boolean,
    onExpand: () -> Unit,
    onRefresh: () -> Unit,
    onSelect: (DetectedPort) -> Unit,
    route: RexHost = RexHost.Local,
) {
    val ports = discovery.items
    val message = when (discovery.state) {
        "loading" -> "Looking for listening ports…"
        "unsupported" -> "Rex can’t list ports for this terminal. Use + to add one manually."
        "partial" -> "Some ports may be missing. Use + to add one manually."
        "ok" -> if (ports.isEmpty()) "No listening ports found. Use + to add a forward." else null
        else -> "Couldn’t load ports. Try refreshing or use + to add one manually."
    }
    item(key = "discovery") {
        val colors = MaterialTheme.colorScheme
        Column(Modifier.padding(start = 16.dp, end = 8.dp, bottom = 4.dp)) {
            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Detected in this terminal · ${route.location(server.label)}", Modifier.weight(1f),
                    style = SettingsType.section, color = colors.onSurfaceVariant)
                if (discovery.state != "unsupported") {
                    ChromeButton(ChromeIcon.REFRESH, "Refresh detected ports",
                        enabled = discovery.state != "loading", onClick = onRefresh)
                }
            }
            if (message != null) Text(message, Modifier.padding(end = 8.dp, bottom = 8.dp),
                style = SettingsType.detail, color = colors.onSurfaceVariant)
            if (saved.size >= 64) Text("Remove a saved forward before adding another.",
                style = SettingsType.detail, color = colors.onSurfaceVariant)
        }
    }
    val limit = 4
    items(if (expanded) ports else ports.take(limit), key = { "detected:${it.target}" }) { port ->
        val existing = saved.firstOrNull { it.matches(server, route, port.host, port.port) }
        val enabled = existing == null && saved.size < 64
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(enabled = enabled, onClickLabel = "Add port forward") { onSelect(port) }
            .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                if (port.process.isNotBlank()) Text(port.process, style = SettingsType.row,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(port.target, style = SettingsType.detail.copy(fontFamily = MonoUi),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (existing != null) Text(if (existing.running) "Running" else "Saved",
                style = SettingsType.detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else if (enabled) ChromeSymbol(ChromeIcon.RIGHT, Modifier.size(20.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (ports.size > limit) item(key = "expandPorts") {
        TextButton(onClick = onExpand, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(if (expanded) "Show fewer" else "Show all ${ports.size} ports", style = SettingsType.detail)
        }
    }
    if (saved.isNotEmpty()) item(key = "savedForwards") { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant) }
}

@Composable internal fun TemporaryForwardRow(item: PortForward,stop: () -> Unit) {
    val colors=MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(start=16.dp,end=8.dp,top=10.dp,bottom=10.dp),
        horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
            Text(item.lifetime.label,style=SettingsType.row,color=colors.primary)
            Text(item.location,style=SettingsType.detail)
            Text("Phone ${item.boundPort.takeIf { it>0 } ?: "…"} → ${item.target}",
                style=SettingsType.detail.copy(fontFamily=MonoUi),color=colors.onSurfaceVariant)
            Text(item.lifetime.limit,style=SettingsType.detail,color=colors.onSurfaceVariant)
        }
        TextButton(stop) { Text("Stop") }
    }
    HorizontalDivider(color=colors.outlineVariant)
}
