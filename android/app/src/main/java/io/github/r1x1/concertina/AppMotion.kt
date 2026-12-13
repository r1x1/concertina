package io.github.r1x1.concertina

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

internal const val DismissMillis = 100
internal const val FeedbackMillis = 150
internal const val NavigationMillis = 180

/** Animate only the new identity. Never keep the previous pane's actions or semantics alive. */
@Composable internal fun paneIdentityMotion(identity: Any, direction: Int = 0): Modifier {
    val previous = remember { mutableStateOf(identity) }
    val changed = remember(identity) { previous.value != identity }
    SideEffect { previous.value = identity }
    if (!changed) return Modifier
    val step = remember(identity) { direction }
    val progress = remember(identity) { Animatable(0f) }
    LaunchedEffect(progress) { progress.animateTo(1f, tween(FeedbackMillis)) }
    return Modifier.graphicsLayer {
        alpha = progress.value
        translationX = step * 10.dp.toPx() * (1f - progress.value)
    }
}

/** Give the fade layer room for the shadow while keeping the surface's layout size. */
internal fun Modifier.graphicsLayerWithOutsets(
    outset: Dp,
    block: GraphicsLayerScope.() -> Unit,
): Modifier = layout { measurable, constraints ->
    val outsetPx = outset.roundToPx()
    val extra = outsetPx * 2
    val layer = measurable.measure(constraints.offset(extra, extra))
    layout(layer.width - extra, layer.height - extra) {
        layer.place(-outsetPx, -outsetPx)
    }
}.graphicsLayer(block).padding(outset)

internal class NavigationMotion {
    var depth: Int? = null
}

/** Slide only the incoming surface when the user navigates deeper or back. */
@Composable internal fun Modifier.navigateSurface(
    depth: Int,
    motion: NavigationMotion = remember { NavigationMotion() },
): Modifier {
    val step = remember(depth, motion) { depth.compareTo(motion.depth ?: depth) }
    SideEffect { motion.depth = depth }
    if (step == 0) return this

    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -step else step
    val progress = remember(depth, motion) { Animatable(0f) }
    LaunchedEffect(progress) { progress.animateTo(1f, tween(NavigationMillis)) }
    return graphicsLayer { translationX = direction * 12.dp.toPx() * (1f - progress.value) }
}
