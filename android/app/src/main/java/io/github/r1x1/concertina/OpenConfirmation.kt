package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable internal fun ReviewOpen(
    model: RexModel, entry: LiveRequest, open: RexOpen, withNetwork: (() -> Unit,() -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var waiting by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun decline() {
        job?.cancel()
        waiting = false
        entry.send(refusal = "refused")
    }
    fun approve() {
        if (entry.busy || waiting || !entry.current()) return
        waiting = true
        val start = {
            if (waiting && model.requests.selected === entry && !entry.busy) {
                job = scope.launch {
                    try {
                        acceptOpen(model,entry,{ lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }) { url ->
                            PortForwards.openBrowser(context,url) {}
                        }
                    } finally {
                        waiting = false
                    }
                }
            }
        }
        if (!open.needsNetwork) start()
        else withNetwork(start) {
            if (waiting && model.requests.selected === entry) {
                model.requests.notice = "Allow local network access to open this request."
                decline()
            }
        }
    }

    val route = open.source.route(entry.client.state.value.catalog)
    AlertDialog(
        onDismissRequest = { if (!entry.busy && !waiting) model.requests.putAway() },
        title = { Text(when {
            open.file!=null -> "Preview remote file?"
            open.callback!=null -> "Open sign-in link?"
            open.local!=null -> "Forward and open link?"
            else -> "Open in browser?"
        },style = SettingsType.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OpenDetails(open,route.location(entry.server.label))
                if (entry.error.isNotBlank()) Text(entry.error, color = MaterialTheme.colorScheme.error)
                if (waiting || entry.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(::approve,enabled = !entry.busy && !waiting) {
                Text(when {
                    open.file!=null -> "Preview"
                    open.callback!=null || open.local!=null -> "Forward and open"
                    else -> "Open"
                })
            }
        },
        dismissButton = { TextButton(::decline,enabled = !entry.busy) { Text(if (waiting) "Cancel" else "Decline") } },
    )
}

@Composable internal fun OpenDetails(open: RexOpen,location: String) {
    val colors = MaterialTheme.colorScheme
    var reveal by remember(open) { mutableStateOf(false) }
    val source = open.source
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(open.file?.path ?: open.title,style = SettingsType.paneTitle.copy(fontFamily=MonoUi),color = colors.onSurface)
        Text(location,style = SettingsType.section,color = colors.primary)
        if (source.location.isNotBlank()) Text(source.location,style = SettingsType.detail)
        val client = listOf(source.name,source.kind,source.requester.takeLast(8)).filter(String::isNotBlank)
        Text("Requested by ${client.joinToString(" · ")}",style = SettingsType.detail,color = colors.onSurfaceVariant)
        open.local?.let {
            Text("Forward a temporary phone port to ${it.address()} on $location for up to 30 minutes.",
                style = SettingsType.body)
        }
        open.callback?.let {
            Text("Reserve phone port ${it.port} for the sign-in callback to ${it.address()} on $location.",
                style = SettingsType.body)
            Text("The port closes after the reply or 5 minutes.",style = SettingsType.detail)
        }
        if (open.local!=null || open.callback!=null) {
            Text("Other apps on this phone can use the port while it’s open. Stop it in Port forwarding.",
                style = SettingsType.detail,color = colors.onSurfaceVariant)
        }
        if (open.file!=null) {
            Text("Download a temporary copy for preview in Concertina.",style = SettingsType.body)
            if (open.previewMayRunScripts(LocalFileHandling.current)) {
                Text("This HTML preview can run embedded JavaScript. Open it only if you trust the file.",
                    style = SettingsType.body, color = colors.error)
            }
        } else {
            TextButton({ reveal = !reveal },contentPadding = PaddingValues(horizontal = 0.dp)) {
                Text(if (reveal) "Hide full link" else "Show full link")
            }
            if (reveal) Text(open.url,style = SettingsType.detail.copy(fontFamily=MonoUi))
        }
    }
}
