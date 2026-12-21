package io.github.r1x1.concertina

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.first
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
    val identityEdited=control.trim().trimEnd('/')!=NetworkSettings.controlUrl ||
        TailscaleHostname.normalize(deviceName)!=NetworkSettings.hostname
    fun openLogin(url: String) {
        val uri=url.toUri()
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
            awaitTailscaleAuth(NetworkSettings.tailState)
        }
        if(url==null) "Sign-in did not return a browser link. Check your connection and try again."
        else {if(url.isNotEmpty()) openLogin(url);null}
    }
    SettingsDrawer("Network","Close network settings",onClose,
        surfaceColor=MaterialTheme.colorScheme.surface,depth=depth) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom=20.dp),
            verticalArrangement=Arrangement.spacedBy(0.dp)) {
            if(server!=null && server.endpoint.isNotBlank()) {
                ServerNetworkStatusCard(server.label,NetworkSettings.route(server.endpoint),serverConnected,server.enabled)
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
            Text("Optional tailnet identity",Modifier.padding(start=16.dp,end=16.dp,top=18.dp,bottom=10.dp),
                style=SettingsType.section,color=MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(control,{control=it;error=null},Modifier.fillMaxWidth(),enabled=!busy,label={Text("Control server (optional)")},
                    placeholder={Text("https://headscale.example.com")},singleLine=true,
                    supportingText={Text("Leave blank to use Tailscale.",style=SettingsType.detail)})
                OutlinedTextField(deviceName,{deviceName=it;error=null},Modifier.fillMaxWidth(),enabled=!busy,label={Text("Device name")},
                    placeholder={Text(TailscaleHostname.DEFAULT)},singleLine=true,
                    supportingText={Text("The name shown to other devices in the tailnet.",style=SettingsType.detail)})
                if(enabled || identityEdited || operation==NetworkAction.SAVE_IDENTITY) {
                    TextButton(enabled=!busy && identityEdited,onClick={
                        runAction(NetworkAction.SAVE_IDENTITY) {NetworkSettings.prepareBuiltIn(control,deviceName)}
                    }) {
                        Text(when {
                            operation==NetworkAction.SAVE_IDENTITY -> "Saving…"
                            enabled -> "Save identity"
                            else -> "Save and enable Tailscale"
                        },style=SettingsType.row)
                    }
                }
                error?.let {Text(it,color=MaterialTheme.colorScheme.error,style=SettingsType.detail)}
            }
            LocalNetworkPermissionAction(Modifier.padding(horizontal=16.dp))
        }
    }
}

private enum class NetworkAction { SAVE_IDENTITY,SIGN_IN,REFRESH,CANCEL }

@Composable internal fun PendingTailscaleSignIn(busy: Boolean,onContinue: ()->Unit,onCancel: ()->Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,bottom=12.dp),
        horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button(enabled=!busy,onClick=onContinue) {Text("Continue in browser",style=SettingsType.row)}
        TextButton(enabled=!busy,onClick=onCancel,
            colors=ButtonDefaults.textButtonColors(contentColor=MaterialTheme.colorScheme.onSurfaceVariant)) {
            Text("Cancel sign-in",style=SettingsType.row)
        }
    }
}

internal suspend fun awaitTailscaleAuth(updates: Flow<org.json.JSONObject>): String = updates.mapNotNull { latest ->
    latest.optString("error").takeIf {it.isNotBlank()}?.let {throw IllegalStateException(it)}
    val state=latest.optJSONObject("tailscale")
    if(state?.optString("BackendState")=="Running") "" else state?.optString("AuthURL")?.takeIf {it.isNotBlank()}
}.first()

internal fun tailscaleStatusLabel(state: String)=when(state) {
    "Running"->"Connected";"NeedsLogin"->"Sign-in required";"NeedsMachineAuth"->"Device approval required"
    "Off"->"Not set up";"Stopped"->"Stopped";"Starting"->"Connecting…";else->"Not connected"
}

@Composable internal fun ServerNetworkStatusCard(name: String,route: ServerNetworkRoute,connected: Boolean,enabled: Boolean = true) {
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
            Text(if(!enabled) "Disabled" else if(connected) "Connected" else "Disconnected",style=SettingsType.detail,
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

internal data class TailscaleDevice(val name: String,val address: String,val online: Boolean)
/** Tailnet devices that could run Rex, with the ones that are online first. */
internal fun tailscaleDevices(status: org.json.JSONObject?): List<TailscaleDevice> {
    val peers=status?.optJSONObject("Peer") ?: return emptyList()
    return peers.keys().asSequence().mapNotNull {id->
        val peer=peers.optJSONObject(id) ?: return@mapNotNull null
        val address=peer.optString("DNSName").trimEnd('.')
        if(address.isBlank() || address.endsWith(".mullvad.ts.net") || peer.optString("OS").lowercase() in listOf("android","ios","tvos")) null
        else TailscaleDevice(address.substringBefore('.'),address,peer.optBoolean("Online"))
    }.sortedWith(compareBy({!it.online},{it.name})).toList()
}

@Composable internal fun TailscaleDevicePicker(devices: List<TailscaleDevice>,loading: Boolean,onPick: (TailscaleDevice)->Unit) {
    val colors=MaterialTheme.colorScheme
    Column {
        Text("Tailscale devices",Modifier.padding(top=6.dp,bottom=4.dp),style=SettingsType.section,color=colors.onSurfaceVariant)
        if(devices.isEmpty()) Text(if(loading) "Looking for devices…" else "No other devices in this tailnet",
            Modifier.padding(vertical=10.dp),style=SettingsType.detail,color=colors.onSurfaceVariant)
        devices.forEach {device->
            Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClickLabel="Use this server") {onPick(device)}
                .heightIn(min=56.dp).padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                ServerGlyph(ServerIcon.SERVER,Modifier.size(20.dp),if(device.online) colors.onSurface else colors.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Text(device.name,style=SettingsType.row,color=if(device.online) colors.onSurface else colors.onSurfaceVariant,
                        maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(device.address,style=SettingsType.detail.copy(fontFamily=MonoUi),color=colors.onSurfaceVariant,
                        maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                if(!device.online) Text("Offline",style=SettingsType.detail,color=colors.onSurfaceVariant)
            }
        }
    }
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
        }
        if(state!="Running" && !busy && (!pending || state=="NeedsMachineAuth")) {
            Box(Modifier.padding(start=16.dp,end=16.dp,bottom=12.dp)) {
                if(state=="NeedsMachineAuth") {
                    TextButton(onClick=onSignIn) {Text("Refresh",style=SettingsType.row)}
                } else {
                    Button(onClick=onSignIn) {Text(if(state=="Off") "Set up" else "Sign in",style=SettingsType.row)}
                }
            }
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

internal data class DeferredHostKey(val fingerprint: String, val previous: String)

internal fun sshPrompts(status: org.json.JSONObject, deferred: Map<String,DeferredHostKey> = emptyMap()): SshPrompts {
    val hosts=status.optJSONArray("hosts")
    // Native enumerates a map each time it publishes status. Keep the oldest review on screen.
    val host=hosts?.let { list ->
        (0 until list.length()).mapNotNull(list::optJSONObject).filterNot { prompt ->
            // Automatic reconnects create fresh IDs. Only defer this exact key and trust history.
            deferred[prompt.optString("host")] == DeferredHostKey(prompt.optString("fingerprint"), prompt.optString("previous"))
        }.minByOrNull { it.optLong("id") }
    }
    val banners=status.optJSONObject("banners")
    val messages=banners?.keys()?.asSequence()?.sorted()?.associateWith {banners.optString(it)}.orEmpty()
    return SshPrompts(host?.toString(),messages)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun NetworkPrompts() {
    val prompts by NetworkSettings.prompts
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
            trustError=runCatching {NetworkSettings.dismissHost(host.getString("host"),host.getString("fingerprint"),host.optString("previous"),host.getLong("id"))}
                .getOrElse {it.message ?: "Could not dismiss the SSH host prompt"}
            if(trustError==null) hostHidden=true
            trusting=false
        }
    }
    if(host!=null) {
        if (!hostHidden) SshHostTrustDialog(host, trusting, trustError, onDismiss = ::dismissHostPrompt) {
            trusting=true;trustError=null;scope.launch {
                trustError=runCatching {
                    NetworkSettings.trust(host.getString("host"),host.getString("fingerprint"))
                }.getOrElse {it.message ?: "Could not save the SSH host fingerprint"}
                if(trustError==null) hostHidden=true
                trusting=false
            }
        }
    } else {
        val banner=prompts.banners.entries.firstOrNull {it.value.isNotBlank() && it.toPair() !in dismissed} ?: return
        val message=banner.value
        var openError by remember(banner) {mutableStateOf(false)}
        fun dismiss() {dismissed=dismissed+banner.toPair()}
        FloatingNotice(banner.toPair(), timeout = null, onDismiss = ::dismiss) {
            val url = remember(message) { Regex("https?://[^\\s<>]+").find(message) }
            val styledMessage = remember(message) { buildAnnotatedString {
                append(message)
                if (url != null) addStyle(SpanStyle(fontFamily = PaneMono), url.range.first, url.range.last + 1)
            } }
            val accent = noticeToneColor(NoticeTone.WARNING)
            NoticeLayout(
                accent = accent,
                icon = { ChromeSymbol(ChromeIcon.KEY, Modifier.size(18.dp), accent) },
                actions = {
                    NoticeAction("Dismiss", onClick = ::dismiss)
                    NoticeAction(if (url != null) "Copy URL" else "Copy message") {
                        val copied = url?.value ?: message
                        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                            .setPrimaryClip(ClipData.newPlainText("SSH sign-in", copied))
                    }
                    if (url != null) NoticeAction("Sign in", primary = true) {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.value.toUri())) }
                            .onSuccess { dismiss() }.onFailure { openError = true }
                    }
                },
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("SSH sign-in required", style = NoticeType.title)
                        Text(banner.key, style = NoticeType.mono,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    ChromeButton(ChromeIcon.CLOSE, "Dismiss SSH sign-in", onClick = ::dismiss)
                }
                Column(Modifier.padding(top = 4.dp).heightIn(max = 120.dp).verticalScroll(rememberScrollState())) {
                    Text(styledMessage, style = NoticeType.detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (openError) Text("No browser available", style = NoticeType.detail, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable internal fun SshHostTrustDialog(
    host: org.json.JSONObject, busy: Boolean, error: String?, onDismiss: () -> Unit, onTrust: () -> Unit,
) {
    val previous = host.optString("previous")
    val changed = previous.isNotEmpty()
    val colors = MaterialTheme.colorScheme
    val action = if (changed) "Replace trusted key" else "Trust host"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (changed) "SSH host key changed" else "Trust SSH host?",
                style = SettingsType.title, color = if (changed) colors.error else colors.onSurface)
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(host.optString("host"), style = SettingsType.row)
                Text(if (changed) "This server presented a different key. Verify the new fingerprint with your administrator before replacing the saved key."
                    else "Verify this fingerprint through a separate trusted channel before connecting.",
                    style = SettingsType.body)
                val type = host.optString("type")
                Text(if (changed) "New $type fingerprint" else "$type fingerprint", style = SettingsType.section)
                FingerprintValue(host.optString("fingerprint"))
                if (changed) {
                    Text("Previously trusted fingerprint", style = SettingsType.section)
                    FingerprintValue(previous)
                }
                error?.let { Text(it, style = SettingsType.detail, color = colors.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = onTrust, enabled = !busy,
                colors = ButtonDefaults.textButtonColors(contentColor = if (changed) colors.error else colors.primary)) {
                Text(if (busy) "Working…" else action)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Not now") } },
    )
}

@Composable private fun FingerprintValue(value: String) {
    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        SelectionContainer {
            Text(value, Modifier.fillMaxWidth().padding(8.dp), style = SettingsType.detail.copy(fontFamily = MonoUi))
        }
    }
}
