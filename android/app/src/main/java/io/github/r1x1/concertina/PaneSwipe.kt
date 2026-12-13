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
    val directory: String = "",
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
    val sessionStep: Int = 0,
) {
    val crossesBoundary: Boolean get() = crossesTab || crossesSession
}

internal data class SwipePickerSelection(val serial: Long, val target: SwipeNeighbor)

internal fun swipeLocation(tabs: List<SwipeTab>, paneId: String, session: SwipeSession?): SwipeNeighbor? {
    val tab = tabs.firstOrNull { candidate -> candidate.panes.any { it.id == paneId } } ?: return null
    val index = tab.panes.indexOfFirst { it.id == paneId }
    return SwipeNeighbor(tab.panes[index], tab, index, crossesTab = false, session = session)
}

internal fun swipePreviewFrame(
    frames: Map<String, TerminalScreen>,
    session: String,
    pane: String,
    activeSession: String,
    scopedOnly: Boolean = false,
): TerminalScreen? = (if (!scopedOnly && session == activeSession) frames[pane] else null)
    ?: frames[catalogThumbnailKey(session, pane)]

internal fun buildSwipeTabs(windows: List<WindowItem>, state: AppState): List<SwipeTab> {
    val populated = windows.mapIndexedNotNull { windowIndex, window ->
        val visible = window.visiblePanes()
        if (visible.isEmpty()) return@mapIndexedNotNull null
        val panes = visible.map { block ->
            val program = state.programs[block.id] ?: ProgramIdentity.Terminal
            val title = program.paneTitle(block.label, state.titles[block.id].orEmpty())
            SwipePane(block.id, title, program)
        }
        val label = ProgramIdentity.tabDisplayTitle(window.label, windowIndex + 1,
            panes.singleOrNull()?.title?.takeIf { window.blocks.size == 1 })
        Triple(window.id, label, panes)
    }
    val total = populated.size
    return populated.mapIndexed { idx, (id, label, panes) ->
        SwipeTab(id = id, label = label, index = idx, totalTabs = total, panes = panes)
    }
}

internal fun SwipeTab.focusIndex(remembered: String?): Int =
    panes.indexOfFirst { it.id == remembered }.coerceAtLeast(0)

/** One horizontal step always crosses a tab boundary, regardless of the active pane. */
internal fun resolveSwipeNeighbor(
    tabs: List<SwipeTab>,
    currentPaneId: String,
    step: Int,
    remembered: (String) -> String? = { null },
): SwipeNeighbor? {
    if (step == 0 || currentPaneId.isBlank()) return null
    val origin = tabs.indexOfFirst { tab -> tab.panes.any { it.id == currentPaneId } }
    if (origin < 0) return null
    val direction = step.compareTo(0)
    var index = origin + direction
    while (index in tabs.indices) {
        val tab = tabs[index]
        if (tab.panes.isNotEmpty()) {
            val focus = tab.focusIndex(remembered(tab.id))
            return SwipeNeighbor(tab.panes[focus], tab, focus, crossesTab = true)
        }
        index += direction
    }
    return null
}

internal fun paneSwipeStep(distance: Float, velocity: Float, threshold: Float, deliberate: Boolean = false): Int {
    val far = abs(distance) >= threshold
    val fast = !deliberate && abs(distance) >= threshold / 3 && distance * velocity > 0 && abs(velocity) >= threshold * 18
    return when {
        !far && !fast -> 0
        distance < 0 -> 1
        else -> -1
    }
}

/** A session switch must commit the destination the user actually saw arm. */
internal fun releasedSwipeNeighbor(
    presented: SwipeNeighbor?,
    presentedDirection: Int,
    armed: Boolean,
    resolved: SwipeNeighbor?,
    releaseDirection: Int,
): SwipeNeighbor? = when {
    presented?.crossesSession == true && presentedDirection == releaseDirection -> presented.takeIf { armed }
    resolved?.crossesSession == true -> null
    else -> resolved
}

/** Gentle pre-threshold resistance gives tab boundaries a tangible physical edge. */
internal fun tabSwipeVisualOffset(rawDistance: Float, width: Float, threshold: Float, resistance: Float = .78f): Float {
    if (width <= 0f || rawDistance == 0f) return 0f
    val mag = abs(rawDistance)
    val t = threshold.coerceAtLeast(1f)
    val eased = if (mag <= t) {
        mag * resistance
    } else {
        t * resistance + (mag - t)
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
    var originSession by mutableStateOf("")
        private set
    var originSessionLabel by mutableStateOf("")
        private set
    var originTab by mutableStateOf<SwipeTab?>(null)
        private set
    var neighbor by mutableStateOf("")
        private set
    var target by mutableStateOf<SwipeNeighbor?>(null)
        private set
    var crossesBoundary by mutableStateOf(false)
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

    /** Returns true when a boundary drag crosses into or out of the armed commit zone. */
    fun drag(
        block: String,
        sourceTab: SwipeTab?,
        adjacent: SwipeNeighbor,
        distance: Float,
        width: Int,
        threshold: Float,
        sourceSession: String = "",
        sourceSessionLabel: String = "",
    ): Boolean {
        settling?.cancel()
        origin = block
        originSession = sourceSession
        originSessionLabel = sourceSessionLabel
        originTab = sourceTab
        neighbor = adjacent.pane.id
        target = adjacent
        crossesBoundary = adjacent.crossesBoundary
        committing = false
        direction = if (distance < 0f) 1 else if (distance > 0f) -1 else 0
        departingFrame = null
        val prevArmed = armed
        val nextArmed = adjacent.crossesBoundary && abs(distance) >= threshold
        armed = nextArmed
        offset = if (adjacent.crossesBoundary) {
            tabSwipeVisualOffset(distance, width.toFloat(), threshold, if (adjacent.crossesSession) .50f else .78f)
        } else {
            distance.coerceIn(-width.toFloat(), width.toFloat())
        }
        return adjacent.crossesBoundary && prevArmed != nextArmed
    }

    fun cancel() {
        settling?.cancel()
        offset = 0f
        clearTarget()
    }

    private fun clearTarget() {
        origin = ""
        originSession = ""
        originSessionLabel = ""
        neighbor = ""
        originTab = null
        target = null
        crossesBoundary = false
        armed = false
        committing = false
        direction = 0
        departingFrame = null
    }

    fun settle(end: Float, frame: TerminalScreen? = null, durationMillis: Int = if (crossesBoundary) TabNavigationMillis else NavigationMillis) {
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
            clearTarget()
        }
    }
}
