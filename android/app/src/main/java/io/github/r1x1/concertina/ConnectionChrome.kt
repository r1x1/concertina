package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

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
