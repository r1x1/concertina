package io.github.r1x1.concertina

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed

@Composable internal fun ForwardLinkUi(modifier: Modifier=Modifier) {
    val context=LocalContext.current
    PortForwards.approval?.let { item ->
        AlertDialog(onDismissRequest=PortForwards::cancelApproval,
            title={Text("Open phone port${item.localPort.takeIf {it>0}?.let {" $it"}.orEmpty()}?", style = SettingsType.title)},
            text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("Forward to ${item.target} on ${item.location}.")
                Text("Only apps on this phone can reach the listener. The remote service still controls authentication.",
                    style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }},
            confirmButton={TextButton(onClick={PortForwards.approve(context)}) {Text("Open port")}},
            dismissButton={TextButton(onClick=PortForwards::cancelApproval) {Text("Cancel")}})
    }
    val message=PortForwards.linkNotice
    if (message?.autoOpen == true) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(message, lifecycle) {
            lifecycle.withResumed {
                if (PortForwards.linkNotice == message) {
                    PortForwards.linkNotice = message.copy(autoOpen = false)
                    PortForwards.openBrowser(context, message.url)
                }
            }
        }
    }
    if (message != null) FloatingNotice(
        message,
        timeout = if (message.url.isBlank() && message.error.isBlank()) null else 10_000L,
        onDismiss = { if (PortForwards.linkNotice == message) PortForwards.dismissLinkNotice() },
    ) {
        val current = PortForwards.linkNotice == message
        val failed = message.error.isNotBlank()
        val ready = message.url.isNotBlank() && !failed
        val choosingPort = PortForwards.conflict?.id == message.id
        val record = PortForwards.items.firstOrNull { it.id == message.id }
        val serverName = record?.location?.takeIf { it.isNotBlank() }
            ?: message.title.substringBefore(" · ").takeIf { it.isNotBlank() && it != "Port forwarding" }.orEmpty()
        val endpoint = record?.target ?: message.url.substringAfter("://").substringBefore('/')
        val remappedPort = record?.takeIf { ready && it.boundPort > 0 && it.boundPort != it.port }
        val colors = MaterialTheme.colorScheme
        val readyAccent = workspaceConnectedColor()
        val label = when {
            failed -> "Forwarding failed"
            ready -> "Forward ready"
            choosingPort -> "Choose a phone port"
            else -> "Starting forward…"
        }
        val accent = when {
            failed -> colors.error
            ready -> readyAccent
            else -> colors.primary
        }
        NoticeLayout(
            accent = accent,
            icon = {
                when {
                    failed -> ChromeSymbol(ChromeIcon.UNPLUG, Modifier.size(18.dp), accent)
                    ready || choosingPort -> ChromeSymbol(ChromeIcon.FORWARD, Modifier.size(18.dp), accent)
                    else -> OperationSpinner(size = 18.dp, color = accent, indeterminateSemantics = true)
                }
            },
            modifier = modifier.semantics { contentDescription = "Port forwarding" },
            actions = {
                NoticeAction("Dismiss", enabled = current, description = "Dismiss forwarding notice") {
                    PortForwards.dismissLinkNotice()
                }
                if (ready) {
                    NoticeAction("Copy", enabled = current, description = "Copy forwarded link") {
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("Forwarded link", message.url))
                    }
                    NoticeAction("Open", primary = true, enabled = current, description = "Open forwarded link") {
                        PortForwards.openBrowser(context, message.url)
                    }
                }
            },
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, style = NoticeType.title, color = if (failed) colors.error else colors.onSurface)
                if (serverName.isNotBlank()) {
                    Text(serverName, style = NoticeType.detail, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (endpoint.isNotBlank()) {
                Text(endpoint, style = NoticeType.mono, color = colors.onSurfaceVariant)
            }
            if (remappedPort != null) {
                Text(
                    "Phone :${remappedPort.boundPort} → :${remappedPort.port}",
                    style = NoticeType.mono,
                    color = readyAccent,
                )
            }
            if (failed) {
                Text(message.error, style = NoticeType.detail, color = colors.onSurfaceVariant)
            }
        }
    }
    val conflict=PortForwards.conflict
    val target=PortForwards.items.firstOrNull {it.id==conflict?.id}
    if(conflict!=null && target!=null) {
        val owner=PortForwards.items.firstOrNull {it.id==conflict.owner}
        AlertDialog(onDismissRequest=PortForwards::cancelConflict,
            title={Text("Phone port ${target.localPort} is unavailable",style=SettingsType.title)},
            text={Text(if(owner!=null) "${owner.location} is forwarding ${owner.target} on this port."
                else "This port is reserved or in use by another app.",style=SettingsType.body)},
            confirmButton={Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.End,
                verticalArrangement=Arrangement.spacedBy(4.dp)) {
                TextButton(onClick={PortForwards.resolve(context,false)},modifier=Modifier.heightIn(min=48.dp)) {
                    Text("Choose another port")
                }
                if(owner!=null) TextButton(onClick={PortForwards.resolve(context,true)},modifier=Modifier.heightIn(min=48.dp)) {
                    Text("Stop forward and reuse port",color=MaterialTheme.colorScheme.error)
                }
                TextButton(onClick=PortForwards::cancelConflict,modifier=Modifier.heightIn(min=48.dp)) {
                    Text("Cancel")
                }
            }})
    }
}
