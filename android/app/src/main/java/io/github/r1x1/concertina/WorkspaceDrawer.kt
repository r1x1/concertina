package io.github.r1x1.concertina

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlin.math.abs

/** Observe the first touch without taking it from the terminal. Claim the stream when the second finger lands. */
private fun Modifier.workspaceSwipe(
    width: Float,
    onDrag: (Float) -> Unit,
    onFinish: (Boolean) -> Unit,
) = pointerInput(width) {
    val pass = PointerEventPass.Initial
    val threshold = 48.dp.toPx()
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false, pass = pass)
        if (first.type != PointerType.Touch) return@awaitEachGesture
        var event = awaitPointerEvent(pass)
        while (event.changes.size == 1) {
            val finger = event.changes.single()
            if (!finger.pressed || (finger.position - first.position).getDistance() > viewConfiguration.touchSlop) {
                return@awaitEachGesture
            }
            event = awaitPointerEvent(pass)
        }
        if (event.changes.size != 2 || event.changes.any { !it.pressed || it.type != PointerType.Touch }) return@awaitEachGesture
        val starts = event.changes.associate { it.id to it.position }
        event.changes.forEach { it.consume() }
        var dragging = false
        var open = false
        try {
            while (true) {
                event = awaitPointerEvent(pass)
                val pair = event.changes
                if (pair.size != 2 || pair.any { it.id !in starts || it.isConsumed }) break
                val deltas = pair.map { it.position - starts.getValue(it.id) }
                pair.forEach { it.consume() }
                if (!dragging) {
                    if (deltas.any { it.x <= -threshold || abs(it.y) >= threshold && abs(it.y) > it.x }) break
                    dragging = deltas.all { it.x > viewConfiguration.touchSlop && it.x > abs(it.y) * 1.5f }
                }
                if (dragging) {
                    val distance = (deltas[0].x + deltas[1].x) / 2f
                    onDrag((distance / width).coerceIn(0f, 1f))
                }
                if (pair.any { !it.pressed }) {
                    open = dragging && deltas.all { it.x >= threshold && it.x > abs(it.y) * 1.5f }
                    break
                }
            }
        } finally {
            if (dragging) onFinish(open)
        }
    }
}

private class SidebarPull {
    var released by mutableStateOf(false)
}

@Composable internal fun WorkspaceDrawer(
    open: Boolean,
    gesturesEnabled: Boolean,
    onOpen: () -> Unit,
    sidebar: Boolean = false,
    onDismiss: () -> Unit = {},
    onReturn: () -> Unit = onDismiss,
    pane: @Composable ColumnScope.() -> Unit,
    workspace: @Composable (sidebar: Boolean) -> Unit,
) {
    val progress = remember { mutableFloatStateOf(if (open) 1f else 0f) }
    var pull by remember { mutableStateOf<SidebarPull?>(null) }
    var lastSidebar by remember { mutableStateOf(sidebar) }
    if (open) SideEffect { lastSidebar = sidebar }
    val compact = if (open) sidebar else pull != null || lastSidebar
    val openWorkspace by rememberUpdatedState(onOpen)
    LaunchedEffect(open, pull, pull?.released) {
        val settlingPull = pull
        if (settlingPull?.released == false) return@LaunchedEffect
        val target = if (open) 1f else 0f
        if (progress.floatValue != target) {
            animate(progress.floatValue, target, animationSpec = tween(NavigationMillis)) { value, _ ->
                if (pull === settlingPull) progress.floatValue = value
            }
        }
        if (pull === settlingPull) pull = null
    }
    val visible by remember { derivedStateOf { progress.floatValue > 0f } }
    val fullyOpen by remember { derivedStateOf { progress.floatValue >= 1f } }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        if (!open || !fullyOpen || compact) {
            val width = with(LocalDensity.current) { sidebarWidth(maxWidth).toPx() }
            val gesture = if (!open && gesturesEnabled) Modifier.workspaceSwipe(width, onDrag = {
                if (pull?.released != false) pull = SidebarPull()
                progress.floatValue = it
            }, onFinish = { commit ->
                pull?.released = true
                if (commit) openWorkspace()
            }) else Modifier
            Column(Modifier.fillMaxSize().then(gesture), content = pane)
        }
        if (open || visible) {
            // Opening a dialog during the pull would interrupt the terminal window's touch stream.
            if (compact && (open || pull == null)) {
                Dialog(onDismissRequest = onDismiss, properties = DialogProperties(
                    usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
                )) {
                    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
                    val immersive = LocalImmersiveStatusBar.current
                    LaunchedEffect(window, immersive) {
                        window?.applyImmersiveStatusBar(immersive)
                        window?.setWindowAnimations(0)
                        window?.setDimAmount(0f)
                    }
                    DrawerPanel(progress, sidebar = true, onReturn = onReturn) {
                        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding().navigationBarsPadding()) {
                            workspace(true)
                        }
                    }
                }
            } else {
                DrawerPanel(progress, sidebar = compact, onReturn = onReturn) { workspace(compact) }
            }
        }
    }
}

private fun sidebarWidth(available: Dp) = (available - 48.dp).coerceIn(1.dp, 360.dp)

@Composable private fun DrawerPanel(progress: State<Float>, sidebar: Boolean, onReturn: () -> Unit, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().drawBehind {
        drawRect(Color.Black.copy(alpha = 0.42f * progress.value))
    }) {
        val width = if (sidebar) sidebarWidth(maxWidth) else maxWidth
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Absolute.Left) {
            Surface(Modifier.width(width).fillMaxHeight().graphicsLayer {
                translationX = (progress.value - 1f) * size.width
            }, color = MaterialTheme.colorScheme.background) { content() }
            if (sidebar) Spacer(Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = "Dismiss sidebar" }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
                    role = Role.Button, onClickLabel = "Dismiss sidebar", onClick = onReturn))
        }
    }
}
