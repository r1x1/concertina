package io.github.r1x1.concertina

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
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

@Composable internal fun WorkspaceDrawer(
    open: Boolean,
    gesturesEnabled: Boolean,
    onOpen: () -> Unit,
    sidebar: Boolean = false,
    onReturn: () -> Unit = {},
    pane: @Composable ColumnScope.(swipe: Modifier) -> Unit,
    workspace: @Composable (sidebar: Boolean) -> Unit,
) {
    val progress = remember { Animatable(if (open) 1f else 0f) }
    val scope = rememberCoroutineScope()
    val openWorkspace by rememberUpdatedState(onOpen)
    var lastSidebar by remember { mutableStateOf(sidebar) }
    if (open) SideEffect { lastSidebar = sidebar }
    val compact = if (open) sidebar else lastSidebar
    LaunchedEffect(open) {
        progress.animateTo(if (open) 1f else 0f, tween(NavigationMillis))
    }
    val visible by remember { derivedStateOf { progress.value > 0f } }
    val fullyOpen by remember { derivedStateOf { progress.value >= 1f } }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val sidebarWidth = (maxWidth - 48.dp).coerceIn(1.dp, 360.dp)
        if (!open || !fullyOpen || compact) {
            val width = with(LocalDensity.current) { sidebarWidth.toPx() }
            val input = if (open && compact) Modifier.clearAndSetSemantics {}
                .focusProperties { onEnter = { cancelFocusChange() } }.focusGroup() else Modifier
            val swipe = if (!open && gesturesEnabled) {
                Modifier.workspaceSwipe(width, onDrag = { fraction ->
                    lastSidebar = true
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.snapTo(fraction) }
                }, onFinish = { commit ->
                    if (commit) openWorkspace() else scope.launch { progress.animateTo(0f, tween(NavigationMillis)) }
                })
            } else Modifier
            Column(Modifier.fillMaxSize().then(input)) {
                pane(swipe)
            }
        }
        if (open || visible) {
            val panelWidth = if (compact) sidebarWidth else maxWidth
            Row(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = 0.42f * progress.value)) },
                horizontalArrangement = Arrangement.Absolute.Left) {
                Surface(Modifier.width(panelWidth).fillMaxHeight().graphicsLayer {
                    translationX = (progress.value - 1f) * size.width
                }, color = MaterialTheme.colorScheme.background) { workspace(compact) }
                if (compact) Spacer(Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = "Dismiss sidebar" }
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
                        role = Role.Button, onClickLabel = "Dismiss sidebar", onClick = onReturn))
            }
        }
    }
}

/** Keep the terminal sized above the toolbar while the overview can cover both. */
@Composable internal fun PaneBody(
    swipe: Modifier,
    terminal: @Composable BoxScope.() -> Unit,
    overview: @Composable () -> Unit,
    toolbar: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // Keep the workspace swipe off the toolbar so fingers can hold separate keys.
            Box(Modifier.fillMaxWidth().weight(1f).then(swipe), content = terminal)
            toolbar()
        }
        overview()
    }
}
