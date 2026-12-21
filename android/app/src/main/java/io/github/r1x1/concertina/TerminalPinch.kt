package io.github.r1x1.concertina

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/** A pinch changes the gap between two fingers more than it moves them. The Workspace swipe does the opposite. */
internal fun isPinch(startSpan: Float, span: Float, travel: Float, slop: Float): Boolean {
    val change = abs(span - startSpan)
    return change > slop * 2f && change > travel * 1.5f
}

internal fun pinchedFontSize(size: Float, startSpan: Float, span: Float): Float =
    ((size * span / startSpan.coerceAtLeast(1f)) / TerminalFontSizeStep).roundToInt()
        .times(TerminalFontSizeStep).coerceIn(TerminalFontSizes)

/** Place this outside the Workspace swipe, so a pinch is claimed before the swipe sees it. */
@Composable internal fun Modifier.terminalPinch(size: Float, onSize: (Float) -> Unit, onPinching: (Boolean) -> Unit): Modifier {
    val currentSize by rememberUpdatedState(size)
    val changeSize by rememberUpdatedState(onSize)
    val pinchingChanged by rememberUpdatedState(onPinching)
    return pointerInput(Unit) {
        val pass = PointerEventPass.Initial
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            if (awaitFirstDown(requireUnconsumed = false, pass = pass).type != PointerType.Touch) return@awaitEachGesture
            var starts = emptyMap<PointerId, Offset>()
            var pinching = false
            var base = 0f
            var baseSpan = 0f
            try {
                while (true) {
                    val changes = awaitPointerEvent(pass).changes
                    val fingers = changes.filter { it.pressed }
                    if (fingers.isEmpty()) {
                        if (pinching) changes.forEach { it.consume() }
                        break
                    }
                    if (starts.isEmpty()) {
                        if (fingers.size == 1) continue
                        if (fingers.size != 2 || fingers.any { it.type != PointerType.Touch }) break
                        starts = fingers.associate { it.id to it.position }
                        continue
                    }
                    if (pinching) changes.forEach { it.consume() }
                    if (fingers.size != 2 || fingers.any { it.id !in starts }) {
                        // Hold on to the rest of a pinch, so the finger that lifts last can't tap or scroll.
                        if (pinching) continue else break
                    }
                    val (a, b) = fingers
                    val span = (a.position - b.position).getDistance()
                    if (!pinching) {
                        val from = starts.getValue(a.id)
                        val to = starts.getValue(b.id)
                        val travel = ((a.position + b.position) / 2f - (from + to) / 2f).getDistance()
                        if (isPinch((from - to).getDistance(), span, travel, slop)) {
                            pinching = true
                            base = currentSize
                            baseSpan = span
                            pinchingChanged(true)
                            changes.forEach { it.consume() }
                        } else if (travel > slop * 1.5f) break
                    } else changeSize(pinchedFontSize(base, baseSpan, span))
                }
            } finally {
                if (pinching) pinchingChanged(false)
            }
        }
    }
}

@Composable internal fun FontSizeLabel(size: Float, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val label = if (size % 1f == 0f) size.toInt().toString() else size.toString()
    Surface(modifier, shape = RoundedCornerShape(12.dp), color = colors.inverseSurface, contentColor = colors.inverseOnSurface) {
        Text(label, Modifier.padding(horizontal = 18.dp, vertical = 10.dp)
            .semantics { contentDescription = "Text size $label"; liveRegion = LiveRegionMode.Polite }, style = SettingsType.title)
    }
}
