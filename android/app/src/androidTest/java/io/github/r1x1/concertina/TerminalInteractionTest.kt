package io.github.r1x1.concertina

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.view.MotionEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TerminalInteractionTest {
    @Test fun verticalHistoryDragDoesNotSwitchPaneOrType() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        var lines=0;var paneDrag=false;var typed=false
        instrumentation.runOnMainSync {
            val view=TerminalView(instrumentation.targetContext).apply {
                screen=TerminalScreen(20,10,null,null,-1,0,emptyList(),TerminalScroll(100,90,10))
                onScroll={lines+=it};onPaneDrag={_,active->if(active) paneDrag=true};onInput={typed=true}
            }
            fun event(action: Int,x: Float,y: Float,time: Long) {
                val e=MotionEvent.obtain(0,time,action,x,y,0);view.onTouchEvent(e);e.recycle()
            }
            event(MotionEvent.ACTION_DOWN,50f,50f,0)
            event(MotionEvent.ACTION_MOVE,50f,250f,100)
            event(MotionEvent.ACTION_UP,50f,250f,200)
        }
        assertTrue(lines<0);assertFalse(paneDrag);assertFalse(typed)
    }
    @Test fun fullScreenAppDragRoutesWheelWithoutActivationOrTyping() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        var wheels=0;var activated=false;var typed=false;var local=0
        instrumentation.runOnMainSync {
            val view=TerminalView(instrumentation.targetContext).apply {
                screen=TerminalScreen(80,24,null,null,-1,0,emptyList(),TerminalScroll(24,0,24),inputFlags=3)
                onWheel={lines,_,_,_,_->wheels+=lines};onActivate={activated=true};onInput={typed=true};onScroll={local+=it}
            }
            fun event(action: Int,y: Float,time: Long) {val e=MotionEvent.obtain(0,time,action,50f,y,0);view.onTouchEvent(e);e.recycle()}
            event(MotionEvent.ACTION_DOWN,50f,0);event(MotionEvent.ACTION_MOVE,250f,100);event(MotionEvent.ACTION_UP,250f,200)
        }
        assertTrue(wheels<0);assertEquals(0,local);assertFalse(activated);assertFalse(typed)
    }
    @Test fun onlyATapRequestsActivation() {
        val instrumentation=InstrumentationRegistry.getInstrumentation();var activations=0;var panes=0
        instrumentation.runOnMainSync {
            val view=TerminalView(instrumentation.targetContext).apply {onActivate={activations++};onPaneDragEnd={_,_->panes++}}
            fun event(action: Int,x: Float,time: Long) {val e=MotionEvent.obtain(0,time,action,x,50f,0);view.onTouchEvent(e);e.recycle()}
            event(MotionEvent.ACTION_DOWN,50f,0);event(MotionEvent.ACTION_UP,50f,20)
            event(MotionEvent.ACTION_DOWN,50f,100);event(MotionEvent.ACTION_MOVE,350f,200);event(MotionEvent.ACTION_UP,350f,300)
        }
        assertEquals(1,activations);assertEquals(1,panes)
    }
    @Test fun selectingTextDoesNotAcquireControlAndKeepsItsOriginalFrame() {
        val instrumentation=InstrumentationRegistry.getInstrumentation();var activations=0
        instrumentation.runOnMainSync {
            val frame=TerminalScreen(4,1,null,null,-1,0,listOf(TerminalCell(0,0,"h",-1,0,0,1),TerminalCell(1,0,"i",-1,0,0,1)))
            val view=TerminalView(instrumentation.targetContext).apply {screen=frame;onActivate={activations++}}
            view.layout(0,0,400,200)
            assertTrue(view.performLongClick());assertEquals("hi",view.selectedText)
            view.screen=frame.copy(cells=listOf(TerminalCell(0,0,"x",-1,0,0,1)),lines=listOf(listOf(TerminalCell(0,0,"x",-1,0,0,1))))
            assertEquals("hi",view.selectedText);assertEquals(0,activations)
            view.interactive=false;assertNull(view.selectedText)
        }
    }
    @Test fun packagedAdaptiveLauncherIconInflatesAndDraws() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("Concertina",context.applicationInfo.loadLabel(context.packageManager).toString())
        val icon=context.applicationInfo.loadIcon(context.packageManager)
        assertTrue(icon is AdaptiveIconDrawable)
        val bitmap=Bitmap.createBitmap(192,192,Bitmap.Config.ARGB_8888)
        icon.setBounds(0,0,192,192);icon.draw(Canvas(bitmap))
        var ultramarine=0
        var glacier=0
        var vermilion=0
        for(y in 0 until bitmap.height) for(x in 0 until bitmap.width) {
            val pixel=bitmap.getPixel(x,y)
            val r=Color.red(pixel);val g=Color.green(pixel);val b=Color.blue(pixel)
            when {
                b>g+40 && g<128 -> ultramarine++
                b>r+40 && g>128 -> glacier++
                r>g+60 && r>b+60 -> vermilion++
            }
        }
        assertTrue("Missing Concertina face: $ultramarine / $glacier / $vermilion",
            minOf(ultramarine,glacier,vermilion)>300)
    }

    @Test fun concertinaLauncherLayersFitTheAdaptiveSafeCircle() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val icon=context.applicationInfo.loadIcon(context.packageManager) as AdaptiveIconDrawable
        val layers=mutableListOf(icon.foreground)
        if(android.os.Build.VERSION.SDK_INT>=33) layers.add(requireNotNull(icon.monochrome))
        for(layer in layers) {
            val bitmap=Bitmap.createBitmap(108,108,Bitmap.Config.ARGB_8888)
            layer.setBounds(0,0,108,108)
            layer.draw(Canvas(bitmap))
            var visible=0
            for(y in 0 until 108) for(x in 0 until 108) {
                if(Color.alpha(bitmap.getPixel(x,y))<128) continue
                visible++
                val dx=x+.5f-54;val dy=y+.5f-54
                assertTrue("Fold clipped at ($x,$y)",dx*dx+dy*dy<=33*33)
            }
            assertTrue("Empty or undersized launcher mark",visible>1000)
        }
    }

    @Test fun notificationKeepsThreeDistinctFoldsAtStatusBarSize() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val mark=requireNotNull(context.getDrawable(R.drawable.ic_notification))
        val bitmap=Bitmap.createBitmap(24,24,Bitmap.Config.ARGB_8888)
        mark.setBounds(0,0,24,24)
        mark.draw(Canvas(bitmap))
        var faces=0
        var inFace=false
        for(x in 0 until bitmap.width) {
            val visible=Color.alpha(bitmap.getPixel(x,12))>=128
            if(visible && !inFace) faces++
            inFace=visible
        }
        assertEquals(3,faces)
    }
}
