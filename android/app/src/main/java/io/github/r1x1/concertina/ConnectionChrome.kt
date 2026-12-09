package io.github.r1x1.concertina

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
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

@Composable internal fun ConnectionNotice(phase: String, network: Boolean?, onRetry: () -> Unit, detail: String = "") {
    val message = connectionMessage(phase, network)
    FloatingNotice(message, timeout = 9_000) {
        Column {
            NoticeLine(message.orEmpty(), ChromeIcon.UNPLUG, error = phase == "error",
                busy = network != false && phase != "error") {
                TextButton(onClick = onRetry, enabled = network != false) { Text("Retry now") }
            }
            if (detail.isNotBlank()) Text(detail, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                style = SettingsType.detail)
            if (network != false && phase != "connecting") {
                LocalNetworkPermissionAction(Modifier.padding(start = 8.dp), onGranted = onRetry)
            }
        }
    }
}

@Composable internal fun CloseNotice(state: AppState, ready: Boolean, onUndo: (Long) -> Unit) {
    val undo = state.undoClose
    val close = undo ?: state.recentClose ?: return
    FloatingNotice(close.serial, timeout = 9_000) {
        val action: (@Composable () -> Unit)? = undo?.let {
            { TextButton(enabled = ready, onClick = { onUndo(it.serial) }) { Text("Undo") } }
        }
        NoticeLine(if (close.tab) "Tab closed" else "Pane closed", if (close.tab) ChromeIcon.TAB else ChromeIcon.SPLIT, action = action)
    }
}

@Composable internal fun OtherOwnerNotice(
    block: String, otherOwner: Boolean, ready: Boolean, dimensions: Pair<Int, Int>?, onTake: () -> Unit,
) {
    if (!ready || !otherOwner) return
    var visible by remember(block) { mutableStateOf(false) }
    LaunchedEffect(block) { delay(350); visible = true }
    FloatingNotice(block.takeIf { visible }, timeout = 9_000) {
        NoticeLine("Sized by another client" + (dimensions?.let { " · ${it.first}×${it.second}" } ?: ""), ChromeIcon.RESIZE) {
            TextButton(onClick = onTake) { Text("Take over") }
        }
    }
}
