package io.github.r1x1.concertina

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun NetworkSheet(server: ServerProfile?=null,serverConnected: Boolean=false,depth: Int=0,onClose: ()->Unit) {
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    val status by NetworkSettings.status.collectAsStateWithLifecycle()
    var control by rememberSaveable {mutableStateOf(NetworkSettings.controlUrl)}
    var deviceName by rememberSaveable {mutableStateOf(NetworkSettings.hostname)}
    var error by remember {mutableStateOf<String?>(null)}
    var operation by remember {mutableStateOf<NetworkAction?>(null)}
    val busy=operation!=null
    val tailscale=status.optJSONObject("tailscale")
    val enabled=NetworkSettings.tailscaleEnabled
    val tailscaleState=if(!enabled) "Off" else tailscale?.optString("BackendState").orEmpty()
    val auth=tailscale?.optString("AuthURL").orEmpty()
    fun openLogin(url: String) {
        val uri=Uri.parse(url)
        require(uri.scheme=="https" && uri.userInfo==null && !uri.host.isNullOrEmpty()) {"Tailscale returned an invalid sign-in address"}
        context.startActivity(Intent(Intent.ACTION_VIEW,uri))
    }
    fun runAction(action: NetworkAction, work: suspend ()->String?) {
        if(operation!=null) return
        operation=action
        error=null
        scope.launch {
            try {error=work()}
            catch(cancelled: kotlinx.coroutines.CancellationException) {throw cancelled}
            catch(failure: Exception) {error=failure.message ?: "Could not update Tailscale"}
            finally {operation=null}
        }
    }
    fun signIn()=runAction(NetworkAction.SIGN_IN) {
        NetworkSettings.prepareBuiltIn(control,deviceName)?.let {return@runAction it}
        NetworkSettings.login()?.let {return@runAction it}
        val url=withTimeoutOrNull(20_000) {
            awaitTailscaleAuth {
                NetworkSettings.refreshStatus()
                NetworkSettings.status.value
            }
        }
        if(url==null) "Sign-in did not return a browser link. Check your connection and try again."
        else {if(url.isNotEmpty()) openLogin(url);null}
    }
    SettingsDrawer("Network","Close network settings",onClose,
        surfaceColor=MaterialTheme.colorScheme.surface,depth=depth) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom=20.dp),
            verticalArrangement=Arrangement.spacedBy(0.dp)) {
            if(server!=null && server.endpoint.isNotBlank()) {
                ServerNetworkStatusCard(server.label,NetworkSettings.route(server.endpoint),serverConnected)
                var allowed by remember(server.endpoint) { mutableStateOf(NetworkSettings.remoteClipboardAllowed(server.endpoint)) }
                SettingsToggleRow("Remote clipboard","Allow ${server.label} to replace the phone clipboard.",allowed) {
                    allowed=it
                    NetworkSettings.allowRemoteClipboard(server.endpoint,it)
                }
                HorizontalDivider(Modifier.padding(start=16.dp),color=MaterialTheme.colorScheme.outlineVariant)
            }
            val pending=enabled && auth.isNotBlank() && tailscaleState!="Running"
            TailscaleStatusCard(tailscaleState,busy,peers=remember(tailscale) {tailscalePeers(tailscale)},
                networkError=if(enabled) status.optString("error") else "",pending=pending,onSignIn={
                    if(tailscaleState=="NeedsMachineAuth") {
                        runAction(NetworkAction.REFRESH) {NetworkSettings.refreshStatus();null}
                    } else signIn()
                })
            if(pending) PendingTailscaleSignIn(busy,
                onContinue={runCatching {openLogin(auth)}.onFailure {error=it.message}},
                onCancel={runAction(NetworkAction.CANCEL) {NetworkSettings.cancelLogin()}})
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
            Text("Tailnet identity",Modifier.padding(start=16.dp,end=16.dp,top=18.dp,bottom=10.dp),
                style=SettingsType.section,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(control,{control=it;error=null},Modifier.fillMaxWidth(),enabled=!busy,label={Text("Control server (optional)")},
                    placeholder={Text("https://headscale.example.com")},singleLine=true,
                    supportingText={Text("Leave blank to use Tailscale.",style=SettingsType.detail)})
                OutlinedTextField(deviceName,{deviceName=it;error=null},Modifier.fillMaxWidth(),enabled=!busy,label={Text("Device name")},
                    placeholder={Text(TailscaleHostname.DEFAULT)},singleLine=true,
                    supportingText={Text("The name shown to other devices in the tailnet.",style=SettingsType.detail)})
                Button(enabled=!busy,onClick={runAction(NetworkAction.APPLY) {NetworkSettings.prepareBuiltIn(control,deviceName)}}) {
                    Text(if(operation==NetworkAction.APPLY) "Applying…" else "Apply")
                }
                error?.let {Text(it,color=MaterialTheme.colorScheme.error,style=SettingsType.detail)}
            }
            LocalNetworkPermissionAction(Modifier.padding(horizontal=16.dp))
        }
    }
}

private enum class NetworkAction { APPLY,SIGN_IN,REFRESH,CANCEL }

@Composable internal fun PendingTailscaleSignIn(busy: Boolean,onContinue: ()->Unit,onCancel: ()->Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal=8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        TextButton(enabled=!busy,onClick=onContinue) {Text("Continue in browser",style=SettingsType.detail)}
        TextButton(enabled=!busy,onClick=onCancel) {Text("Cancel sign-in",style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    }
}

internal suspend fun awaitTailscaleAuth(readStatus: suspend ()->org.json.JSONObject): String {
    while(true) {
        val latest=readStatus()
        latest.optString("error").takeIf {it.isNotBlank()}?.let {throw IllegalStateException(it)}
        val state=latest.optJSONObject("tailscale")
        if(state?.optString("BackendState")=="Running") return ""
        state?.optString("AuthURL")?.takeIf {it.isNotBlank()}?.let {return it}
        delay(300)
    }
}

internal fun tailscaleStatusLabel(state: String)=when(state) {
    "Running"->"Connected";"NeedsLogin"->"Sign-in required";"NeedsMachineAuth"->"Device approval required"
    "Off"->"Not set up";"Stopped"->"Stopped";"Starting"->"Connecting…";else->"Not connected"
}

@Composable internal fun ServerNetworkStatusCard(name: String,route: ServerNetworkRoute,connected: Boolean) {
    Column {
        Text("Current server",Modifier.padding(start=16.dp,end=16.dp,top=18.dp,bottom=8.dp),
            style=SettingsType.section,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),
            verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                Text(name,style=SettingsType.row,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(route.label,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(if(connected) "Connected" else "Disconnected",style=SettingsType.detail,
                color=if(connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

internal data class TailscalePeerStatus(val name: String,val route: String)
internal fun tailscalePeers(status: org.json.JSONObject?): List<TailscalePeerStatus> {
    val peers=status?.optJSONObject("Peer") ?: return emptyList()
    return peers.keys().asSequence().mapNotNull {id->
        val peer=peers.optJSONObject(id)?.takeIf {it.optBoolean("Active")} ?: return@mapNotNull null
        val name=peer.optString("HostName").ifBlank {peer.optString("DNSName").trimEnd('.')}.ifBlank {"Device"}
        val route=if(peer.optString("CurAddr").isNotBlank()) "Direct" else if(peer.optString("PeerRelay").isNotBlank()) "Peer relay" else "Tailscale relay"
        TailscalePeerStatus(name,route)
    }.sortedBy {it.name.lowercase()}.toList()
}

@Composable internal fun TailscaleStatusCard(state: String,busy: Boolean,peers: List<TailscalePeerStatus> = emptyList(),networkError: String="",pending: Boolean=false,onSignIn: ()->Unit) {
    Column {
        Text("Built-in Tailscale",Modifier.padding(start=16.dp,end=16.dp,top=18.dp,bottom=8.dp),
            style=SettingsType.section,color=MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(tailscaleStatusLabel(state),style=SettingsType.row)
                Text(if(state=="Running") "This phone can use tailnet addresses." else if(state=="NeedsMachineAuth") "Approve this device in the Tailscale admin console." else if(state=="Off") "Set up only if a server uses the built-in tailnet." else "Sign in using your browser.",style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if(state=="Running") ChromeSymbol(ChromeIcon.CHECK,Modifier.size(22.dp).testTag("Tailscale connected icon"),color=MaterialTheme.colorScheme.primary)
            else if(busy) OperationSpinner(size = 20.dp, indeterminateSemantics = true)
            else if(!pending || state=="NeedsMachineAuth") TextButton(onClick=onSignIn) {Text(when(state) {
                "Off"->"Set up";"NeedsMachineAuth"->"Refresh";else->"Sign in"
            },style=SettingsType.detail)}
        }
        if(state=="Running" && peers.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(start=16.dp),color=MaterialTheme.colorScheme.outlineVariant)
            Text("Active peers",Modifier.padding(start=16.dp,top=12.dp,bottom=4.dp),style=SettingsType.section,color=MaterialTheme.colorScheme.onSurfaceVariant)
            peers.forEach {peer->
                Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                    ServerGlyph(ServerIcon.SERVER,Modifier.size(18.dp))
                    Text(peer.name,Modifier.weight(1f),style=SettingsType.row,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(peer.route,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        if(networkError.isNotBlank()) Text(networkError,Modifier.padding(start=16.dp,end=16.dp,bottom=16.dp),style=SettingsType.detail,color=MaterialTheme.colorScheme.error)
    }
}

internal data class SshPrompts(val host: String?,val banners: Map<String,String>)

internal fun sshPrompts(status: org.json.JSONObject): SshPrompts {
    val hosts=status.optJSONArray("hosts")
    // Native enumerates a map each time it publishes status. Keep the oldest review on screen.
    val host=hosts?.let { (0 until it.length()).mapNotNull(it::optJSONObject).minByOrNull {prompt->prompt.optLong("id")} }
    val banners=status.optJSONObject("banners")
    val messages=banners?.keys()?.asSequence()?.sorted()?.associateWith {banners.optString(it)}.orEmpty()
    return SshPrompts(host?.toString(),messages)
}

@Composable internal fun NetworkPrompts() {
    val prompts by remember {NetworkSettings.status.map {sshPrompts(it)}}
        .collectAsStateWithLifecycle(SshPrompts(null,emptyMap()))
    val scope=rememberCoroutineScope();val context=LocalContext.current
    val signature=prompts.host
    val host=remember(signature) {signature?.let {org.json.JSONObject(it)}}
    var hostHidden by remember(signature) {mutableStateOf(false)}
    var dismissed by remember {mutableStateOf(emptySet<Pair<String,String>>())}
    LaunchedEffect(prompts.banners) {dismissed=dismissed.filterTo(mutableSetOf()) {(endpoint,message)->prompts.banners[endpoint]==message}}
    var trusting by remember(signature) {mutableStateOf(false)}
    var trustError by remember(signature) {mutableStateOf<String?>(null)}
    fun dismissHostPrompt() {
        if(host==null || trusting) return
        trusting=true;trustError=null
        scope.launch {
            trustError=runCatching {NetworkSettings.dismissHost(host.getString("host"),host.getString("fingerprint"),host.getLong("id"))}
                .getOrElse {it.message ?: "Could not dismiss the SSH host prompt"}
            if(trustError==null) hostHidden=true
            trusting=false
        }
    }
    if(host!=null) {
        if(!hostHidden) AlertDialog(onDismissRequest=::dismissHostPrompt,
            title={Text(if(host.optString("previous").isEmpty()) "Trust SSH host?" else "SSH host key changed")},text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(host.optString("host"),style=SettingsType.row)
                Text("Reported by this host during the current SSH connection. Verify it through a separate trusted channel.",
                    style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Text("${host.optString("type")} fingerprint",style=SettingsType.section,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer {Text(host.optString("fingerprint"),style=SettingsType.detail.copy(fontFamily=MonoUi))}
                if(host.optString("previous").isNotEmpty()) {
                    Text("Previously trusted fingerprint",style=SettingsType.section,
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                    SelectionContainer {Text(host.optString("previous"),style=SettingsType.detail.copy(fontFamily=MonoUi))}
                }
                trustError?.let {Text(it,style=SettingsType.detail,color=MaterialTheme.colorScheme.error)}
            }
        },confirmButton={TextButton(enabled=!trusting,onClick={
            trusting=true;trustError=null;scope.launch {
                trustError=runCatching {
                    NetworkSettings.trust(host.getString("host"),host.getString("fingerprint"))
                }.getOrElse {it.message ?: "Could not save the SSH host fingerprint"}
                if(trustError==null) hostHidden=true
                trusting=false
            }
        }) {Text(if(trusting) "Working…" else "Trust host")}},
            dismissButton={TextButton(enabled=!trusting,onClick=::dismissHostPrompt) {Text("Not now")}})
    } else {
        val banner=prompts.banners.entries.firstOrNull {it.value.isNotBlank() && it.toPair() !in dismissed} ?: return
        val message=banner.value
        var openError by remember(banner) {mutableStateOf(false)}
        fun dismiss() {dismissed=dismissed+banner.toPair()}
        FloatingNotice(banner.toPair(), timeout = 15_000, onDismiss = ::dismiss) {
            Column(Modifier.widthIn(max=360.dp).padding(12.dp), verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text("SSH sign-in", style=SettingsType.row)
                Text(banner.key, style=SettingsType.detail, color=MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.heightIn(max=120.dp).verticalScroll(rememberScrollState())) {
                    Text(message, style=SettingsType.body)
                }
                if(openError) Text("No browser available",color=MaterialTheme.colorScheme.error)
                Row {
                    val link=Regex("https?://[^\\s<>]+").find(message)?.value
                    if(link!=null) TextButton(onClick={
                        runCatching {context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(link)))}.onSuccess {dismiss()}.onFailure {openError=true}
                    }) {Text("Open browser")}
                    TextButton(onClick={
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                            .setPrimaryClip(ClipData.newPlainText("SSH sign-in",message))
                    }) {Text("Copy message")}
                }
            }
        }
    }
}
