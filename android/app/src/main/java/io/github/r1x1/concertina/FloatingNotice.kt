package io.github.r1x1.concertina

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

internal enum class NoticeTone { INFO, SUCCESS, WARNING, ERROR }

@Composable internal fun noticeToneColor(tone: NoticeTone): Color {
    val scheme = MaterialTheme.colorScheme
    val palette = LocalTerminalPalette.current
    return when (tone) {
        NoticeTone.INFO -> scheme.primary
        NoticeTone.SUCCESS -> Color(palette.ansi[2])
        NoticeTone.WARNING -> Color(palette.ansi[3])
        NoticeTone.ERROR -> scheme.error
    }
}

private class Notice(val content: @Composable () -> Unit)
private class NoticeBoard {
    val entries = mutableStateListOf<Notice>()
    val windows = mutableStateListOf<NoticeHost>()
}
private val LocalNoticeBoard = staticCompositionLocalOf<NoticeBoard?> { null }

private class NoticeHost(val board: NoticeBoard) {
    // Drawer transitions can keep two content hosts composed in the same window.
    val contentHosts = mutableStateListOf<Any>()
    val active get() = board.windows.lastOrNull() === this && board.entries.isNotEmpty()
}
private val LocalNoticeHost = staticCompositionLocalOf<NoticeHost?> { null }
internal val LocalNoticeFillsWidth = staticCompositionLocalOf { false }

@Composable private fun rememberNoticeHost(board: NoticeBoard): NoticeHost {
    val host = remember(board) { NoticeHost(board) }
    DisposableEffect(host) {
        board.windows.add(host)
        onDispose { board.windows.remove(host) }
    }
    return host
}

/** The foremost window draws notices at its content host or, by default, at its top edge. */
@Composable internal fun FloatingNoticeLayer(content: @Composable () -> Unit) {
    val board = LocalNoticeBoard.current ?: remember { NoticeBoard() }
    val host = rememberNoticeHost(board)
    CompositionLocalProvider(LocalNoticeBoard provides board, LocalNoticeHost provides host) {
        Box(Modifier.fillMaxSize()) {
            content()
            if (host.active && host.contentHosts.isEmpty()) {
                NoticeStack(board, Modifier.align(Alignment.TopCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)))
            }
        }
    }
}

@Composable internal fun ContentNoticeHost(modifier: Modifier = Modifier, fullWidth: Boolean = false) {
    val host = LocalNoticeHost.current ?: return
    val anchor = remember { Any() }
    DisposableEffect(host, anchor) {
        host.contentHosts.add(anchor)
        onDispose { host.contentHosts.remove(anchor) }
    }
    if (host.active && host.contentHosts.lastOrNull() === anchor) {
        CompositionLocalProvider(LocalNoticeFillsWidth provides fullWidth) {
            NoticeStack(host.board, modifier)
        }
    }
}

@Composable private fun NoticeStack(board: NoticeBoard, modifier: Modifier = Modifier, newestFirst: Boolean = true) {
    val maxHeight = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height / 2).toDp() }
    val inline = LocalNoticeFillsWidth.current
    Column(
        modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState())
            .padding(horizontal = if (inline) 16.dp else 12.dp, vertical = if (inline) 4.dp else 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (inline) 8.dp else 6.dp),
    ) {
        val entries = if (newestFirst) board.entries.asReversed() else board.entries
        for (entry in entries) key(entry) { entry.content() }
    }
}

/** A bottom sheet owns its own window. Anchor notices to the window top, outside the sheet. */
@Composable internal fun SheetNoticeHost() {
    val board = LocalNoticeBoard.current ?: return
    if (rememberNoticeHost(board).active) {
        val top = WindowInsets.safeDrawing.getTop(LocalDensity.current)
        val position = remember(top) { object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize,
                layoutDirection: LayoutDirection, popupContentSize: IntSize) =
                IntOffset((windowSize.width - popupContentSize.width) / 2, top)
        } }
        Popup(popupPositionProvider = position) { NoticeStack(board) }
    }
}

/** Keep workspace feedback beside the results so search and refresh remain reachable. */
@Composable internal fun InlineNotices(content: @Composable () -> Unit) {
    val board = remember { NoticeBoard() }
    CompositionLocalProvider(LocalNoticeBoard provides board, LocalNoticeFillsWidth provides true) {
        content()
        if (board.entries.isNotEmpty()) NoticeStack(board, Modifier.fillMaxWidth(), newestFirst = false)
    }
}

/** Identity denotes an occurrence. Progress and other content updates keep the original lifetime. */
@Composable internal fun FloatingNotice(
    identity: Any?, timeout: Long? = 6_000L, onDismiss: () -> Unit = {},
    showCountdown: Boolean = false,
    content: @Composable () -> Unit,
) {
    if (identity == null) return
    key(identity) {
        val board = LocalNoticeBoard.current
        var dismissed by rememberSaveable { mutableStateOf(false) }
        val latestDismiss by rememberUpdatedState(onDismiss)
        val latestContent by rememberUpdatedState(content)
        val latestTimeout by rememberUpdatedState(timeout)
        val latestCountdown by rememberUpdatedState(showCountdown)
        if (!dismissed) {
            val entry = remember { Notice {
                NoticeGesture(latestTimeout, latestCountdown, { dismissed = true; latestDismiss() }) { latestContent() }
            } }
            if (board != null) {
                DisposableEffect(board) {
                    board.entries.add(entry)
                    onDispose { board.entries.remove(entry) }
                }
            } else entry.content()
        }
    }
}

@Composable private fun NoticeGesture(
    timeout: Long?,
    showCountdown: Boolean,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    var width by remember { mutableIntStateOf(1) }
    var drag by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var direction by remember { mutableFloatStateOf(0f) }
    val visibility = remember { Animatable(0f) }
    val countdown = remember { Animatable(1f) }
    val density = LocalDensity.current
    val accessibility = LocalAccessibilityManager.current
    val finish by rememberUpdatedState(onDismiss)
    LaunchedEffect(leaving) {
        visibility.animateTo(if (leaving) 0f else 1f, tween(if (leaving) DismissMillis else NavigationMillis))
        if (leaving) finish()
    }
    LaunchedEffect(timeout, showCountdown, dragging, leaving, accessibility) {
        if (timeout != null && !dragging && !leaving) {
            val effective = accessibility?.calculateRecommendedTimeoutMillis(timeout, containsIcons = true,
                containsText = true, containsControls = true) ?: timeout
            if (showCountdown && effective > 0L) {
                countdown.snapTo(1f)
                countdown.animateTo(0f, tween(effective.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), easing = LinearEasing))
            } else {
                delay(effective)
            }
            leaving = true
        }
    }
    val colors = MaterialTheme.colorScheme
    val widthModifier = if (LocalNoticeFillsWidth.current) Modifier.fillMaxWidth() else Modifier.widthIn(max = 360.dp)
    Surface(
        modifier = widthModifier.onSizeChanged { width = it.width.coerceAtLeast(1) }
            .graphicsLayerWithOutsets(12.dp) {
                val progress = visibility.value
                alpha = progress * (1f - 0.35f * (abs(drag) / width).coerceAtMost(1f))
                translationX = drag + direction * (width - abs(drag)).coerceAtLeast(0f) * (1f - progress)
                translationY = if (direction == 0f) -14.dp.toPx() * (1f - progress) else 0f
            }
            .draggable(rememberDraggableState { drag += it }, Orientation.Horizontal, enabled = !leaving,
                onDragStarted = { dragging = true },
                onDragStopped = { velocity ->
                    if (abs(drag) >= minOf(width * 0.3f, with(density) { 64.dp.toPx() }) ||
                        abs(velocity) > with(density) { 900.dp.toPx() }) {
                        direction = (if (drag == 0f) velocity else drag).sign
                        leaving = true
                    } else {
                        Animatable(drag).animateTo(0f, tween(DismissMillis)) { drag = value }
                    }
                    dragging = false
                })
            .semantics { liveRegion = LiveRegionMode.Polite; dismiss { leaving = true; true } },
        shape = RoundedCornerShape(if (LocalNoticeFillsWidth.current) 14.dp else 18.dp),
        color = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = 5.dp,
    ) {
        if (showCountdown && timeout != null) {
            val columnWidth = if (LocalNoticeFillsWidth.current) Modifier.fillMaxWidth() else Modifier.width(IntrinsicSize.Max)
            Column(columnWidth) {
                content()
                val trackColor = colors.outlineVariant.copy(alpha = 0.55f)
                val barColor = colors.primary.copy(alpha = 0.78f)
                Canvas(Modifier.fillMaxWidth().height(2.5.dp)) {
                    drawRect(trackColor)
                    val filled = (size.width * countdown.value.coerceIn(0f, 1f)).roundToInt().toFloat()
                    if (filled > 0f) {
                        drawRoundRect(barColor, size = Size(filled, size.height), cornerRadius = CornerRadius(size.height / 2f))
                    }
                }
            }
        } else {
            content()
        }
    }
}

private val NoticePadding = 14.dp
private val NoticeBadgeSize = 30.dp
private val NoticeGap = 10.dp
internal val NoticeInlineInsets = (NoticePadding + NoticeGap) * 2 + NoticeBadgeSize

/** Floating and inline cards share their insets. Only the host decides the available width. */
@Composable internal fun NoticeLayout(
    accent: Color,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    inlineAction: (@Composable () -> Unit)? = null,
    actions: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val fullWidth = LocalNoticeFillsWidth.current
    val frame = if (fullWidth) modifier.fillMaxWidth() else modifier
    Column(frame.padding(horizontal = NoticePadding, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(NoticeGap), verticalAlignment = Alignment.CenterVertically) {
            // Keep the badge beside the heading even when a long message wraps.
            val maxOffset = with(LocalDensity.current) { 7.dp.roundToPx() }
            Box(
                Modifier.align(Alignment.Vertical { size, space -> minOf((space - size) / 2, maxOffset) })
                    .size(NoticeBadgeSize).background(accent.copy(alpha = .12f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) { icon() }
            Column(
                Modifier.weight(1f, fill = fullWidth),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                content = content,
            )
            inlineAction?.invoke()
        }
        if (actions != null) {
            FlowRow(
                Modifier.align(Alignment.End),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) { actions() }
        }
    }
}

@Composable internal fun NoticeLine(
    text: String,
    icon: ChromeIcon = ChromeIcon.INFO,
    error: Boolean = false,
    busy: Boolean = false,
    tone: NoticeTone = if (error) NoticeTone.ERROR else NoticeTone.INFO,
    detail: String = "",
    action: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val accent = noticeToneColor(tone)
    val stacked = LocalDensity.current.fontScale >= 1.5f
    NoticeLayout(
        accent = accent,
        icon = {
            if (busy) OperationSpinner(size = 16.dp, color = accent, indeterminateSemantics = true)
            else ChromeSymbol(icon, Modifier.size(16.dp), accent)
        },
        inlineAction = if (stacked) null else action,
        actions = if (stacked) action else null,
    ) {
        if (detail.isNotBlank()) {
            Text(text, style = SettingsType.paneTitle, color = colors.onSurface)
            Text(detail, style = SettingsType.detail, color = colors.onSurfaceVariant)
        } else {
            Text(text, style = SettingsType.row, color = colors.onSurface)
        }
    }
}

@Composable internal fun MessageNotice(
    text: String?,
    error: Boolean = false,
    tone: NoticeTone = if (error) NoticeTone.ERROR else NoticeTone.INFO,
    detail: String = "",
    icon: ChromeIcon? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    onDismiss: () -> Unit = {},
) {
    val resolvedIcon = icon ?: if (tone == NoticeTone.SUCCESS) ChromeIcon.CHECK else ChromeIcon.INFO
    val action: (@Composable () -> Unit)? = if (actionLabel != null && onAction != null) {
        {
            TextButton(onClick = { onAction(); onDismiss() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(actionLabel)
            }
        }
    } else null
    FloatingNotice(text?.takeIf { it.isNotBlank() }, onDismiss = onDismiss) {
        NoticeLine(text.orEmpty(), icon = resolvedIcon, tone = tone, detail = detail, action = action)
    }
}
