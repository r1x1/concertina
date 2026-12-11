package io.github.r1x1.concertina

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val SessionCornerRadius = 12.dp

internal fun Modifier.workspaceSessionGutter() = padding(start = 28.dp, end = 16.dp)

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

@Composable internal fun sessionContainerBorderColor(current: Boolean): Color {
    val colors = MaterialTheme.colorScheme
    return colors.outline.copy(alpha = if (current) 0.82f else 0.62f)
}

/** Draws an open-bottom top cap border so the session header fuses seamlessly into its body. */
internal fun Modifier.sessionTopCapBorder(color: Color, radius: Dp = SessionCornerRadius, width: Dp = 1.dp): Modifier =
    drawWithContent {
        drawContent()
        val stroke = width.toPx()
        val half = stroke / 2f
        val r = (radius.toPx() - half).coerceAtLeast(0f)
        val path = Path().apply {
            moveTo(half, size.height)
            lineTo(half, half + r)
            arcTo(Rect(half, half, half + 2f * r, half + 2f * r), 180f, 90f, false)
            lineTo(size.width - half - r, half)
            arcTo(Rect(size.width - half - 2f * r, half, size.width - half, half + 2f * r), 270f, 90f, false)
            lineTo(size.width - half, size.height)
        }
        drawPath(path, color, style = Stroke(width = stroke))
    }

/** Draws continuous side rails (and bottom cap on the final item) for children inside a session card. */
internal fun Modifier.sessionBodyBorder(
    color: Color,
    isLast: Boolean,
    radius: Dp = SessionCornerRadius,
    width: Dp = 1.dp,
): Modifier = drawWithContent {
    drawContent()
    val stroke = width.toPx()
    val half = stroke / 2f
    if (!isLast) {
        drawLine(color, Offset(half, 0f), Offset(half, size.height), stroke)
        drawLine(color, Offset(size.width - half, 0f), Offset(size.width - half, size.height), stroke)
    } else {
        val r = (radius.toPx() - half).coerceAtLeast(0f)
        val path = Path().apply {
            moveTo(half, 0f)
            lineTo(half, size.height - half - r)
            arcTo(Rect(half, size.height - half - 2f * r, half + 2f * r, size.height - half), 180f, -90f, false)
            lineTo(size.width - half - r, size.height - half)
            arcTo(
                Rect(size.width - half - 2f * r, size.height - half - 2f * r, size.width - half, size.height - half),
                90f,
                -90f,
                false,
            )
            lineTo(size.width - half, 0f)
        }
        drawPath(path, color, style = Stroke(width = stroke))
    }
}

/** Shared body container segment so every tab/empty/loading item sits visibly inside its parent session card. */
@Composable internal fun SessionBodySegment(
    current: Boolean,
    isLast: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val borderColor = sessionContainerBorderColor(current)
    val shape = if (isLast) RoundedCornerShape(bottomStart = SessionCornerRadius, bottomEnd = SessionCornerRadius)
    else RectangleShape
    Column(
        modifier
            .fillMaxWidth()
            .workspaceSessionGutter()
            .clip(shape)
            .background(colors.surfaceContainer)
            .sessionBodyBorder(borderColor, isLast = isLast),
        content = content,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun WorkspaceSession(
    model: RexModel,
    target: SessionTarget,
    current: Boolean,
    expanded: Boolean,
    hasBody: Boolean,
    preview: Boolean,
    status: SessionRowStatus,
    canCreateTab: Boolean,
    onNewTab: () -> Unit,
    onReorder: (() -> Unit)?,
    onToggle: () -> Unit,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    sidebar: Boolean = false,
    drillDown: Boolean = false,
    longPressMenus: Boolean = sidebar,
) {
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var close by remember { mutableStateOf(false) }
    val label = target.session.label
    val busy = target.key == model.closingSessionKey || target.key == model.renamingSessionKey
    val actionsReady = model.closingSessionKey.isBlank() && model.renamingSessionKey.isBlank()
    val canLongPress = longPressMenus && !preview && !busy && actionsReady
    val menuPress = remember(canLongPress) { WorkspaceMenuPress() }
    val colors = MaterialTheme.colorScheme
    val borderColor = sessionContainerBorderColor(current)
    val shape = if (hasBody) {
        RoundedCornerShape(topStart = SessionCornerRadius, topEnd = SessionCornerRadius)
    } else {
        RoundedCornerShape(SessionCornerRadius)
    }
    val headerBg = when {
        sidebar -> if (current) colors.surfaceVariant.copy(alpha = 0.4f) else Color.Transparent
        current -> colors.surfaceVariant
        hasBody -> colors.surfaceVariant.copy(alpha = 0.62f)
        else -> colors.surfaceContainer
    }
    val countText = target.detail?.let(::sessionCountLabel)
    val hasStatus = status.label.isNotBlank() || status.busy
    val statusColor = workspaceStatusColor(status.state, status.terminalProgress)
    val highlightStatus = status.state == ActivityState.BLOCKED || status.state == ActivityState.ERROR || status.unread > 0
    val detail = SettingsType.detail.copy(fontSize = 13.sp, lineHeight = 17.sp).forWorkspaceSidebar(sidebar)
    val sessionMenu: @Composable () -> Unit = {
        RaisedDropdownMenu(menu, { menu = false }, menuPress.anchor) {
            if (!current) MenuAction("Switch to session", ChromeIcon.RIGHT) { menu = false; onSelect() }
            MenuAction("Rename session", ChromeIcon.EDIT) { menu = false; rename = true }
            if (onReorder != null) MenuAction("Reorder sessions", ChromeIcon.MOVE) { menu = false; onReorder() }
            MenuAction("Close session", ChromeIcon.CLOSE, destructive = true) { menu = false; close = true }
        }
    }

    Column(
        modifier
            .fillMaxWidth()
            .then(
                if (sidebar) Modifier.clip(RoundedCornerShape(8.dp)).background(headerBg)
                else Modifier.clip(shape).background(headerBg).then(
                    if (hasBody) Modifier.sessionTopCapBorder(borderColor) else Modifier.border(1.dp, borderColor, shape),
                ),
            ),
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
                        role = Role.Button,
                        onClickLabel = when {
                            drillDown -> "Browse session"
                            expanded -> "Collapse session"
                            else -> "Expand session"
                        },
                        onLongClickLabel = "Session actions for $label".takeIf { canLongPress },
                        onLongClick = if (canLongPress) ({ menuPress.capture(); menu = true }) else null,
                        onClick = onToggle,
                    )
                    .semantics {
                        heading()
                        selected = current
                        if (drillDown) {
                            if (current) stateDescription = "Current session"
                        } else {
                            val expansion = if (expanded) "expanded" else "collapsed"
                            stateDescription = if (current) "Current session, $expansion" else expansion
                        }
                    }
                    .heightIn(min = if (sidebar) 48.dp else 56.dp)
                    .padding(
                        start = if (sidebar) 16.dp else 12.dp,
                        end = 4.dp,
                        top = if (sidebar) 4.dp else 8.dp,
                        bottom = if (sidebar) 4.dp else 8.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WorkspaceDisclosure(expanded && !drillDown, if (current) colors.primary else colors.onSurfaceVariant)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    FlowRow(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            label,
                            style = SettingsType.paneTitle.copy(
                                fontSize = 16.sp,
                                lineHeight = 21.sp,
                                fontWeight = FontWeight.SemiBold,
                            ).forWorkspaceSidebar(sidebar),
                            color = colors.onSurface,
                            maxLines = if (sidebar) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (current && !sidebar) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(colors.primaryContainer)
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            ) {
                                Text(
                                    "Active",
                                    style = SettingsType.section.copy(fontSize = 12.sp, lineHeight = 16.sp),
                                    color = colors.onPrimaryContainer,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    if (countText != null || hasStatus) {
                        WorkspaceMetadataRow(sidebar, spacing = 8.dp) {
                            if (countText != null) {
                                Text(
                                    countText,
                                    style = detail,
                                    color = colors.onSurfaceVariant,
                                    maxLines = if (sidebar) 1 else Int.MAX_VALUE,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (hasStatus) Row(verticalAlignment = Alignment.CenterVertically,
                                modifier = if (sidebar) Modifier.weight(1f, fill = false) else Modifier,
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
                                    maxLines = if (sidebar) 1 else Int.MAX_VALUE,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (current && !preview && canCreateTab) {
                    ChromeButton(ChromeIcon.ADD, "New tab in $label", onClick = onNewTab)
                }
                if (busy) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        OperationSpinner(size = 16.dp, strokeWidth = 1.6.dp, color = colors.onSurfaceVariant)
                    }
                } else if (!preview && !longPressMenus) {
                    Box {
                        ChromeButton(ChromeIcon.MORE, "Session actions for $label", enabled = actionsReady) { menu = true }
                        sessionMenu()
                    }
                }
            }
        }
        if (canLongPress) sessionMenu()
        if (hasBody && !sidebar) {
            HorizontalDivider(
                thickness = 1.dp,
                color = if (current) colors.primary.copy(alpha = 0.22f) else colors.outline.copy(alpha = 0.45f),
            )
        }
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
