package io.github.r1x1.concertina

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection

internal const val DismissMillis = 100
internal const val FeedbackMillis = 150
internal const val NavigationMillis = 180

/** Animate the incoming surface without retaining a second focus or input target. */
@Composable internal fun Modifier.enterSurface(
    identity: Any, travel: Dp = 0.dp, duration: Int = FeedbackMillis,
): Modifier {
    val progress = remember(identity) { Animatable(0f) }
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    LaunchedEffect(progress) { progress.animateTo(1f, tween(duration)) }
    return graphicsLayer {
        alpha = progress.value
        translationX = direction * travel.toPx() * (1f - progress.value)
    }
}
