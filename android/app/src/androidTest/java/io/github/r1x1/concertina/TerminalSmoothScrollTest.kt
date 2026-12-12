package io.github.r1x1.concertina

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class TerminalSmoothScrollTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext
    private fun row(number: Int,y: Int)=List(40) {x->TerminalCell(x,y,"row $number".padEnd(40)[x].toString(),-1,
        if(number%2==0) 0xff243455.toInt() else 0xff662244.toInt(),0,1,if(x<7) "https://example.test/$number" else null)}
    private fun frame(offset: Long): TerminalScreen {
        val lines=List(20) {row(offset.toInt()+it,it)}
        return TerminalScreen(40,20,null,null,-1,0,lines.flatten(),TerminalScroll(200,offset,20),lines,
            above=List(4) {row(offset.toInt()-4+it,0)},below=List(4) {row(offset.toInt()+20+it,0)})
    }
    private fun view(offset: Long=50): TerminalView {
        val metrics=TerminalFonts(context).configure(Paint(),10f)
        return TerminalView(context).apply {controlled=true;setTerminalPaddingDp(0,0,0);screen=frame(offset)
            layout(0,0,kotlin.math.ceil(metrics.cellWidth*40).toInt(),kotlin.math.ceil(metrics.cellHeight*20).toInt())}
    }
    private fun draw(view: TerminalView)=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888).also {view.draw(Canvas(it))}

    @Test fun onlyStableForegroundCodexImagesOpenOnTouchAndLinksKeepPriority() {
        instrumentation.runOnMainSync {
            val bitmap=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888)
            val image=TerminalImage(7,1,8,8,bitmap)
            val placement=TerminalImagePlacement(image,2,0,0,0,0,0,320,160,0,0,8,8)
            val screen=frame(0).copy(inputFlags=3,scroll=TerminalScroll(20,0,20),images=listOf(placement))
            val view=view().also {it.screen=screen}
            var picture: TerminalImage?=null
            var link=""
            var mouseClicks=0
            view.onOpenPicture={picture=it}
            view.onOpenLink={link=it}
            view.onMouseClick={_,_,_,_->mouseClicks++}
            val x=view.width/2f
            fun touch(action: Int,at: Float=x) {
                val event=MotionEvent.obtain(0,0,action,at,5f,0)
                view.onTouchEvent(event)
                event.recycle()
            }
            touch(MotionEvent.ACTION_DOWN);touch(MotionEvent.ACTION_UP)
            assertEquals(1,mouseClicks)
            assertNull(picture)
            view.codexImageScroll=true
            touch(MotionEvent.ACTION_DOWN,5f);touch(MotionEvent.ACTION_UP,5f)
            assertEquals("https://example.test/0",link)
            assertNull(picture)
            view.primaryPointerButton(true,x,5f);view.primaryPointerButton(false,x,5f)
            assertEquals(2,mouseClicks)
            assertNull(picture)
            touch(MotionEvent.ACTION_DOWN)
            view.screen=screen.copy(images=listOf(placement.copy(image=TerminalImage(7,2,8,8,bitmap))))
            touch(MotionEvent.ACTION_UP)
            assertNull(picture)
            view.screen=screen
            touch(MotionEvent.ACTION_DOWN);touch(MotionEvent.ACTION_UP)
            assertSame(image,picture)
            assertEquals(2,mouseClicks)
            val graphics=TerminalImages()
            val offset=screen.copy(images=listOf(placement.copy(col=2,row=1,offsetX=4,offsetY=8,width=8,height=16)))
            assertSame(image,graphics.foregroundAt(offset,25f,30f,10f,20f))
            assertNull(graphics.foregroundAt(offset,35f,30f,10f,20f))
            assertNull(graphics.foregroundAt(screen.copy(images=listOf(placement.copy(layer=1))),5f,5f,10f,20f))
            bitmap.recycle()
        }
    }
    @Test fun nativePreviewPacketsRoundTripThroughTheNewDecoder() {
        val handle=NativeBridge.create();val decoder=TerminalUpdates()
        try {
            NativeBridge.command(handle,"{\"type\":\"preview\"}")
            val deadline=android.os.SystemClock.uptimeMillis()+5000
            var found=false
            while(android.os.SystemClock.uptimeMillis()<deadline && !found) {
                if(NativeBridge.awaitUpdate(handle,decoder.revision,500)>decoder.revision) {
                    val bytes=NativeBridge.readUpdate(handle,decoder.revision)
                    if(bytes.isNotEmpty()) {
                        assertEquals("RXT8",bytes.take(4).toByteArray().toString(Charsets.US_ASCII))
                        val state=decoder.decode(bytes);found=state.phase=="preview" && state.screen!=null
                        if(found) assertTrue("Default cursor must blink after restoring a native snapshot",state.screen!!.cursorBlinking)
                    }
                }
            }
            assertTrue("Native frame format and Android decoder must agree",found)
        } finally {NativeBridge.destroy(handle)}
    }
    @Test fun oneRowScrollReusesInteriorDrawingsAndMatchesAFreshRender() {
        instrumentation.runOnMainSync {
            val view=view();draw(view).recycle();val before=view.recordedRowCount
            view.screen=frame(51)
            val reused=draw(view);val fresh=draw(view(51))
            val optimized=view.recordedRowCount-before
            assertTrue("Only edge/uncovered rows need recording",optimized<=3)
            assertTrue("Moved drawings, text and hyperlink underlines match a full redraw",reused.sameAs(fresh))
            // Controlled old-policy baseline: retain all row recordings, but prevent
            // moving them to another screen position. This matches the prior renderer
            // for this fixture; it does not measure an old APK or end-to-end frame time.
            val baseline=view();draw(baseline).recycle();val baselineBefore=baseline.recordedRowCount
            TerminalView::class.java.getDeclaredField("recordedOffset").apply {isAccessible=true}.set(baseline,null)
            baseline.screen=frame(51);val legacy=draw(baseline)
            val original=baseline.recordedRowCount-baselineBefore
            assertEquals("Previous row-position policy re-records every changed row",20,original)
            assertTrue("Both policies must render identical pixels",legacy.sameAs(reused))
            val result=org.json.JSONObject().put("visible_rows",20).put("scroll_rows",1)
                .put("baseline_recordings",original).put("optimized_recordings",optimized)
                .put("identical_pixels",true).put("baseline","Current renderer with row-moving reuse disabled; not an old APK benchmark")
            java.io.File(context.cacheDir,"smooth-scroll-baseline.json").writeText(result.toString(2))
            legacy.recycle();reused.recycle();fresh.recycle()
        }
    }
    @Test fun aPartialRowDragMovesPixelsBeforeAnyWholeRowRequest() {
        instrumentation.runOnMainSync {
            val view=view();var requests=0;view.onScroll={requests+=it}
            val height=TerminalFonts(context).configure(Paint(),10f).cellHeight
            val before=draw(view);view.scrollByPixels(height/2);val after=draw(view)
            assertEquals(0,requests);assertEquals(height/2,view.scrollTranslation,.01f)
            assertFalse("Fractional motion changes the rendered pixels",before.sameAs(after))
            val x=view.width-2;val y=(height*.75f).toInt()
            assertNotEquals("The next row fills the moving edge",before.getPixel(x,y),after.getPixel(x,y))
            before.recycle();after.recycle()
        }
    }
    @Test fun applicationScrollReusesMovedRowsAndPreservesFixedRowsAndLinks() {
        instrumentation.runOnMainSync {
            val original=frame(50).copy(inputFlags=1,scroll=TerminalScroll(20,0,20))
            val shifted=frame(51).lines.mapIndexed {y,cells->if(y==1 || y==18) original.lines[y] else cells}
            val scrolled=original.copy(lines=shifted,cells=shifted.flatten())
            val cached=view().apply {screen=original}
            draw(cached).recycle()
            for(next in listOf(scrolled,original)) {
                val before=cached.recordedRowCount
                cached.scrollByPixels(if(next===scrolled) -100f else 100f)
                cached.screen=next
                val reused=draw(cached)
                val fresh=draw(view().apply {screen=next})
                assertTrue("Reuse must preserve the pixels after scrolling in either direction",reused.sameAs(fresh))
                assertTrue("Only new rows and the padded edges should be recorded",cached.recordedRowCount-before<=5)
                reused.recycle();fresh.recycle()
            }
        }
    }
    @Test fun movingForegroundImageReusesTextAndMatchesFreshLayeredRendering() {
        instrumentation.runOnMainSync {
            val pixels=Bitmap.createBitmap(2,2,Bitmap.Config.ARGB_8888).apply {eraseColor(0xff008800.toInt())}
            val image=TerminalImage(7,1,2,2,pixels)
            fun content(offset: Long,layer: Int)=frame(offset).copy(
                inputFlags=3,scroll=TerminalScroll(20,0,20),
                images=listOf(TerminalImagePlacement(image,layer,0,2,(58-offset).toInt(),0,0,160,80,0,0,2,2)))
            val cached=view().apply {screen=content(50,2)}
            draw(cached).recycle()
            assertEquals(20,cached.recordedRowCount)
            for((offset,layer) in listOf(51L to 2,50L to 0,51L to 1,52L to 2)) {
                val before=cached.recordedRowCount
                // No recent wheel event. A delayed image frame should still reuse rows.
                cached.screen=content(offset,layer)
                val actual=draw(cached)
                val expected=draw(view().apply {screen=cached.screen})
                assertTrue("Incorrect layers after moving image",actual.sameAs(expected))
                val count=cached.recordedRowCount-before
                if(layer==2) assertTrue("Recorded $count rows at offset $offset",count<=4)
                actual.recycle();expected.recycle()
            }
            pixels.recycle()
        }
    }

    @Test fun codexDragMovesImageBeforeNetworkReplyAndLeavesControlsInPlace() {
        instrumentation.runOnMainSync {
            val bitmap=Bitmap.createBitmap(4,4,Bitmap.Config.ARGB_8888).apply {eraseColor(0xff00ff00.toInt())}
            val image=TerminalImage(7,1,4,4,bitmap)
            fun content(row: Int)=frame(50).copy(inputFlags=3,scroll=TerminalScroll(20,0,20),
                images=listOf(TerminalImagePlacement(image,2,0,0,row,0,0,320,80,0,0,4,4)))
            val view=view().apply {screen=content(5);codexImageScroll=true}
            val h=TerminalFonts(context).configure(Paint(),10f).cellHeight
            val sent=mutableListOf<Int>()
            view.onWheel={lines,_,_,_,_->sent.add(lines)}
            val before=draw(view)
            view.scrollByPixels(h/2)
            val preview=draw(view)
            val x=view.width/2
            assertNotEquals(before.getPixel(x,(4.75f*h).toInt()),preview.getPixel(x,(4.75f*h).toInt()))
            for(y in listOf(.75f,16.75f)) assertEquals(before.getPixel(x,(h*y).toInt()),preview.getPixel(x,(h*y).toInt()))
            assertTrue(sent.isEmpty())
            view.scrollByPixels(h/2)
            view.scrollByPixels(h)
            view.scrollByPixels(h)
            assertEquals(listOf(1),sent)
            view.screen=content(4)
            assertEquals(listOf(1,2),sent)
            assertEquals(2*h,view.scrollTranslation,.01f)
            view.screen=content(2)
            assertEquals(0f,view.scrollTranslation,.01f)
            view.scrollByPixels(h)
            view.scrollByPixels(h)
            view.mouseTarget={"different"}
            view.screen=content(3)
            assertEquals(listOf(1,2,1),sent)
            assertEquals(0f,view.scrollTranslation,.01f)
            before.recycle();preview.recycle();bitmap.recycle()
        }
    }

    @Test fun tappingDuringMovementOnlyStopsItThenLinksUseTheSettledGrid() {
        instrumentation.runOnMainSync {
            val view=view();var opened="";view.onOpenLink={opened=it}
            val height=TerminalFonts(context).configure(Paint(),10f).cellHeight
            view.scrollByPixels(height/3)
            fun tap(time: Long) {
                for((action,at) in listOf(MotionEvent.ACTION_DOWN to time,MotionEvent.ACTION_UP to time+30)) {
                    val event=MotionEvent.obtain(time,at,action,5f,height/2,0);view.onTouchEvent(event);event.recycle()
                }
            }
            tap(100);assertEquals("",opened);assertEquals(0f,view.scrollTranslation,0f)
            tap(200);assertEquals("https://example.test/50",opened)
        }
    }
    @Test fun applicationScrollingKeepsWheelEventsAndNoLocalTranslation() {
        instrumentation.runOnMainSync {
            val view=view();var wheel=0;var local=0
            view.screen=frame(180).copy(inputFlags=1);view.onScroll={local+=it};view.onWheel={n,_,_,_,_->wheel+=n}
            val height=TerminalFonts(context).configure(Paint(),10f).cellHeight
            view.scrollByPixels(height/2);view.scrollByPixels(height/2)
            assertEquals(1,wheel);assertEquals(0,local);assertEquals(0f,view.scrollTranslation,0f)
        }
    }

    @Test fun inactivePaneScrollsAndASeparateTapFocusesIt() {
        instrumentation.runOnMainSync {
            val view=view().apply {controlled=false;interactive=false}
            var focus=0;var local=0;var wheel=0
            view.onFocusTap={focus++}
            view.onActivate={error("An inactive tap must only focus its pane")}
            view.onOpenLink={error("An inactive tap must only focus its pane")}
            view.onScroll={local+=it}
            view.onWheel={lines,_,_,_,_->wheel+=lines}

            fun touch(action: Int,at: Long,y: Float,down: Long) {
                val event=MotionEvent.obtain(down,at,action,5f,y,0)
                try {assertTrue(view.onTouchEvent(event))} finally {event.recycle()}
            }
            fun drag(at: Long) {
                val center=view.height/2f
                touch(MotionEvent.ACTION_DOWN,at,center,at)
                touch(MotionEvent.ACTION_MOVE,at+100,center+view.height/4f,at)
                touch(MotionEvent.ACTION_UP,at+200,center+view.height/4f,at)
            }
            drag(100)
            assertTrue(local<0)
            assertEquals(0,focus)

            view.screen=frame(180).copy(inputFlags=1)
            drag(400)
            assertTrue(wheel<0)
            assertEquals(0,focus)

            touch(MotionEvent.ACTION_DOWN,700,10f,700)
            touch(MotionEvent.ACTION_UP,730,10f,700)
            assertEquals(1,focus)
        }
    }
}
