package io.github.r1x1.concertina

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import java.nio.ByteBuffer

/** Prepare a bitmap on the packet decoder's dispatcher, before the frame reaches the view. */
internal fun prepareTerminalBitmap(width: Int,height: Int,data: ByteBuffer): Bitmap {
    val rgba=data.array()
    val start=data.arrayOffset()+data.position()
    val end=start+width*height*4
    var alpha=start+3
    while(alpha<end && rgba[alpha]==(-1).toByte()) alpha+=4
    val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
    if(alpha>=end && bitmap.rowBytes==width*4) {
        // Opaque RGBA bytes already match the native pixel layout.
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(rgba,start,end-start))
        bitmap.setHasAlpha(false)
    } else {
        // Convert in strips so alpha blending never needs a second full image.
        val rows=minOf(height,maxOf(1,16384/width))
        val pixels=IntArray(rows*width)
        for(y in 0 until height step rows) {
            val count=minOf(rows,height-y)
            readArgb(rgba,start+y*width*4,pixels,count*width)
            bitmap.setPixels(pixels,0,width,0,y,width,count)
        }
    }
    return bitmap
}

internal fun readArgb(rgba: ByteArray,start: Int,pixels: IntArray,count: Int) {
    for(index in 0 until count) {
        val pixel=start+index*4
        pixels[index]=((rgba[pixel+3].toInt() and 255) shl 24) or ((rgba[pixel].toInt() and 255) shl 16) or
            ((rgba[pixel+1].toInt() and 255) shl 8) or (rgba[pixel+2].toInt() and 255)
    }
}

internal class TerminalImages {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    // Invert the same cell and pixel offsets used in draw(). The last placement wins.
    fun foregroundAt(screen: TerminalScreen,x: Float,y: Float,cw: Float,ch: Float): TerminalImage? {
        if(screen.images.isEmpty() || cw<=0 || ch<=0) return null
        val cellWidth=screen.imageCellWidth.coerceAtLeast(1)
        val cellHeight=screen.imageCellHeight.coerceAtLeast(1)
        val px=x/cw*cellWidth
        val py=y/ch*cellHeight
        for(i in screen.images.indices.reversed()) {
            val p=screen.images[i]
            if(p.layer!=2 || p.image.bitmap==null) continue
            val left=p.col*cellWidth.toFloat()+p.offsetX
            val top=p.row*cellHeight.toFloat()+p.offsetY
            if(px>=left && px<left+p.width && py>=top && py<top+p.height) return p.image
        }
        return null
    }

    fun draw(canvas: Canvas,screen: TerminalScreen,layer: Int,left: Float,top: Float,right: Float,bottom: Float,cw: Float,ch: Float) {
        val sx=cw/screen.imageCellWidth.coerceAtLeast(1);val sy=ch/screen.imageCellHeight.coerceAtLeast(1)
        val save=canvas.save();canvas.clipRect(left,top,right,bottom)
        for(p in screen.images) {
            if(p.layer!=layer) continue
            val x=left+p.col*cw+p.offsetX*sx;val y=top+p.row*ch+p.offsetY*sy
            val target=RectF(x,y,x+p.width*sx,y+p.height*sy)
            if(!RectF.intersects(target,RectF(left,top,right,bottom))) continue
            canvas.drawBitmap(checkNotNull(p.image.bitmap),Rect(p.sourceX,p.sourceY,p.sourceX+p.sourceWidth,p.sourceY+p.sourceHeight),target,paint)
        }
        canvas.restoreToCount(save)
    }
}
