package io.github.r1x1.concertina

import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.delay

/** Recovery and the server row own disconnected errors. Session actions have their own notice. */
internal fun AppState.showCommandError(browsing: Boolean): Boolean {
    if (!connected || error.isBlank()) return false
    return when (errorCommand) {
        "rename_session", "close_session", "edit_session_terminal" -> false
        "refresh", "sessions_info", "pane_catalog", "move_tab", "move_pane", "transfer_tab",
        "rename_tab", "rename_pane", "minimize_floating", "dock_pane" -> browsing
        // Creation can take you into the terminal. Closing and Undo work in both views.
        "new_session", "new_tab", "new_pane", "close_tab", "close_pane", "undo_close" -> true
        "block", "session" -> !browsing || selectedBlock.isBlank()
        "" -> !browsing || awaitingPaneSelection
        else -> !browsing
    }
}

@Composable internal fun CloseNotice(
    state: AppState,
    ready: Boolean,
    onUndo: (Long) -> Unit,
    closedLabel: String = "",
    browsing: Boolean = false,
) {
    val close = state.recentClose ?: return
    val undo = state.undoClose?.takeIf { !close.tab && it.serial == close.serial }
    // The disappearing row confirms a close. Don't replay it on return to the pane.
    val closedInBrowser = rememberSaveable(close.serial) { browsing }
    FloatingNotice(close.serial, timeout = 9_000, showCountdown = undo != null,
        active = undo != null || (!browsing && !closedInBrowser)) {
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
