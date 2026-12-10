package io.github.r1x1.concertina

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection

internal const val DismissMillis = 100
internal const val FeedbackMillis = 150
internal const val NavigationMillis = 180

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
