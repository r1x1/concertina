package io.github.r1x1.concertina

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

internal data class TerminalLocation(val session: String, val tab: String?, val block: String, val order: List<String>)

internal enum class TerminalMove(val millis: Int) {
    TAB(NavigationMillis), OPEN(TabNavigationMillis), CLOSE(TabNavigationMillis), SESSION(SessionNavigationMillis),
}

internal data class TerminalChange(val move: TerminalMove, val direction: Int)

internal fun terminalChange(from: TerminalLocation?, to: TerminalLocation): TerminalChange? {
    if (from == null || to.session.isBlank()) return null
    if (from.session != to.session) return TerminalChange(TerminalMove.SESSION, 0)
    if (from.tab == to.tab || from.tab == null || to.tab == null) return null
    val oldIndex = from.order.indexOf(from.tab)
    val nextIndex = from.order.indexOf(to.tab)
    return when {
        from.tab !in to.order -> TerminalChange(TerminalMove.CLOSE, if (nextIndex < oldIndex) -1 else 1)
        nextIndex < 0 -> TerminalChange(TerminalMove.OPEN, 1)
        else -> TerminalChange(TerminalMove.TAB, nextIndex.compareTo(oldIndex))
    }
}

internal class TerminalTransition(val change: TerminalChange, frame: TerminalScreen?) {
    val progress = Animatable(0f)
    var departing by mutableStateOf(frame)
    var finished by mutableStateOf(false)
}

private class TerminalHistory {
    var location: TerminalLocation? = null
    var transition: TerminalTransition? = null
}

/** Keep the last selection above the drawer, which can unmount the terminal while searching. */
@Composable internal fun rememberTerminalTransition(
    location: TerminalLocation,
    epoch: Long,
    gesture: PaneSwipe,
    enabled: Boolean,
    openingServer: Boolean,
    outgoing: (String) -> TerminalScreen?,
): TerminalTransition? {
    val history = remember(epoch) { TerminalHistory() }
    val transition = remember(history, location.session, location.tab) {
        val old = history.location
        val change = terminalChange(old, location)
        when {
            !enabled || gesture.committing -> null
            old == null && openingServer -> TerminalTransition(TerminalChange(TerminalMove.SESSION, 0), null)
            change != null -> {
                val frame = if (change.move == TerminalMove.CLOSE || change.move == TerminalMove.OPEN)
                    old?.let { outgoing(it.block) } else null
                TerminalTransition(change, frame)
            }
            // A session can be acknowledged before its windows arrive.
            old?.session == location.session && old.tab == null -> history.transition
            else -> null
        }
    }
    SideEffect {
        if (location.session.isNotBlank() && (location.tab != null || history.location?.session != location.session)) {
            history.location = location
        }
        history.transition = transition
    }
    LaunchedEffect(transition) {
        if (transition != null) {
            transition.progress.animateTo(1f, tween(transition.change.move.millis, easing = FastOutSlowInEasing))
            transition.departing = null
            transition.finished = true
        }
    }
    return transition?.takeUnless { it.finished || gesture.target != null }
}

internal fun TerminalTransition.enter(header: Boolean = false): Modifier = Modifier.graphicsLayer {
    val amount = 1f - progress.value
    val step = change.direction
    when (change.move) {
        TerminalMove.SESSION -> {
            scaleX = 1f - amount * (if (header) .06f else .12f)
            scaleY = scaleX
            if (!header) {
                shape = RoundedCornerShape((amount * 24f).dp)
                clip = true
            }
            alpha = 1f - amount
        }
        TerminalMove.OPEN, TerminalMove.CLOSE, TerminalMove.TAB -> {
            val distance = when {
                header -> 24.dp.toPx()
                change.move == TerminalMove.OPEN -> size.width
                else -> size.width * .14f
            }
            translationX = step * distance * amount
            alpha = 1f - amount * (if (header || change.move == TerminalMove.TAB) .75f else .25f)
        }
    }
}

@Composable internal fun DepartingTerminal(transition: TerminalTransition, fontSize: Float) {
    val frame = transition.departing ?: return
    Box(Modifier.fillMaxSize().graphicsLayer {
        val progress = transition.progress.value
        val closing = transition.change.move == TerminalMove.CLOSE
        translationX = -transition.change.direction * size.width * progress * (if (closing) 1f else .14f)
        alpha = 1f - progress * (if (closing) .25f else .65f)
    }) {
        FocusedPanePreview(frame, fontSize, hiddenCursorInput = false)
    }
}
