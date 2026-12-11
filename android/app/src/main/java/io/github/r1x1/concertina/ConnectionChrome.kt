package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal fun connectionMessage(phase: String, network: Boolean?): String? = when {
    phase !in listOf("connecting", "reconnecting", "error") -> null
    network == false -> "Waiting for network · input paused"
    phase == "connecting" -> "Connecting…"
    phase == "error" -> "Connection error · input paused"
    else -> "Reconnecting · input paused"
}

@Composable internal fun ConnectionNotice(
    phase: String,
    network: Boolean?,
    onRetry: () -> Unit,
    detail: String = "",
    serverLabel: String = "",
    onWorkspace: (() -> Unit)? = null,
) {
    val message = connectionMessage(phase, network)
    val tone = when {
        phase == "error" -> NoticeTone.ERROR
        network == false || phase == "reconnecting" -> NoticeTone.WARNING
        else -> NoticeTone.INFO
    }
    val subDetail = listOf(serverLabel, detail).filter { it.isNotBlank() }.joinToString(" · ")
    FloatingNotice(message, timeout = null) {
        val fullWidth = LocalNoticeFillsWidth.current
        val width = if (fullWidth) Modifier.fillMaxWidth() else Modifier.widthIn(max = 360.dp)
        Column(width) {
            NoticeLine(
                text = message.orEmpty(),
                icon = ChromeIcon.UNPLUG,
                tone = tone,
                busy = network != false && phase != "error",
                detail = subDetail,
                action = if (onWorkspace == null) {
                    { TextButton(onClick = onRetry, enabled = network != false) { Text("Retry now") } }
                } else null,
            )
            if (onWorkspace != null) {
                FlowRow(
                    Modifier.align(Alignment.End).padding(start = 48.dp, end = 6.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                ) {
                    TextButton(onClick = onWorkspace, modifier = Modifier.heightIn(min = 48.dp)) { Text("Workspace") }
                    FilledTonalButton(
                        onClick = onRetry,
                        enabled = network != false,
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    ) { Text("Retry now") }
                }
            }
            if (network != false && phase != "connecting") {
                LocalNetworkPermissionAction(Modifier.padding(start = 40.dp, bottom = 4.dp), onGranted = onRetry)
            }
        }
    }
}

@Composable internal fun CloseNotice(
    state: AppState,
    ready: Boolean,
    onUndo: (Long) -> Unit,
    closedLabel: String = "",
) {
    val undo = state.undoClose
    val close = undo ?: state.recentClose ?: return
    FloatingNotice(close.serial, timeout = 9_000, showCountdown = undo != null) {
        val action: (@Composable () -> Unit)? = undo?.let {
            {
                FilledTonalButton(
                    enabled = ready,
                    onClick = { onUndo(it.serial) },
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                ) { Text("Undo") }
            }
        }
        NoticeLine(
            text = if (close.tab) "Tab closed" else "Pane closed",
            icon = if (close.tab) ChromeIcon.TAB else ChromeIcon.SPLIT,
            detail = closedLabel,
            action = action,
        )
    }
}

@Composable internal fun OtherOwnerNotice(
    block: String,
    otherOwner: Boolean,
    ready: Boolean,
    dimensions: Pair<Int, Int>?,
    onTake: () -> Unit,
) {
    if (!ready || !otherOwner) return
    var visible by remember(block) { mutableStateOf(false) }
    LaunchedEffect(block) { delay(350); visible = true }
    val detail = listOfNotNull(
        dimensions?.let { "${it.first}×${it.second}" },
        "Reflow to fit this phone",
    ).joinToString(" · ")
    FloatingNotice(block.takeIf { visible }, timeout = null) {
        NoticeLine(
            text = "Sized for another screen",
            icon = ChromeIcon.RESIZE,
            detail = detail,
        ) {
            FilledTonalButton(
                onClick = onTake,
                modifier = Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) { Text("Take over") }
        }
    }
}
