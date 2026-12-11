package io.github.r1x1.concertina

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sin

internal const val TabNavigationMillis = 260

internal data class SwipePane(
    val id: String,
    val title: String,
    val program: ProgramIdentity,
)

internal data class SwipeTab(
    val id: String,
    val label: String,
    val index: Int,
    val totalTabs: Int,
    val panes: List<SwipePane>,
)

internal data class SwipeSession(
    val id: String,
    val label: String,
    val index: Int,
    val totalSessions: Int,
)

internal data class SwipeNeighbor(
    val pane: SwipePane,
    val tab: SwipeTab,
    val paneIndexInTab: Int,
    val crossesTab: Boolean,
    val session: SwipeSession? = null,
    val crossesSession: Boolean = false,
)

internal fun buildSwipeTabs(windows: List<WindowItem>, state: AppState): List<SwipeTab> {
    val populated = windows.mapIndexedNotNull { windowIndex, window ->
        val visible = window.visiblePanes()
        if (visible.isEmpty()) return@mapIndexedNotNull null
        val label = if (ProgramIdentity.genericTitle(window.label)) "Tab ${windowIndex + 1}" else window.label
        val panes = visible.map { block ->
            val program = state.programs[block.id] ?: ProgramIdentity.Terminal
            val title = program.paneTitle(block.label, state.titles[block.id].orEmpty())
            SwipePane(block.id, title, program)
        }
        Triple(window.id, label, panes)
    }
    val total = populated.size
    return populated.mapIndexed { idx, (id, label, panes) ->
        SwipeTab(id = id, label = label, index = idx, totalTabs = total, panes = panes)
    }
}

/**
 * Resolves linear horizontal swipe navigation across panes and tab boundaries (no cycling):
 * - Within a tab, moves to the adjacent pane (`crossesTab = false`).
 * - At the first/last pane of a tab, crosses into the previous tab's last pane
 *   or next tab's first pane (`crossesTab = true`) if an adjacent tab exists.
 * - Returns null past the first pane of the first tab or the last pane of the last tab.
 */
internal fun resolveSwipeNeighbor(
    tabs: List<SwipeTab>,
    currentPaneId: String,
    step: Int,
): SwipeNeighbor? {
    if (step == 0 || currentPaneId.isBlank()) return null
    val nonEmpty = tabs.filter { it.panes.isNotEmpty() }
    if (nonEmpty.isEmpty()) return null
    val tabIdx = nonEmpty.indexOfFirst { tab -> tab.panes.any { it.id == currentPaneId } }
    if (tabIdx < 0) return null
    val currentTab = nonEmpty[tabIdx]
    val paneIdx = currentTab.panes.indexOfFirst { it.id == currentPaneId }
    if (paneIdx < 0) return null

    val direction = if (step > 0) 1 else -1
    val nextPaneIdx = paneIdx + direction
    if (nextPaneIdx in currentTab.panes.indices) {
        return SwipeNeighbor(
            pane = currentTab.panes[nextPaneIdx],
            tab = currentTab,
            paneIndexInTab = nextPaneIdx,
            crossesTab = false,
        )
    }
    val targetTabIdx = tabIdx + direction
    if (targetTabIdx !in nonEmpty.indices) return null
    val targetTab = nonEmpty[targetTabIdx]
    val targetPaneIdx = if (direction > 0) 0 else targetTab.panes.lastIndex
    return SwipeNeighbor(
        pane = targetTab.panes[targetPaneIdx],
        tab = targetTab,
        paneIndexInTab = targetPaneIdx,
        crossesTab = true,
    )
}

internal fun paneSwipeStep(distance: Float, velocity: Float, threshold: Float): Int {
    val far = abs(distance) >= threshold
    val fast = abs(distance) >= threshold / 3 && distance * velocity > 0 && abs(velocity) >= threshold * 18
    return when {
        !far && !fast -> 0
        distance < 0 -> 1
        else -> -1
    }
}

/** Gentle pre-threshold resistance gives tab boundaries a tangible physical edge. */
internal fun tabSwipeVisualOffset(rawDistance: Float, width: Float, threshold: Float): Float {
    if (width <= 0f || rawDistance == 0f) return 0f
    val mag = abs(rawDistance)
    val t = threshold.coerceAtLeast(1f)
    val eased = if (mag <= t) {
        mag * 0.78f
    } else {
        t * 0.78f + (mag - t) * 1.0f
    }
    return (eased * sign(rawDistance)).coerceIn(-width, width)
}

/** Bell curve (0 at rest, 1 at midpoint, 0 on full landing) for seamless card Z-pullback. */
internal fun tabPullbackLift(offset: Float, width: Float): Float {
    if (width <= 0f) return 0f
    val progress = (abs(offset) / width).coerceIn(0f, 1f)
    return sin(PI * progress).toFloat().coerceIn(0f, 1f)
}

internal class PaneSwipe(private val scope: CoroutineScope) {
    var offset by mutableFloatStateOf(0f)
        private set
    var origin by mutableStateOf("")
        private set
    var originTab by mutableStateOf<SwipeTab?>(null)
        private set
    var neighbor by mutableStateOf("")
        private set
    var target by mutableStateOf<SwipeNeighbor?>(null)
        private set
    var crossesTab by mutableStateOf(false)
        private set
    var armed by mutableStateOf(false)
        private set
    var committing by mutableStateOf(false)
        private set
    var direction by mutableIntStateOf(0)
        private set
    var departingFrame by mutableStateOf<TerminalScreen?>(null)
        private set
    private var settling: Job? = null

    /** Returns true when a cross-tab drag crosses into or out of the armed commit zone. */
    fun drag(
        block: String,
        sourceTab: SwipeTab?,
        adjacent: SwipeNeighbor,
        distance: Float,
        width: Int,
        threshold: Float,
    ): Boolean {
        settling?.cancel()
        origin = block
        originTab = sourceTab
        neighbor = adjacent.pane.id
        target = adjacent
        crossesTab = adjacent.crossesTab
        committing = false
        direction = if (distance < 0f) 1 else if (distance > 0f) -1 else 0
        departingFrame = null
        val prevArmed = armed
        val nextArmed = adjacent.crossesTab && abs(distance) >= threshold
        armed = nextArmed
        offset = if (adjacent.crossesTab) {
            tabSwipeVisualOffset(distance, width.toFloat(), threshold)
        } else {
            distance.coerceIn(-width.toFloat(), width.toFloat())
        }
        return adjacent.crossesTab && prevArmed != nextArmed
    }

    fun cancel() {
        settling?.cancel()
        offset = 0f
        neighbor = ""
        originTab = null
        target = null
        crossesTab = false
        armed = false
        committing = false
        direction = 0
        departingFrame = null
    }

    fun settle(end: Float, frame: TerminalScreen? = null, durationMillis: Int = if (crossesTab) TabNavigationMillis else NavigationMillis) {
        settling?.cancel()
        departingFrame = frame
        committing = end != 0f
        if (end == 0f) armed = false
        settling = scope.launch {
            animate(
                initialValue = offset,
                targetValue = end,
                animationSpec = tween(durationMillis, easing = FastOutSlowInEasing),
            ) { value, _ -> offset = value }
            offset = 0f
            neighbor = ""
            originTab = null
            target = null
            crossesTab = false
            armed = false
            committing = false
            direction = 0
            departingFrame = null
        }
    }
}
