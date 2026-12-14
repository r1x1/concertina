package io.github.r1x1.concertina

import kotlin.math.abs

/** One-finger horizontal navigation, kept distinct from taps and vertical drags. */
class PaneGesture(private val tapSlop: Float, private val swipeDistance: Float) {
    enum class Result { TAP, PREVIOUS, NEXT, NONE }
    private var x = 0f
    private var y = 0f
    var moved = false
        private set
    var dragging = false
        private set
    var scrolling = false
        private set
    private var cancelled = true

    fun begin(x: Float, y: Float) {
        this.x = x; this.y = y; moved = false; cancelled = false
        dragging = false
        scrolling = false
    }
    fun move(x: Float, y: Float) {
        val dx = abs(x - this.x); val dy = abs(y - this.y)
        if (cancelled || scrolling || dragging || (dx <= tapSlop && dy <= tapSlop)) return
        moved = true
        // A thumb can arc upward before a horizontal pull. Start straight scrolls
        // immediately, but give a diagonal start room to establish its direction.
        scrolling = dy > dx * 3f || (dy >= swipeDistance && dy > dx)
        dragging = horizontalAt(x, y)
    }

    fun horizontalAt(x: Float, y: Float): Boolean =
        !cancelled && !scrolling && abs(x - this.x) > abs(y - this.y) * 1.5f

    fun cancel() { cancelled = true; dragging = false; scrolling = false }
    fun finish(x: Float, y: Float): Result {
        move(x, y)
        val dx = x - this.x
        val result = when {
            cancelled || scrolling -> Result.NONE
            !moved -> Result.TAP
            abs(dx) >= swipeDistance && horizontalAt(x, y) -> if (dx < 0) Result.NEXT else Result.PREVIOUS
            else -> Result.NONE
        }
        cancel()
        return result
    }
}
