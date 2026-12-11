package io.github.r1x1.concertina

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlin.math.abs

/** Observe the first touch without taking it from the terminal. Claim the stream when the second finger lands. */
private fun Modifier.workspaceSwipe(onOpen: () -> Unit) = pointerInput(Unit) {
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
        while (true) {
            event = awaitPointerEvent(pass)
            val pair = event.changes
            if (pair.size != 2 || pair.any { it.id !in starts || it.isConsumed }) return@awaitEachGesture
            val deltas = pair.map { it.position - starts.getValue(it.id) }
            pair.forEach { it.consume() }
            fun movedRight(delta: Offset) = delta.x >= threshold && delta.x > abs(delta.y) * 1.5f
            if (deltas.all(::movedRight)) {
                onOpen()
                return@awaitEachGesture
            }
            if (pair.any { !it.pressed } || deltas.any { it.x <= -threshold || abs(it.y) >= threshold && abs(it.y) > it.x }) {
                return@awaitEachGesture
            }
        }
    }
}

@Composable internal fun WorkspaceDrawer(
    open: Boolean,
    gesturesEnabled: Boolean,
    onOpen: () -> Unit,
    sidebar: Boolean = false,
    onDismiss: () -> Unit = {},
    onReturn: () -> Unit = onDismiss,
    pane: @Composable ColumnScope.() -> Unit,
    workspace: @Composable () -> Unit,
) {
    val transition = updateTransition(open, label = "Workspace drawer")
    val progress = transition.animateFloat({ tween(NavigationMillis) }, label = "Drawer position") { if (it) 1f else 0f }
    // Keep the same window and width while closing, even after the return target has been cleared.
    var lastSidebar by remember { mutableStateOf(sidebar) }
    if (open) SideEffect { lastSidebar = sidebar }
    val modal = if (open) sidebar else lastSidebar
    val openWorkspace by rememberUpdatedState(onOpen)
    Box(Modifier.fillMaxSize().clipToBounds()) {
        if (!open || !transition.currentState || modal) {
            val gesture = if (!open && gesturesEnabled) Modifier.workspaceSwipe { openWorkspace() } else Modifier
            Column(Modifier.fillMaxSize().then(gesture), content = pane)
        }
        if (open || transition.currentState || transition.isRunning) {
            if (modal) {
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
                            workspace()
                        }
                    }
                }
            } else {
                DrawerPanel(progress, sidebar = false, onReturn = onReturn, content = workspace)
            }
        }
    }
}

@Composable private fun DrawerPanel(progress: State<Float>, sidebar: Boolean, onReturn: () -> Unit, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().drawBehind {
        drawRect(Color.Black.copy(alpha = 0.42f * progress.value))
    }) {
        val width = if (sidebar) (maxWidth - 48.dp).coerceIn(1.dp, 360.dp) else maxWidth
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
