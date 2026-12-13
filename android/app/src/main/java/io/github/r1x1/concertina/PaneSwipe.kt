package io.github.r1x1.concertina

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val TabNavigationMillis = 210
internal const val SessionNavigationMillis = 320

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
    val fling = abs(velocity) >= threshold * 18
    // A decisive flick back toward the origin cancels even after crossing the threshold.
    if (fling && distance * velocity < 0) return 0
    val fast = !deliberate && fling && abs(distance) >= threshold / 3 && distance * velocity > 0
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

/** Tabs track the finger. A session edge resists until the deliberate pull threshold. */
internal fun swipeOffset(distance: Float, width: Float, threshold: Float, session: Boolean): Float {
    if (width <= 0f) return 0f
    val resistance = if (session) minOf(abs(distance), threshold) * .5f else 0f
    return (distance - sign(distance) * resistance).coerceIn(-width, width)
}

internal fun edgePull(distance: Float, limit: Float): Float =
    if (limit <= 0f) 0f else limit * distance / (abs(distance) + 4f * limit)

// Pull back early enough to see the session boundary before releasing.
internal fun sessionLift(progress: Float): Float =
    sin(PI * sqrt(progress.coerceIn(0f, 1f))).toFloat().coerceIn(0f, 1f)

internal data class SwipeLanding(val millis: Int, val slope: Float)

internal fun swipeLanding(remaining: Float, width: Float, velocity: Float, session: Boolean, returning: Boolean): SwipeLanding {
    if (width <= 0f || abs(remaining) < 1f) return SwipeLanding(0, 0f)
    val base = when {
        returning -> NavigationMillis
        session -> SessionNavigationMillis
        else -> TabNavigationMillis
    }
    val fraction = (abs(remaining) / width).coerceAtMost(1f)
    val travel = base * (.35f + .65f * sqrt(fraction))
    val speed = (velocity * sign(remaining)).coerceAtLeast(0f)
    val millis = if (speed > 0f) minOf(travel, 2000f * abs(remaining) / speed) else travel
    val duration = millis.roundToInt().coerceAtLeast(if (session && !returning) 150 else 80)
    // The first Bézier tangent preserves release velocity without overshooting the page.
    return SwipeLanding(duration, (speed * duration / (1000f * abs(remaining))).coerceIn(0f, 3f))
}

internal class PaneSwipe(private val scope: CoroutineScope) {
    var offset by mutableFloatStateOf(0f)
        private set
    var origin by mutableStateOf("")
        private set
    var originSession by mutableStateOf("")
        private set
    var width by mutableIntStateOf(0)
        private set
    val progress get() = if (width > 0) (abs(offset) / width).coerceIn(0f, 1f) else 0f
    var originTab by mutableStateOf<SwipeTab?>(null)
        private set
    var neighbor by mutableStateOf("")
        private set
    var target by mutableStateOf<SwipeNeighbor?>(null)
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

    /** Returns true once per pull across the commit threshold. */
    fun drag(
        block: String,
        sourceTab: SwipeTab?,
        adjacent: SwipeNeighbor,
        distance: Float,
        width: Int,
        threshold: Float,
        sourceSession: String = "",
    ): Boolean {
        settling?.cancel()
        val wasArmed = armed && !committing && target == adjacent
        origin = block
        originSession = sourceSession
        this.width = width
        originTab = sourceTab
        neighbor = adjacent.pane.id
        target = adjacent
        committing = false
        direction = if (distance < 0f) 1 else if (distance > 0f) -1 else 0
        departingFrame = null
        armed = abs(distance) >= threshold
        offset = swipeOffset(distance, width.toFloat(), threshold, adjacent.crossesSession)
        return armed && !wasArmed
    }

    fun pullEdge(distance: Float, width: Int, limit: Float) {
        cancel()
        this.width = width
        offset = edgePull(distance, limit)
    }

    fun cancel() {
        settling?.cancel()
        offset = 0f
        clearTarget()
    }

    private fun clearTarget() {
        origin = ""
        originSession = ""
        neighbor = ""
        originTab = null
        target = null
        armed = false
        committing = false
        direction = 0
        departingFrame = null
    }

    fun settle(end: Float, frame: TerminalScreen? = null, velocity: Float = 0f) {
        settling?.cancel()
        departingFrame = frame
        committing = end != 0f
        if (!committing) armed = false
        val landing = swipeLanding(end - offset, width.toFloat(), velocity, target?.crossesSession == true, !committing)
        settling = scope.launch {
            animate(
                initialValue = offset,
                targetValue = end,
                animationSpec = tween(landing.millis, easing = CubicBezierEasing(.23f, .23f * landing.slope, .32f, 1f)),
            ) { value, _ -> offset = value }
            offset = 0f
            clearTarget()
        }
    }
}
