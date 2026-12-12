package io.github.r1x1.concertina

import androidx.compose.animation.core.exponentialDecay
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class PreviewZoomTest {
    private class Frames: MonotonicFrameClock {
        var time=0L
        override suspend fun <R> withFrameNanos(onFrame: (Long)->R): R {
            time+=16_666_667L
            return onFrame(time)
        }
    }

    @Test fun pivotAndPanAreAppliedOnceAndTheEdgesHandOffToThePager()=runBlocking {
        val zoom=PreviewZoom(this,exponentialDecay(),400,800,1600,3200)
        assertFalse(zoom.canPan(Offset(12f,0f)))
        zoom.transform(Offset(100f,300f),Offset(15f,-12f),2f)
        assertEquals(115f,zoom.x,.001f)
        assertEquals(88f,zoom.y,.001f)
        zoom.transform(Offset.Zero,Offset(250f,600f),1f)
        assertEquals(200f,zoom.x,.001f)
        assertEquals(400f,zoom.y,.001f)
        assertFalse(zoom.canPan(Offset(10f,1f)))
        assertTrue(zoom.canPan(Offset(-10f,1f)))
        zoom.transform(Offset.Zero,Offset.Zero,.0001f)
        assertEquals(1f,zoom.scale,.001f)
        assertEquals(0f,zoom.x,.001f)
        assertEquals(0f,zoom.y,.001f)
    }

    @Test fun doubleTapFillsTheViewportAndFlingCanLeaveAnEdge()=runBlocking(Frames()) {
        val zoom=PreviewZoom(this,exponentialDecay(),400,800,4000,2000)
        zoom.toggle(Offset(0f,400f))
        coroutineContext.job.children.toList().joinAll()
        assertEquals(4f,zoom.scale,.001f)
        assertEquals(600f,zoom.x,.001f)
        zoom.fling(Velocity(-1200f,5000f))
        coroutineContext.job.children.toList().joinAll()
        assertTrue(zoom.x in 1f..590f)
        assertEquals(0f,zoom.y,.001f)
        zoom.toggle()
        coroutineContext.job.children.toList().joinAll()
        assertFalse(zoom.zoomed)
        assertEquals(0f,zoom.x,.001f)
        val small=PreviewZoom(this,exponentialDecay(),400,800,80,120)
        assertEquals(3f,small.limit,.001f)
        assertEquals(20f,zoom.limit,.001f)
    }

    @Test fun controlsCanHideWithoutLosingTheZoomedPageOrFocus()=runBlocking {
        val zoom=PreviewZoom(this,exponentialDecay(),400,600,600,1200)
        zoom.transform(Offset(200f,300f),Offset(-32f,100f),3f)
        zoom.resize(400,800)
        assertEquals(2.25f,zoom.scale,.001f)
        assertEquals(-32f,zoom.x,.001f)
        assertEquals(100f,zoom.y,.001f)
        zoom.resize(400,600)
        assertEquals(3f,zoom.scale,.001f)
        zoom.transform(Offset.Zero,Offset.Zero,.01f)
        zoom.resize(400,800)
        assertEquals(1f,zoom.scale,.001f)
        assertEquals(0f,zoom.y,.001f)
    }

    @Test fun revealingAResultPansOnlyWhenNeededAndKeepsTheZoom()=runBlocking(Frames()) {
        val zoom=PreviewZoom(this,exponentialDecay(),400,800,1600,3200)
        zoom.transform(Offset(200f,400f),Offset.Zero,3f)
        zoom.reveal(.51f,.52f)
        assertTrue(coroutineContext.job.children.none())
        zoom.reveal(.85f,.1f)
        coroutineContext.job.children.toList().joinAll()
        assertEquals(3f,zoom.scale,.001f)
        assertEquals(-400f,zoom.x,.001f)
        assertEquals(800f,zoom.y,.001f)
    }

    @Test fun releaseUsesDirectionAndDistanceAndReboundsOnACanceledDrag()=runBlocking(Frames()) {
        val zoom=PreviewZoom(this,exponentialDecay(),400,800,1000,2000)
        var closed=false
        zoom.pullBy(50f)
        zoom.settlePull(0f) {closed=true}
        coroutineContext.job.children.toList().joinAll()
        assertFalse(closed)
        assertEquals(0f,zoom.pull,.001f)
        assertFalse(PreviewZoom.shouldDismiss(210f,-1600f,800))
        assertFalse(PreviewZoom.shouldDismiss(5f,2200f,800))
        zoom.pullBy(-75f)
        zoom.settlePull(-1300f) {closed=true}
        coroutineContext.job.children.toList().joinAll()
        assertTrue(closed)
    }
}
