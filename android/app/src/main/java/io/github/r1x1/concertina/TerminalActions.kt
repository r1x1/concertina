package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal fun WindowItem.terminalCloseTarget(session: String, block: String, title: String, paneTitle: String) =
    if (blocks.size == 1) TerminalCloseTarget(session, id, title, true, listOf(block))
    else TerminalCloseTarget(session, block, paneTitle, false, listOf(block))

internal const val UnknownPaneHost = "Files and forwarding need Rex API 48 to identify this pane’s host."

@Composable internal fun TerminalActions(
    title: String,
    server: String,
    controlled: Boolean,
    ready: Boolean,
    dimensions: Pair<Int, Int>?,
    onControl: () -> Unit,
    onPaste: () -> Boolean,
    onImage: () -> Unit,
    onFile: () -> Unit,
    onCopy: () -> Unit,
    onForwards: () -> Unit,
    onFiles: () -> Unit,
    onDismiss: () -> Unit,
    close: TerminalCloseTarget?,
    onClose: (TerminalCloseTarget) -> Unit,
    programResume: ProgramResumeStatus?,
    triggerBounds: Rect,
    block: BlockDetails = BlockDetails(),
    hostKnown: Boolean = true,
    onNewTab: (() -> Unit)? = null,
    onSplit: (() -> Unit)? = null,
    onActions: (() -> Unit)? = null,
    onInspect: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    ContextActionMenu(
        expanded = true,
        onDismissRequest = onDismiss,
        focusable = false,
        triggerBounds = triggerBounds,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                title,
                Modifier.semantics { heading() },
                style = SettingsType.paneTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val context = listOfNotNull(
                server.takeIf { it.isNotBlank() },
                dimensions?.let { (cols, rows) -> "$cols × $rows" },
            ).joinToString(" · ")
            if (context.isNotBlank()) Text(
                context,
                style = SettingsType.detail,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            block.plugin?.takeIf { it.updatePending }?.let {
                Text(it.description, style = SettingsType.detail, color = colors.onSurfaceVariant)
            }
            if (!hostKnown && block.shell) Text(UnknownPaneHost,style = SettingsType.detail,color = colors.onSurfaceVariant)
            programResume?.let { status ->
                Text(status.summary(), style = SettingsType.detail, color = colors.onSurfaceVariant)
            }
        }
        if (onNewTab != null) MenuAction("New tab…", ChromeIcon.TAB, enabled = ready) {
            onDismiss()
            onNewTab()
        }
        if (onSplit != null) MenuAction("New pane…", ChromeIcon.SPLIT, enabled = ready) {
            onDismiss()
            onSplit()
        }
        if (onActions != null) MenuAction("Pane actions", ChromeIcon.CODE, enabled = ready) {
            onDismiss()
            onActions()
        }
        if (block.renderable && onInspect != null) MenuAction("View output", ChromeIcon.READ, enabled = ready) {
            onDismiss()
            onInspect()
        }
        if (block.renderable) MenuAction("Copy viewport", ChromeIcon.COPY) {
            onCopy()
            onDismiss()
        }
        if (block.renderable) MenuAction("Paste", ChromeIcon.PASTE, enabled = controlled) {
            onDismiss()
            onPaste()
        }
        if (hostKnown && block.shell) MenuAction("Attach file", ChromeIcon.FILE, enabled = controlled) {
            onDismiss()
            onFile()
        }
        if (hostKnown && block.shell) MenuAction("Attach image", ChromeIcon.IMAGE, enabled = controlled) {
            onDismiss()
            onImage()
        }
        if (hostKnown && block.shell) MenuAction("Files", ChromeIcon.FOLDER, enabled = ready) {
            onDismiss()
            onFiles()
        }
        if (hostKnown && block.shell) MenuAction("Port forwarding", ChromeIcon.FORWARD, enabled = ready) {
            onDismiss()
            onForwards()
        }
        HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = colors.outline.copy(alpha = 0.4f))
        if (block.renderable) MenuAction(
            label = if (controlled) "Release control" else "Take control",
            icon = ChromeIcon.POINTER,
            enabled = ready,
        ) {
            onDismiss()
            onControl()
        }
        if (close != null) MenuAction(if (close.tab) "Close tab" else "Close pane", ChromeIcon.CLOSE, enabled = ready, destructive = true) {
            onDismiss()
            onClose(close)
        }
    }
}

private fun ProgramResumeStatus.summary(): String {
    val description = when (state) {
        "ready" -> "Ready to resume"
        "blocked" -> when (reason) {
            "no_rule" -> "No matching resume rule"
            "dir_not_allowed" -> "Working directory is outside the resume rule"
            "flag_not_listed", "flag_value", "flags_differ" -> "Launch flags differ from the resume rule"
            "program_differs" -> "The resume rule specifies a different program"
            "wrapped" -> "Program started through a wrapper"
            "launch_unreadable" -> "Rex couldn’t read the launch arguments"
            "config_incomplete" -> "Rex couldn’t load its configuration"
            else -> "Rex declined the resume command"
        }
        "none" -> "No resume record"
        "notSelected" -> "No program selected to resume"
        else -> "Resume status unavailable"
    }
    return listOf(program, description).filter(String::isNotBlank).joinToString(" · ")
}
