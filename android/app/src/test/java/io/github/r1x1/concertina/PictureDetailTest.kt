package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class PictureDetailTest {
    @Test fun noExtraSurfaceUntilTheDisplayedPixelsNeedIt() {
        assertNull(detailRegion(8000,4000,3200,1000,2000,2f,0f,0f,0))
        assertNull(detailRegion(1200,800,1200,1000,2000,5f,0f,0f,0))
        val crop=detailRegion(8000,4000,3200,1000,2000,8f,0f,0f,0)!!
        assertEquals(4000,(crop.left+crop.right)/2)
        assertEquals(2000,(crop.top+crop.bottom)/2)
        assertEquals(1,crop.sample)
        assertTrue(crop.right-crop.left in 1000..1200)
        assertTrue(crop.bottom-crop.top in 2000..2400)
    }

    @Test fun rotationsKeepTheSameRegionUnderTheViewport() {
        val original=detailRegion(8000,4000,3200,1000,2000,8f,100f,-200f,0)!!
        assertEquals(original,detailRegion(8000,4000,3200,2000,1000,8f,200f,100f,1))
        assertEquals(original,detailRegion(8000,4000,3200,1000,2000,8f,-100f,200f,2))
        assertEquals(original,detailRegion(8000,4000,3200,2000,1000,8f,-200f,-100f,3))
        val edge=detailRegion(8000,4000,3200,1000,2000,8f,-3500f,-1000f,0)!!
        assertEquals(8000,edge.right)
        assertEquals(4000,edge.bottom)
    }
}
