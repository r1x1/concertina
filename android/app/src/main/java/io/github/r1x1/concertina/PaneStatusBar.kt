package io.github.r1x1.concertina

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize

internal data class PaneSibling(
    val id: String,
    val title: String,
    val program: ProgramIdentity,
    val status: PaneTileStatus? = null,
)

internal enum class PaneStatusTone { NEUTRAL, ACTIVE, POSITIVE, WARNING, DANGER }

internal data class PaneStatusModel(
    val statusLabel: String = "",
    val statusTone: PaneStatusTone = PaneStatusTone.NEUTRAL,
    val pulsing: Boolean = false,
    val spinning: Boolean = false,
    val progress: Int? = null,
    val contextLabel: String = "",
    val contextMono: Boolean = false,
) {
    val hasSecondaryLine: Boolean get() = statusLabel.isNotBlank() || contextLabel.isNotBlank()
}

/** Keeps the tail folder visible when a pane's working directory is deeply nested. */
internal fun formatCompactPath(raw: String, maxChars: Int = 28): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val normalized = when {
        trimmed == "/" || trimmed == "~" || trimmed == "~/" -> trimmed
        else -> trimmed.trimEnd('/')
    }
    if (normalized.length <= maxChars) return normalized
    val prefix = when {
        normalized.startsWith("~/") -> "~/"
        normalized.startsWith("/") -> "/"
        else -> ""
    }
    val body = normalized.removePrefix(prefix)
    val segments = body.split('/').filter { it.isNotEmpty() }
    if (segments.size >= 2) {
        val tailTwo = "${prefix}…/${segments[segments.size - 2]}/${segments.last()}"
        if (tailTwo.length <= maxChars) return tailTwo
        val tailOne = "${prefix}…/${segments.last()}"
        if (tailOne.length <= maxChars) return tailOne
        return tailOne
    }
    return "…${normalized.takeLast((maxChars - 1).coerceAtLeast(1))}"
}

internal fun resolvePaneStatusModel(
    phase: String,
    networkAvailable: Boolean?,
    ready: Boolean,
    controlled: Boolean,
    paneStatus: PaneTileStatus?,
    directory: String,
    sessionLabel: String,
    title: String,
): PaneStatusModel {
    val compactDir = formatCompactPath(directory)
    val contextLabel = when {
        compactDir.isNotBlank() -> compactDir
        sessionLabel.isNotBlank() && !sessionLabel.equals(title, ignoreCase = true) -> sessionLabel
        phase == "preview" && !title.equals("Preview", ignoreCase = true) -> "Preview"
        else -> ""
    }
    val contextMono = compactDir.isNotBlank()

    if (phase == "error") {
        val offline = networkAvailable == false
        return PaneStatusModel(
            statusLabel = if (offline) "Offline" else "Connection error",
            statusTone = if (offline) PaneStatusTone.WARNING else PaneStatusTone.DANGER,
            contextLabel = contextLabel,
            contextMono = contextMono,
        )
    }
    if (phase == "connecting" || phase == "reconnecting") {
        val offline = networkAvailable == false
        return PaneStatusModel(
            statusLabel = when {
                offline -> "Offline"
                phase == "connecting" -> "Connecting…"
                else -> "Reconnecting"
            },
            statusTone = if (offline) PaneStatusTone.WARNING else PaneStatusTone.ACTIVE,
            spinning = !offline,
            contextLabel = contextLabel,
            contextMono = contextMono,
        )
    }

    val state = paneStatus?.state
    if (paneStatus != null && ((state != null && state != ActivityState.IDLE) || paneStatus.busy)) {
        val tone = when {
            paneStatus.terminalProgress?.state == "error" || state == ActivityState.ERROR -> PaneStatusTone.DANGER
            paneStatus.terminalProgress?.state == "pause" || state == ActivityState.BLOCKED -> PaneStatusTone.WARNING
            state == ActivityState.DONE -> PaneStatusTone.POSITIVE
            else -> PaneStatusTone.ACTIVE
        }
        val label = paneStatus.label.ifBlank {
            if (paneStatus.busy) "Working" else state?.label.orEmpty()
        }
        return PaneStatusModel(
            statusLabel = label,
            statusTone = tone,
            pulsing = tone == PaneStatusTone.ACTIVE && paneStatus.busy && paneStatus.progress == null,
            progress = paneStatus.progress,
            contextLabel = contextLabel,
            contextMono = contextMono,
        )
    }

    if (ready && !controlled) {
        return PaneStatusModel(
            statusLabel = "Read-only",
            statusTone = PaneStatusTone.NEUTRAL,
            contextLabel = contextLabel,
            contextMono = contextMono,
        )
    }

    return PaneStatusModel(
        contextLabel = contextLabel,
        contextMono = contextMono,
    )
}

@Composable private fun paneToneColor(tone: PaneStatusTone): Color {
    val colors = MaterialTheme.colorScheme
    val palette = LocalTerminalPalette.current
    return when (tone) {
        PaneStatusTone.DANGER -> colors.error
        PaneStatusTone.WARNING -> Color(palette.ansi[3])
        PaneStatusTone.POSITIVE -> Color(palette.ansi[2])
        PaneStatusTone.ACTIVE -> palette.workingColor
        PaneStatusTone.NEUTRAL -> colors.onSurfaceVariant
    }
}

// The buttons touch, so their targets are full size without taking room from the title.
private val PaneHeaderActionSize = 48.dp
private val PaneHeaderInlinePadding = 8.dp
private val PaneHeaderIconSize = 26.dp
private val PaneHeaderIconSpacing = 8.dp
private val PaneHeaderTitleStyle = SettingsType.paneTitle.copy(
    fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold,
)
private val PaneHeaderStatusStyle = SettingsType.detail.copy(
    fontSize = 11.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium,
)
private val PaneHeaderSeparatorStyle = SettingsType.detail.copy(fontSize = 11.5.sp, lineHeight = 14.sp)
private val PaneHeaderSubtitleSpacing = 5.dp
private val PaneSwitcherChromeWidth = 27.dp
private val PaneSwitcherTextStyle = TextStyle(
    fontFamily = MonoUi, fontSize = 11.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium,
)

private fun paneHeaderContextStyle(mono: Boolean) = SettingsType.detail.copy(
    fontSize = if (mono) 11.sp else 11.5.sp, lineHeight = 14.sp, fontFamily = if (mono) MonoUi else null,
)

@Composable internal fun PaneStatusBar(
    title: String,
    program: ProgramIdentity,
    status: PaneTileStatus?,
    phase: String,
    networkAvailable: Boolean?,
    ready: Boolean,
    controlled: Boolean,
    directory: String = "",
    sessionLabel: String = "",
    siblings: List<PaneSibling> = emptyList(),
    selectedId: String = "",
    onBrowser: () -> Unit,
    onNewTab: (WindowsShell?) -> Unit,
    defaultShell: WindowsShell? = null,
    onSelectPane: (String) -> Unit = {},
    onMenu: (() -> Unit)?,
    modifier: Modifier = Modifier,
    restoring: Boolean = false,
    overviewExpanded: Boolean = false,
    onOverview: (() -> Unit)? = null,
    sessionId: String = "",
    direction: Int = 0,
    motion: PaneSwipe? = null,
    transition: TerminalTransition? = null,
    others: OtherTasks = OtherTasks(),
    menu: @Composable (Rect) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val displayTitle = title.ifBlank { program.title }
    val statusModel = remember(phase, networkAvailable, ready, controlled, status, directory, sessionLabel, displayTitle) {
        resolvePaneStatusModel(phase, networkAvailable, ready, controlled, status, directory, sessionLabel, displayTitle)
    }
    val selectedIndex = remember(siblings, selectedId) { siblings.indexOfFirst { it.id == selectedId } }
    val showSwitcher = siblings.size > 1 && selectedIndex >= 0
    val target = motion?.target
    val arrival = if (motion != null && target != null) {
        val incoming = selectedId == target.pane.id && (target.session == null || target.session.id == sessionId)
        Modifier.graphicsLayer {
            val fraction = if (incoming) 1f - motion.progress else motion.progress
            translationX = motion.direction * (if (incoming) 1 else -1) * fraction * 32.dp.toPx()
            alpha = 1f - fraction * if (incoming) .9f else .55f
            if (target.crossesSession) {
                scaleX = 1f - .08f * sessionLift(motion.progress)
                scaleY = scaleX
            }
        }
    } else transition?.enter(header = true) ?: paneIdentityMotion(sessionId to selectedId, direction)
    val identity = if (onOverview == null) arrival else Modifier
        .clip(RoundedCornerShape(10.dp))
        .background(if (overviewExpanded) colors.primary.copy(alpha = .10f) else Color.Transparent)
        .clickable(role = Role.Button, onClickLabel = if (overviewExpanded) "Close terminal overview" else "Open terminal overview",
            onClick = onOverview)
        .semantics { stateDescription = if (overviewExpanded) "Expanded" else "Collapsed" }
        .then(arrival)
    val switcherWidth = if (showSwitcher) {
        maxOf(PaneHeaderActionSize, paneHeaderTextWidth("${selectedIndex + 1}/${siblings.size}", PaneSwitcherTextStyle) +
            PaneSwitcherChromeWidth)
    } else 0.dp
    PaneHeader(
        displayTitle, program, statusModel, onBrowser,
        actionsWidth = PaneHeaderActionSize * 2 + switcherWidth,
        modifier = modifier.restoreShade(restoring).background(colors.surfaceContainer),
        identity = identity,
        expanded = overviewExpanded.takeIf { onOverview != null || restoring },
        others = others,
    ) {
        NewTabMenu(defaultShell.takeIf { ready }, onNewTab) { click, hold ->
            StatusBarIconButton(ChromeIcon.ADD, "New tab", enabled = ready, onLongClick = hold, onClick = click)
        }
        if (showSwitcher) {
            PaneSiblingPill(
                siblings = siblings,
                selectedIndex = selectedIndex,
                enabled = ready,
                onSelect = onSelectPane,
            )
        }
        var menuAnchor by remember { mutableStateOf(Rect.Zero) }
        Box(Modifier.onGloballyPositioned { menuAnchor = Rect(it.localToScreen(Offset.Zero), it.size.toSize()) }) {
            StatusBarIconButton(
                icon = ChromeIcon.MORE,
                description = "Terminal actions",
                enabled = onMenu != null,
                onClick = { onMenu?.invoke() },
            )
            menu(menuAnchor)
        }
    }
}

@Composable internal fun paneHeaderTextWidth(text: String, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    return with(LocalDensity.current) { measurer.measure(text, style, maxLines = 1).size.width.toDp() }
}

@Composable internal fun PaneHeader(
    displayTitle: String,
    program: ProgramIdentity,
    statusModel: PaneStatusModel,
    onBrowser: () -> Unit,
    actionsWidth: Dp,
    modifier: Modifier = Modifier,
    identity: Modifier = Modifier,
    expanded: Boolean? = null,
    others: OtherTasks = OtherTasks(),
    actions: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val toneColor = paneToneColor(statusModel.statusTone)
    val statusTextColor = when (statusModel.statusTone) {
        PaneStatusTone.DANGER, PaneStatusTone.WARNING, PaneStatusTone.POSITIVE -> toneColor
        PaneStatusTone.ACTIVE, PaneStatusTone.NEUTRAL -> colors.onSurfaceVariant
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val identityWidth = maxWidth - PaneHeaderActionSize - actionsWidth
        val availableTextWidth = identityWidth - PaneHeaderInlinePadding * 2 - PaneHeaderIconSize - PaneHeaderIconSpacing
        val availableTitleWidth = availableTextWidth - if (expanded != null) 18.dp else 0.dp
        val legibleTitleWidth = with(LocalDensity.current) { PaneHeaderTitleStyle.fontSize.toDp() * 7 }
        // Only the identity determines the layout. A transient status must never resize the PTY.
        val narrow = availableTitleWidth < legibleTitleWidth
        val stackedIdentity = narrow && run {
            val titleWidth = paneHeaderTextWidth(displayTitle, PaneHeaderTitleStyle)
            val contextWidth = paneHeaderTextWidth(statusModel.contextLabel, paneHeaderContextStyle(statusModel.contextMono))
            titleWidth > availableTitleWidth || contextWidth > availableTextWidth
        }
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = PaneStatusBarMinHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    StatusBarIconButton(
                        icon = ChromeIcon.GRID,
                        description = "Workspace browser",
                        state = others.description.takeIf { others.count > 0 },
                        onClick = onBrowser,
                    )
                    if (others.count > 0) OtherTasksBadge(others, Modifier.align(Alignment.TopEnd))
                }
                if (stackedIdentity) {
                    Spacer(Modifier.weight(1f))
                } else {
                    PaneHeaderIdentity(
                        displayTitle, program,
                        if (narrow && statusModel.statusLabel.isNotBlank()) statusModel.copy(contextLabel = "") else statusModel,
                        toneColor, statusTextColor,
                        modifier = Modifier.weight(1f).then(identity).heightIn(min = 48.dp)
                            .padding(horizontal = PaneHeaderInlinePadding),
                        expanded = expanded,
                    )
                }
                actions()
            }
            if (stackedIdentity) {
                PaneHeaderIdentity(
                    displayTitle, program, statusModel, toneColor, statusTextColor,
                    modifier = Modifier.fillMaxWidth().then(identity).padding(start = 11.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
                    expanded = expanded,
                    titleLines = 2,
                )
            }
            HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.45f))
        }
        if (statusModel.progress != null) {
            DeterminateHairlineProgress(statusModel.progress, toneColor, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable private fun PaneHeaderIdentity(
    title: String,
    program: ProgramIdentity,
    status: PaneStatusModel,
    toneColor: Color,
    statusTextColor: Color,
    modifier: Modifier,
    expanded: Boolean?,
    titleLines: Int = 1,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PaneHeaderIconSpacing),
    ) {
        Box(
            Modifier
                .size(PaneHeaderIconSize)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.surfaceVariant.copy(alpha = 0.72f))
                .border(0.5.dp, colors.outline.copy(alpha = 0.48f), RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            ProgramIcon(program, Modifier.size(15.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    title,
                    Modifier.weight(1f, fill = false),
                    style = PaneHeaderTitleStyle,
                    color = colors.onSurface,
                    maxLines = titleLines,
                    overflow = TextOverflow.Ellipsis,
                )
                if (expanded != null) {
                    val angle by animateFloatAsState(if (expanded) 180f else 0f, tween(FeedbackMillis), label = "Overview arrow")
                    ChromeSymbol(ChromeIcon.CHEVRON, Modifier.size(14.dp).rotate(angle),
                        if (expanded) colors.primary else colors.onSurfaceVariant)
                }
            }
            val subtitleMotion = paneIdentityMotion(status.statusLabel.isNotBlank())
            Box(Modifier.heightIn(min = with(LocalDensity.current) { PaneHeaderStatusStyle.lineHeight.toDp() })) {
                if (!status.hasSecondaryLine) return@Box
                Row(
                    modifier = subtitleMotion,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(PaneHeaderSubtitleSpacing),
                ) {
                    if (status.statusLabel.isNotBlank()) {
                        if (status.spinning) {
                            OperationSpinner(
                                size = 10.dp,
                                strokeWidth = 1.4.dp,
                                color = toneColor,
                                indeterminateSemantics = true,
                            )
                        } else {
                            CalmStatusDot(
                                color = toneColor,
                                pulsing = status.pulsing,
                                size = 5.5.dp,
                            )
                        }
                        Text(
                            status.statusLabel,
                            style = PaneHeaderStatusStyle,
                            color = statusTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (status.statusLabel.isNotBlank() && status.contextLabel.isNotBlank()) {
                        Text(
                            "·",
                            style = PaneHeaderSeparatorStyle,
                            color = colors.onSurfaceVariant.copy(alpha = 0.55f),
                        )
                    }
                    if (status.contextLabel.isNotBlank()) {
                        Text(
                            status.contextLabel,
                            Modifier.weight(1f, fill = false),
                            style = paneHeaderContextStyle(status.contextMono),
                            color = colors.onSurfaceVariant.copy(alpha = 0.88f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** Drawn over the button so a new report never changes the header's layout. */
@Composable private fun OtherTasksBadge(others: OtherTasks, modifier: Modifier) {
    val color = if (others.state == ActivityState.DONE) MaterialTheme.colorScheme.primary else workspaceStatusColor(others.state)
    val density = LocalDensity.current
    // Larger text would cover the icon. The count is also in the button's state description.
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.15f))) {
        Badge(modifier.clearAndSetSemantics {}, containerColor = color,
            contentColor = Color(LocalTerminalPalette.current.background)) {
            Text(if (others.count > 99) "99+" else others.count.toString())
        }
    }
}

@Composable private fun StatusBarIconButton(
    icon: ChromeIcon,
    description: String,
    enabled: Boolean = true,
    state: String? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(PaneHeaderActionSize)
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(enabled = enabled, role = Role.Button, onClick = onClick,
                onLongClick = onLongClick, onLongClickLabel = onLongClick?.let { "Choose shell" })
            .semantics {
                contentDescription = description
                if (state != null) stateDescription = state
            },
        contentAlignment = Alignment.Center,
    ) {
        ChromeSymbol(icon, Modifier.size(19.dp), colors.onSurface.copy(alpha = if (enabled) 0.86f else 0.34f))
    }
}

@Composable private fun PaneSiblingPill(
    siblings: List<PaneSibling>,
    selectedIndex: Int,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var expanded by remember(siblings.map { it.id }, selectedIndex, enabled) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf(Rect.Zero) }
    val colors = MaterialTheme.colorScheme
    val pillShape = RoundedCornerShape(8.dp)
    Box(Modifier.onGloballyPositioned { anchor = Rect(it.localToScreen(Offset.Zero), it.size.toSize()) }) {
        Box(
            Modifier
                .height(PaneHeaderActionSize)
                .widthIn(min = PaneHeaderActionSize)
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = enabled, role = Role.Button) { expanded = !expanded }
                .semantics(mergeDescendants = true) {
                    contentDescription = "Pane ${selectedIndex + 1} of ${siblings.size}, switch pane"
                },
            contentAlignment = Alignment.Center,
        ) { Row(
            Modifier
                .height(28.dp)
                .clip(pillShape)
                .background(colors.surfaceVariant.copy(alpha = 0.78f))
                .border(0.8.dp, colors.outline.copy(alpha = 0.52f), pillShape)
                .padding(start = 8.dp, end = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                "${selectedIndex + 1}/${siblings.size}",
                style = PaneSwitcherTextStyle,
                color = colors.onSurfaceVariant,
            )
            ChromeSymbol(ChromeIcon.CHEVRON, Modifier.size(12.dp), colors.onSurfaceVariant.copy(alpha = 0.8f))
        } }
        ContextActionMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            focusable = false,
            triggerBounds = anchor,
        ) {
            siblings.forEachIndexed { index, sibling ->
                val current = index == selectedIndex
                val statusState = sibling.status?.state
                val hasIndicator = (statusState != null && statusState != ActivityState.IDLE) || sibling.status?.busy == true
                DropdownMenuItem(
                    modifier = Modifier.semantics { selected = current },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                sibling.title.ifBlank { sibling.program.title },
                                Modifier.weight(1f, fill = false),
                                style = SettingsType.detail.copy(
                                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (current) colors.onSurface else colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (hasIndicator) {
                                val dotColor = workspaceStatusColor(statusState, sibling.status?.terminalProgress)
                                CalmStatusDot(
                                    color = dotColor,
                                    pulsing = sibling.status?.busy == true && sibling.status.progress == null,
                                    size = 5.5.dp,
                                )
                            }
                        }
                    },
                    leadingIcon = { ProgramIcon(sibling.program, Modifier.size(16.dp)) },
                    trailingIcon = if (current) {
                        { ChromeSymbol(ChromeIcon.CHECK, Modifier.size(16.dp), colors.primary) }
                    } else null,
                    enabled = enabled,
                    onClick = {
                        expanded = false
                        if (!current) onSelect(sibling.id)
                    },
                )
            }
        }
    }
}
