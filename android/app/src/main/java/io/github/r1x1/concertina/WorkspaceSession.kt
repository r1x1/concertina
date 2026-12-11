package io.github.r1x1.concertina

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun WorkspaceDisclosure(expanded: Boolean, color: Color, modifier: Modifier = Modifier) {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val rotation by animateFloatAsState(
        if (!expanded) 0f else if (rtl) -90f else 90f,
        tween(FeedbackMillis),
        label = "Workspace disclosure",
    )
    ChromeSymbol(if (rtl) ChromeIcon.LEFT else ChromeIcon.RIGHT, modifier.size(16.dp).rotate(rotation), color)
}

internal data class SessionRowStatus(
    val state: ActivityState? = null,
    val label: String = "",
    val progress: Int? = null,
    val busy: Boolean = false,
    val unread: Int = 0,
    val terminalProgress: TerminalProgress? = null,
)

internal fun sessionRowStatus(records: List<ActivityRecord>, seen: Set<String>): SessionRowStatus {
    val record = records.minByOrNull { it.state.priority }
    val report = record?.terminalProgress
    val progress = record?.progress ?: report?.percent
    val unread = records.count { it.notifiable && it.key !in seen }
    val working = records.count { it.state == ActivityState.WORKING || it.terminalProgress?.busy == true }
    val label = when {
        unread > 0 -> if (unread == 1) "1 unread update" else "$unread unread updates"
        working > 1 -> "$working working"
        record?.state == ActivityState.WORKING -> listOf(record.stateLabel, progress?.let { "$it%" }.orEmpty())
            .filter { it.isNotBlank() }.joinToString(" · ")
        report != null -> report.description
        else -> ""
    }
    return SessionRowStatus(
        state = record?.state,
        label = label,
        progress = progress,
        busy = report?.busy == true || (record?.state == ActivityState.WORKING && progress == null),
        unread = unread,
        terminalProgress = report,
    )
}

internal fun sessionCountLabel(detail: SessionDetail): String {
    val tabs = if (detail.tabs == 1) "1 tab" else "${detail.tabs} tabs"
    val panes = if (detail.panes == 1) "1 pane" else "${detail.panes} panes"
    return "$tabs · $panes"
}

@Composable internal fun WorkspaceSession(
    model: RexModel,
    target: SessionTarget,
    current: Boolean,
    expanded: Boolean,
    preview: Boolean,
    status: SessionRowStatus,
    canCreateTab: Boolean,
    onNewTab: () -> Unit,
    onReorder: (() -> Unit)?,
    onToggle: () -> Unit,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    reordering: Boolean = false,
) {
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var close by remember { mutableStateOf(false) }
    val label = target.session.label
    val busy = target.key == model.closingSessionKey || target.key == model.renamingSessionKey
    val actionsReady = model.closingSessionKey.isBlank() && model.renamingSessionKey.isBlank()
    val canLongPress = !reordering && !preview && actionsReady
    val menuPress = remember(canLongPress) { WorkspaceMenuPress() }
    val colors = MaterialTheme.colorScheme
    val headerBg = if (current) colors.surfaceVariant.copy(alpha = 0.4f) else Color.Transparent
    val countText = target.detail?.let(::sessionCountLabel)
    val hasStatus = status.label.isNotBlank() || status.busy
    val statusColor = workspaceStatusColor(status.state, status.terminalProgress)
    val highlightStatus = status.state == ActivityState.BLOCKED || status.state == ActivityState.ERROR || status.unread > 0
    val detail = SettingsType.detail.copy(fontSize = 13.sp, lineHeight = 17.sp).forWorkspaceSidebar()
    val sessionMenu: @Composable () -> Unit = {
        ContextActionMenu(menu, { menu = false }, menuPress.anchor) {
            if (!current) MenuAction("Switch to session", ChromeIcon.RIGHT) { menu = false; onSelect() }
            MenuAction("Rename session", ChromeIcon.EDIT) { menu = false; rename = true }
            if (onReorder != null) MenuAction("Reorder sessions", ChromeIcon.MOVE) { menu = false; onReorder() }
            MenuAction("Close session", ChromeIcon.CLOSE, destructive = true) { menu = false; close = true }
        }
    }

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(headerBg),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .weight(1f)
                    .observeWorkspaceMenuPress(menuPress.takeIf { canLongPress })
                    .combinedClickable(
                        enabled = !reordering,
                        role = Role.Button,
                        onClickLabel = if (expanded) "Collapse session" else "Expand session",
                        onLongClickLabel = "Session actions for $label".takeIf { canLongPress },
                        onLongClick = if (canLongPress) ({ menuPress.capture(); menu = true }) else null,
                        onClick = onToggle,
                    )
                    .semantics {
                        heading()
                        selected = current
                        val expansion = if (expanded) "expanded" else "collapsed"
                        stateDescription = if (current) "Current session, $expansion" else expansion
                    }
                    .heightIn(min = 48.dp)
                    .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WorkspaceDisclosure(expanded, if (current) colors.primary else colors.onSurfaceVariant)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        label,
                        style = SettingsType.paneTitle.copy(
                            fontSize = 16.sp,
                            lineHeight = 21.sp,
                            fontWeight = FontWeight.SemiBold,
                        ).forWorkspaceSidebar(),
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (countText != null || hasStatus) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (countText != null) {
                                Text(
                                    countText,
                                    style = detail,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (hasStatus) Row(verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f, fill = false),
                                horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                CalmStatusDot(
                                    color = statusColor,
                                    pulsing = status.busy && status.progress == null,
                                    size = 6.dp,
                                )
                                Text(
                                    status.label.ifBlank { "Working" },
                                    style = detail.copy(
                                        fontWeight = if (highlightStatus) FontWeight.Medium else FontWeight.Normal,
                                    ),
                                    color = if (highlightStatus || status.state == ActivityState.WORKING) statusColor else colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!reordering && current && !preview && canCreateTab) {
                    ChromeButton(ChromeIcon.ADD, "New tab in $label", onClick = onNewTab)
                }
                if (busy) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        OperationSpinner(size = 16.dp, strokeWidth = 1.6.dp, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
        if (canLongPress) sessionMenu()
    }
    if (rename || close) {
        val live = model.sessionTargets.any { it.key == target.key && it.server.endpoint == target.server.endpoint }
        if (rename) SessionRenameDialog(
            target,
            live && actionsReady,
            { if (model.renameSession(target, it)) rename = false },
            { rename = false },
        )
        if (close) AlertDialog(
            onDismissRequest = { close = false },
            title = { Text("Close $label?") },
            text = { Text("This ends every program in this session on ${target.server.label}.") },
            confirmButton = {
                TextButton(
                    enabled = live && actionsReady,
                    onClick = { model.closeSession(target); close = false },
                ) { Text("Close session", color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { close = false }) { Text("Cancel") } },
        )
    }
}
