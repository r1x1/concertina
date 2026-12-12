package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class ImageScrollMotionTest {
    private fun frame(row: Int,height: Int=10,id: Long=7)=TerminalScreen(65,49,null,null,-1,0,emptyList(),
        inputFlags=3,images=listOf(TerminalImagePlacement(TerminalImage(id,1,400,400,null),
            2,0,2,row,0,0,400,16*height,0,0,400,400)))

    @Test fun previewsFractionAndReconcilesOnlyActualScroll() {
        val motion=ImageScrollMotion()
        val sent=mutableListOf<Int>()
        motion.drag("a",0,.5f,sent::add)
        assertEquals(.5f,motion.offset,0f)
        assertTrue(sent.isEmpty())
        motion.drag("a",1,.25f,sent::add)
        motion.drag("a",2,.25f,sent::add)
        assertEquals(3f,motion.offset,0f)
        motion.update(frame(8),frame(8),sent::add)
        assertEquals(listOf(1),sent)
        motion.update(frame(8),frame(7),sent::add)
        assertEquals(listOf(1,2),sent)
        assertEquals(2.25f,motion.offset,0f)
        motion.update(frame(7),frame(5),sent::add)
        assertEquals(.25f,motion.offset,0f)
        motion.settle(sent::add)
        assertEquals(0f,motion.offset,0f)
    }

    @Test fun reverseDirectionFlushesAndPaneChangeDropsPendingInput() {
        val motion=ImageScrollMotion()
        val sent=mutableListOf<Int>()
        for(n in listOf(1,2,3,-1,-2)) motion.drag("a",n,0f,sent::add)
        assertEquals(listOf(1,5,-1),sent)
        motion.drag("b",1,0f,sent::add)
        motion.drag("b",2,0f,sent::add)
        motion.settle(sent::add)
        assertEquals(listOf(1,5,-1,1,2),sent)
        motion.reset()
        assertEquals(0f,motion.offset,0f)
    }

    @Test fun detectsTopAndBottomCropsAndExcludesOtherTerminals() {
        val motion=ImageScrollMotion()
        motion.drag("a",-2,0f){}
        motion.update(frame(1),frame(1,11)){}
        assertEquals(-1f,motion.offset,0f)
        motion.update(frame(30),frame(31,9)){}
        assertEquals(0f,motion.offset,0f)
        val f=frame(1)
        assertTrue(ImageScrollMotion.supports(f))
        assertFalse(ImageScrollMotion.supports(f.copy(inputFlags=1)))
        assertFalse(ImageScrollMotion.supports(f.copy(scroll=TerminalScroll(100,1,49))))
        assertFalse(ImageScrollMotion.supports(f.copy(images=listOf(f.images.single().copy(layer=1)))))
        assertEquals(1,ImageScrollMotion.firstRow(f))
        assertEquals(11,ImageScrollMotion.endRow(f))
    }
}
