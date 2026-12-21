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
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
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

/** Leave single touches to the terminal. On the sidebar, claim them only for a left drag. */
private fun Modifier.workspaceSwipe(
    width: Float,
    closing: Boolean,
    onDrag: (Float) -> Unit,
    onFinish: (Boolean) -> Unit,
) = pointerInput(width, closing) {
    val pass = PointerEventPass.Initial
    val threshold = 48.dp.toPx()
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false, pass = pass)
        if (first.type != PointerType.Touch) return@awaitEachGesture
        var starts = mapOf(first.id to first.position)
        var dragging = false
        var commit = false
        try {
            while (true) {
                val fingers = awaitPointerEvent(pass).changes
                if (!dragging && starts.size == 1 && fingers.size == 2) {
                    if (fingers.any { !it.pressed || it.type != PointerType.Touch }) break
                    starts = fingers.associate { it.id to it.position }
                    fingers.forEach { it.consume() }
                    continue
                }
                if (fingers.size != starts.size || fingers.any { it.id !in starts || it.isConsumed }) break
                if (fingers.size == 1 && !closing) {
                    val finger = fingers.single()
                    if (!finger.pressed || (finger.position - first.position).getDistance() > slop) break
                    continue
                }
                val deltas = fingers.map {
                    val delta = it.position - starts.getValue(it.id)
                    if (closing) -delta else delta
                }
                if (!dragging) {
                    val limit = if (fingers.size == 1) slop else threshold
                    if (deltas.any { it.x <= -limit || abs(it.y) >= limit && abs(it.y) > it.x }) break
                    dragging = deltas.all { it.x > slop && it.x > abs(it.y) * 1.5f }
                }
                if (dragging || fingers.size == 2) fingers.forEach { it.consume() }
                if (dragging) {
                    val distance = (deltas.first().x + deltas.last().x) / 2f
                    val fraction = (distance / width).coerceIn(0f, 1f)
                    onDrag(if (closing) 1f - fraction else fraction)
                }
                if (fingers.any { !it.pressed }) {
                    commit = dragging && deltas.all { it.x >= threshold && it.x > abs(it.y) * 1.5f }
                    break
                }
            }
        } finally {
            if (dragging) onFinish(commit)
        }
    }
}

@Composable internal fun WorkspaceDrawer(
    open: Boolean,
    gesturesEnabled: Boolean,
    onOpen: () -> Unit,
    sidebar: Boolean = false,
    onReturn: () -> Unit = {},
    pinned: Boolean = false,
    pane: @Composable ColumnScope.(swipe: Modifier) -> Unit,
    workspace: @Composable (sidebar: Boolean) -> Unit,
) {
    if (pinned) {
        Row(Modifier.fillMaxSize()) {
            Surface(Modifier.width(PinnedWorkspaceWidth.dp).fillMaxHeight(), color = MaterialTheme.colorScheme.background) { workspace(true) }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
                if (open) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No terminal open", style = SettingsType.body, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else pane(Modifier)
            }
        }
        return
    }
    val progress = remember { Animatable(if (open) 1f else 0f) }
    val scope = rememberCoroutineScope()
    val openWorkspace by rememberUpdatedState(onOpen)
    val returnToPane by rememberUpdatedState(onReturn)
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
        val width = with(LocalDensity.current) { sidebarWidth.toPx() }
        fun swipe(closing: Boolean) = Modifier.workspaceSwipe(width, closing, onDrag = { fraction ->
            if (!closing) lastSidebar = true
            scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.snapTo(fraction) }
        }, onFinish = { commit ->
            when {
                !commit -> scope.launch { progress.animateTo(if (closing) 1f else 0f, tween(NavigationMillis)) }
                closing -> returnToPane()
                else -> openWorkspace()
            }
        })
        if (!open || !fullyOpen || compact) {
            val input = if (open && compact) Modifier.clearAndSetSemantics {}
                .focusProperties { onEnter = { cancelFocusChange() } }.focusGroup() else Modifier
            Column(Modifier.fillMaxSize().then(input)) {
                pane(if (!open && gesturesEnabled) swipe(closing = false) else Modifier)
            }
        }
        if (open || visible) {
            val panelWidth = if (compact) sidebarWidth else maxWidth
            val dismiss = if (open && compact) swipe(closing = true) else Modifier
            Row(Modifier.fillMaxSize().then(dismiss).drawBehind { drawRect(Color.Black.copy(alpha = 0.42f * progress.value)) },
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
    restoring: Boolean = false,
    terminal: @Composable BoxScope.() -> Unit,
    overview: @Composable () -> Unit,
    toolbar: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize().restoreShade(restoring)) {
        val input = if (restoring) Modifier.clearAndSetSemantics {}
            .focusProperties { onEnter = { cancelFocusChange() } }.focusGroup() else Modifier
        Column(Modifier.fillMaxSize().then(input)) {
            // Keep the workspace swipe off the toolbar so fingers can hold separate keys.
            Box(Modifier.fillMaxWidth().weight(1f).then(swipe), content = terminal)
            toolbar()
        }
        if (restoring) {
            Box(Modifier.matchParentSize().pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
            }.semantics { contentDescription = "Restoring terminal. Input paused" })
        } else overview()
    }
}
