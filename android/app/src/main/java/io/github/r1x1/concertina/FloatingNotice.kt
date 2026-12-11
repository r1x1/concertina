package io.github.r1x1.concertina

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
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
import kotlin.math.sign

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

internal fun Modifier.floatingTransferPadding(inline: Boolean): Modifier =
    if (inline) this else padding(start = 12.dp, top = 8.dp, end = 8.dp, bottom = 8.dp)

// TextButton supplies its own label insets inside the full 48 dp action target.
internal fun Modifier.inlineTransferActions(inline: Boolean): Modifier =
    if (inline) padding(end = 2.dp) else this

/** Identity denotes an occurrence. Progress and other content updates keep the original lifetime. */
@Composable internal fun FloatingNotice(
    identity: Any?, timeout: Long? = 6_000L, onDismiss: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    if (identity == null) return
    key(identity) {
        val board = LocalNoticeBoard.current
        var dismissed by rememberSaveable { mutableStateOf(false) }
        val latestDismiss by rememberUpdatedState(onDismiss)
        val latestContent by rememberUpdatedState(content)
        val latestTimeout by rememberUpdatedState(timeout)
        if (!dismissed) {
            val entry = remember { Notice {
                NoticeGesture(latestTimeout, { dismissed = true; latestDismiss() }) { latestContent() }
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

@Composable private fun NoticeGesture(timeout: Long?, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    var width by remember { mutableIntStateOf(1) }
    var drag by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var direction by remember { mutableFloatStateOf(0f) }
    val visibility = remember { Animatable(0f) }
    val density = LocalDensity.current
    val accessibility = LocalAccessibilityManager.current
    val finish by rememberUpdatedState(onDismiss)
    LaunchedEffect(leaving) {
        visibility.animateTo(if (leaving) 0f else 1f, tween(if (leaving) DismissMillis else NavigationMillis))
        if (leaving) finish()
    }
    LaunchedEffect(timeout, dragging, leaving, accessibility) {
        if (timeout != null && !dragging && !leaving) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(timeout, containsIcons = true,
                containsText = true, containsControls = true) ?: timeout)
            leaving = true
        }
    }
    val colors = MaterialTheme.colorScheme
    val widthModifier = if (LocalNoticeFillsWidth.current) Modifier.fillMaxWidth() else Modifier.widthIn(max = 360.dp)
    Surface(
        modifier = widthModifier.onSizeChanged { width = it.width.coerceAtLeast(1) }
            .graphicsLayer {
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
        content = content,
    )
}

@Composable internal fun NoticeLine(
    text: String, icon: ChromeIcon = ChromeIcon.INFO, error: Boolean = false,
    busy: Boolean = false, action: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val accent = if (error) colors.error else colors.primary
    val message: @Composable RowScope.() -> Unit = {
        Box(Modifier.size(30.dp).background(accent.copy(alpha = .10f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center) {
            if (busy) OperationSpinner(size = 16.dp, color = accent, indeterminateSemantics = true)
            else ChromeSymbol(icon, Modifier.size(16.dp), accent)
        }
        Text(text, Modifier.weight(1f, fill = LocalNoticeFillsWidth.current), style = SettingsType.row, color = colors.onSurface)
    }
    val stacked = action != null && LocalDensity.current.fontScale >= 1.5f
    val frame = Modifier.width(IntrinsicSize.Max).heightIn(min = 46.dp)
        .padding(start = 9.dp, end = if (action == null) 16.dp else 6.dp, top = 4.dp, bottom = 4.dp)
    if (stacked) {
        Column(frame, horizontalAlignment = Alignment.End) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp), content = message)
            action?.invoke()
        }
    } else {
        Row(frame, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            message()
            action?.invoke()
        }
    }
}

@Composable internal fun MessageNotice(text: String?, error: Boolean = false, onDismiss: () -> Unit = {}) {
    FloatingNotice(text?.takeIf { it.isNotBlank() }, onDismiss = onDismiss) {
        NoticeLine(text.orEmpty(), error = error)
    }
}
