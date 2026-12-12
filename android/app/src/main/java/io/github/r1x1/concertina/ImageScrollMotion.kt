package io.github.r1x1.concertina

import kotlin.math.abs

/**
 * Codex moves its own transcript by one line per wheel tick. Keep a small,
 * temporary visual lead while waiting for synchronized terminal output.
 * Only actual image movement acknowledges a wheel, not a status redraw.
 */
internal class ImageScrollMotion {
    var target: String?=null
        private set
    var queued=0
        private set
    private var sent=0
    private var fraction=0f
    val offset: Float get()=(sent+queued+fraction).coerceIn(-3f,3f)

    fun reset() {
        target=null
        sent=0
        queued=0
        fraction=0f
    }

    /** Send the first wheel immediately. Batch subsequent ticks until an
     * acknowledgement, a short deadline, a reversal or the finger lifts. */
    fun drag(key: String,lines: Int,remainder: Float,send: (Int)->Unit) {
        if(target!=key) reset()
        target=key
        fraction=remainder
        if(lines==0) return
        if(sent!=0 && (sent<0)!=(lines<0)) {
            flush(send)
            sent=0
        }
        queued+=lines
        if(sent==0 || abs(queued)>=16) flush(send)
    }

    fun flush(send: (Int)->Unit) {
        val lines=queued
        queued=0
        if(lines!=0) {
            sent+=lines
            send(lines)
        }
    }

    fun settle(send: (Int)->Unit) {
        fraction=0f
        flush(send)
        if(sent==0) reset()
    }

    fun update(previous: TerminalScreen,next: TerminalScreen,send: (Int)->Unit) {
        if(sent==0) return
        // A clipped top stays put while the lower edge moves, and vice versa.
        for(old in previous.images) {
            val new=next.images.singleOrNull {it.image.id==old.image.id && it.col==old.col && it.width==old.width} ?: continue
            val top=old.row-new.row
            val bottom=top+(old.height-new.height)/next.imageCellHeight
            if(top!=0 && bottom!=0 && top!=bottom) continue
            val moved=if(top!=0) top else bottom
            if(moved==0 || (moved<0)!=(sent<0)) continue
            sent=if(abs(moved)>=abs(sent)) 0 else sent-moved
            if(sent==0) flush(send)
            return
        }
    }

    companion object {
        const val BATCH_MS=64L
        const val TIMEOUT_MS=250L

        fun supports(frame: TerminalScreen): Boolean =
            frame.alternateScreen && frame.mouseTracking && frame.scroll.below==0L &&
            frame.images.size in 1..8 && frame.imageCellHeight>0 &&
            frame.images.all {it.layer==2 && it.offsetY==0 && it.height>0 && it.height%frame.imageCellHeight==0 &&
                it.row>=0 && it.row<=frame.rows-it.height/frame.imageCellHeight}

        // Keep the pinned prompt and controls below the images stationary.
        fun firstRow(frame: TerminalScreen)=if(frame.images.any {it.row==0}) 0 else 1
        fun endRow(frame: TerminalScreen)=frame.images.maxOf {it.row+it.height/frame.imageCellHeight}
    }
}
