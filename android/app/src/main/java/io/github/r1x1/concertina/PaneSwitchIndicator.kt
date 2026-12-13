package io.github.r1x1.concertina

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private data class SwitchFrame(val target: SwipeNeighbor, val phase: PaneSwitchPhase, val direction: Int, val armed: Boolean)

@Composable internal fun BoxScope.PaneSwitchOverlay(
    target: SwipeNeighbor?,
    phase: PaneSwitchPhase,
    direction: Int,
    armed: Boolean,
    reveal: () -> Float,
    topInset: Dp = 0.dp,
) {
    var retained by remember { mutableStateOf<SwitchFrame?>(null) }
    var lastDirection by remember { mutableIntStateOf(0) }
    val currentReveal by rememberUpdatedState(reveal)
    val visible = remember { Animatable(0f) }
    val frame = target?.let { SwitchFrame(it, phase, if (phase == PaneSwitchPhase.DRAGGING) direction else 0, armed) }
    if (frame != null) SideEffect {
        retained = frame
        if (direction != 0) lastDirection = direction
    }
    LaunchedEffect(phase, frame != null) {
        when {
            frame == null -> {
                visible.animateTo(0f, tween(DismissMillis))
                retained = null
            }
            // A second swipe while the indicator is still visible keeps it up.
            phase == PaneSwitchPhase.DRAGGING && visible.value <= .5f ->
                snapshotFlow { currentReveal() }.collect { visible.snapTo(it) }
            else -> visible.animateTo(1f, tween(FeedbackMillis))
        }
    }
    val shown = frame ?: retained ?: return
    val showing by remember { derivedStateOf { visible.value > .001f } }
    if (!showing) return
    Box(Modifier.align(Alignment.TopCenter).padding(start = 12.dp, end = 12.dp, top = topInset + 12.dp)
        .graphicsLayerWithOutsets(12.dp) {
            alpha = visible.value
            translationY = -8.dp.toPx() * (1f - alpha)
            if (shown.target.crossesSession && shown.phase == PaneSwitchPhase.DRAGGING) {
                translationX = shown.direction * 48.dp.toPx() * (1f - alpha)
            }
        }) {
        PaneSwitchPill(shown.target, shown.phase, direction = if (shown.direction == 0) lastDirection else shown.direction,
            armed = shown.armed)
    }
}
