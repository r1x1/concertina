package io.github.r1x1.concertina

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.abs

private val ReorderHandleSize = 48.dp
private val ReorderRowShape = RoundedCornerShape(10.dp)

internal class ReorderDrag(val list: LazyListState, private val stopAtGroupEdge: Boolean = false) {
    var id by mutableStateOf<String?>(null)
        private set
    private var original = emptyList<String>()
    private var order by mutableStateOf(emptyList<String>())
    private var top by mutableFloatStateOf(0f)
    private var pointer by mutableFloatStateOf(0f)
    private var itemSize = 0
    private var moved by mutableStateOf(false)

    fun displayOrder(ids: List<String>) = if (id != null && ids == original) order else ids

    fun start(ids: List<String>, y: Float): Boolean {
        val layout = list.layoutInfo
        val position = y + layout.viewportStartOffset
        val item = layout.visibleItemsInfo.firstOrNull { position >= it.offset && position < it.offset + it.size }
            ?: return false
        val key = item.key as? String ?: return false
        if (key !in ids) return false
        original = ids
        order = ids
        top = item.offset.toFloat()
        pointer = position
        itemSize = item.size
        id = key
        return true
    }

    fun move(delta: Float) {
        top += delta
        pointer += delta
        moved = true
        cross(delta)
    }

    fun cross(direction: Float) {
        val dragged = id ?: return
        val from = order.indexOf(dragged)
        val center = top + itemSize / 2f
        var target = from
        for (item in list.layoutInfo.visibleItemsInfo) {
            val index = order.indexOf(item.key)
            if (index < 0) continue
            val itemCenter = item.offset + item.size / 2f
            if (direction > 0f && index > target && center >= itemCenter ||
                direction < 0f && index < target && center <= itemCenter) {
                target = index
            }
        }
        if (target == from) return
        val next = order.toMutableList().apply { add(target, removeAt(from)) }
        val first = list.firstVisibleItemIndex
        val firstKey = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }?.key
        val firstSibling = order.indexOf(firstKey)
        if (firstSibling >= 0 && order[firstSibling] != next[firstSibling]) {
            // Keep the viewport in place when its first row changes position.
            list.requestScrollToItem(first, list.firstVisibleItemScrollOffset)
        }
        order = next
    }

    fun translation(key: String): Float {
        if (key != id || !moved) return 0f
        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return 0f
        return top - item.offset
    }

    fun edgeScrollFraction(edgeSize: Float): Float {
        if (!moved) return 0f
        val layout = list.layoutInfo
        val edge = minOf(edgeSize, (layout.viewportEndOffset - layout.viewportStartOffset) / 2f)
        if (edge <= 0f) return 0f
        val fromTop = pointer - layout.viewportStartOffset
        val fromBottom = layout.viewportEndOffset - pointer
        if (stopAtGroupEdge) {
            val first = layout.visibleItemsInfo.firstOrNull { it.key == order.firstOrNull() }
            val last = layout.visibleItemsInfo.firstOrNull { it.key == order.lastOrNull() }
            if (fromTop < edge && first != null && first.offset >= layout.viewportStartOffset) return 0f
            if (fromBottom < edge && last != null && last.offset + last.size <= layout.viewportEndOffset) return 0f
        }
        return when {
            fromTop < edge -> -(1f - fromTop / edge).coerceAtMost(1f)
            fromBottom < edge -> (1f - fromBottom / edge).coerceAtMost(1f)
            else -> 0f
        }
    }

    fun finish(onDrop: (String, String?) -> Unit) {
        val dragged = id ?: return
        if (order != original) onDrop(dragged, order.getOrNull(order.indexOf(dragged) + 1))
    }

    fun cancel() {
        id = null
        moved = false
        original = emptyList()
        order = emptyList()
    }
}

@Composable internal fun Modifier.reorderGestures(
    ids: List<String>,
    drag: ReorderDrag,
    handleOnly: Boolean = false,
    handleAtEnd: Boolean = false,
    onHandleTap: ((String) -> Unit)? = null,
    onDrop: (String, String?) -> Unit,
): Modifier {
    val density = LocalDensity.current
    val handleWidth = with(density) { ReorderHandleSize.roundToPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val haptics = LocalHapticFeedback.current
    val drop by rememberUpdatedState(onDrop)
    val tap by rememberUpdatedState(onHandleTap)
    val edgeSize = with(density) { 48.dp.toPx() }
    val maxScrollPerSecond = with(density) { 960.dp.toPx() }
    val edgeDirection by remember(drag, edgeSize) {
        derivedStateOf { drag.edgeScrollFraction(edgeSize).compareTo(0f) }
    }
    LaunchedEffect(drag.id, edgeDirection, edgeSize, maxScrollPerSecond) {
        if (drag.id == null || edgeDirection == 0) return@LaunchedEffect
        var lastFrame = withFrameNanos { it }
        while (drag.id != null) {
            val frame = withFrameNanos { it }
            val seconds = (frame - lastFrame).coerceAtMost(32_000_000L) / 1_000_000_000f
            lastFrame = frame
            val fraction = drag.edgeScrollFraction(edgeSize)
            if (fraction.compareTo(0f) != edgeDirection) break
            val scrolled = drag.list.scrollBy(fraction * maxScrollPerSecond * seconds)
            if (scrolled == 0f) break
            drag.cross(scrolled)
        }
    }
    if (ids.size < 2) return this
    return pointerInput(ids, drag, handleWidth, rtl, haptics, handleOnly, handleAtEnd) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val fromStart = if (rtl) size.width - down.position.x else down.position.x
            val fromHandleEdge = if (handleAtEnd) size.width - fromStart else fromStart
            val onHandle = fromHandleEdge >= 0f && fromHandleEdge < handleWidth
            if (handleOnly && !onHandle) return@awaitEachGesture
            val start = if (onHandle) {
                down
            } else {
                // A clickable row can consume the initial down before the long-press check.
                awaitPointerEvent(PointerEventPass.Main)
                awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
            }
            if (!drag.start(ids, start.position.y)) return@awaitEachGesture

            start.consume()
            var pickedUp = !onHandle
            var pending = 0f
            if (pickedUp) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == start.id } ?: break
                    if (change.isConsumed || event.changes.any { it.id != start.id && it.pressed }) break
                    change.consume()
                    pending += change.position.y - change.previousPosition.y
                    if (!pickedUp && abs(pending) >= viewConfiguration.touchSlop) {
                        pickedUp = true
                        haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                    }
                    if (pickedUp && pending != 0f) {
                        drag.move(pending)
                        pending = 0f
                    }
                    if (!change.pressed) {
                        if (onHandle && !pickedUp) drag.id?.let { tap?.invoke(it) }
                        else drag.finish(drop)
                        break
                    }
                }
            } finally {
                drag.cancel()
            }
        }
    }
}

internal fun LazyItemScope.reorderItem(drag: ReorderDrag, id: String): Modifier =
    if (drag.id == id) Modifier.zIndex(1f).graphicsLayer {
        translationY = drag.translation(id)
        shadowElevation = 3.dp.toPx()
        shape = ReorderRowShape
        clip = true
    }
    else Modifier.animateItem(fadeInSpec = null, placementSpec = tween(FeedbackMillis), fadeOutSpec = null)

@Composable internal fun ReorderHandle(id: String, color: Color, enabled: Boolean = true, modifier: Modifier = Modifier) {
    Box(modifier.size(ReorderHandleSize).testTag("Reorder handle $id"), contentAlignment = Alignment.Center) {
        if (enabled) ChromeSymbol(ChromeIcon.MOVE, Modifier.size(20.dp), color)
    }
}
