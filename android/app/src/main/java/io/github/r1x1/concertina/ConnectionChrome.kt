package io.github.r1x1.concertina

import androidx.compose.runtime.*
import kotlinx.coroutines.delay

@Composable internal fun CloseNotice(
    state: AppState,
    ready: Boolean,
    onUndo: (Long) -> Unit,
    closedLabel: String = "",
) {
    val close = state.recentClose ?: return
    val undo = state.undoClose?.takeIf { !close.tab && it.serial == close.serial }
    FloatingNotice(close.serial, timeout = 9_000, showCountdown = undo != null) {
        val action: (@Composable () -> Unit)? = undo?.let {
            {
                NoticeAction("Undo", primary = true, enabled = ready) { onUndo(it.serial) }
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
    showingPane: Boolean = true,
) {
    if (!ready || !otherOwner) return
    var visible by remember(block) { mutableStateOf(false) }
    LaunchedEffect(block) { delay(350); visible = true }
    val detail = listOfNotNull(
        dimensions?.let { "${it.first}×${it.second}" },
        "Reflow to fit this phone",
    ).joinToString(" · ")
    FloatingNotice(block.takeIf { visible }, timeout = null, active = showingPane) {
        NoticeLine(
            text = "Sized for another screen",
            icon = ChromeIcon.RESIZE,
            detail = detail,
        ) {
            NoticeAction("Take over", primary = true, onClick = onTake)
        }
    }
}
