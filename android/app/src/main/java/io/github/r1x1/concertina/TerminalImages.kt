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
    return if(alpha>=end) {
        // Opaque RGBA bytes already match the native pixel layout of a tightly packed Android bitmap.
        Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).also {
            if(it.rowBytes==width*4) {
                it.copyPixelsFromBuffer(ByteBuffer.wrap(rgba,start,end-start))
                it.setHasAlpha(false)
            } else {
                it.setPixels(argbPixels(rgba,start,width*height),0,width,0,0,width,height)
            }
        }
    } else {
        Bitmap.createBitmap(argbPixels(rgba,start,width*height),width,height,Bitmap.Config.ARGB_8888)
    }
}

private fun argbPixels(rgba: ByteArray,start: Int,count: Int): IntArray = IntArray(count) {index->
    val pixel=start+index*4
    ((rgba[pixel+3].toInt() and 255) shl 24) or ((rgba[pixel].toInt() and 255) shl 16) or
        ((rgba[pixel+1].toInt() and 255) shl 8) or (rgba[pixel+2].toInt() and 255)
}

internal class TerminalImages {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val target=RectF()
    private val source=Rect()
    private val edgeSource=Rect()
    private val edgeTarget=RectF()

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

    // Filtered Canvas draws can sample beyond a source rect. Clamp the outer
    // scanlines of a vertically cropped bitmap to its first and last pixels,
    // just as if Android had received a separate bitmap for the visible part.
    private fun drawCrop(canvas: Canvas,bitmap: Bitmap) {
        val scale=target.height()/source.height()
        if(scale<=1f || source.top==0 && source.bottom==bitmap.height ||
            target.top%1f!=0f || target.bottom%1f!=0f) {
            canvas.drawBitmap(bitmap,source,target,paint)
            return
        }
        // Limit work for unusually large zoom factors.
        val count=kotlin.math.ceil((scale-1f)/2f).toInt().coerceAtMost(4)
        val top=if(source.top>0) count else 0
        val bottom=if(source.bottom<bitmap.height) count else 0
        val save=canvas.save()
        canvas.clipRect(target.left,target.top+top,target.right,target.bottom-bottom)
        canvas.drawBitmap(bitmap,source,target,paint)
        canvas.restoreToCount(save)
        fun edge(row: Int,y: Float) {
            edgeSource.set(source.left,row,source.right,row+1)
            edgeTarget.set(target.left,y,target.right,y+1)
            canvas.drawBitmap(bitmap,edgeSource,edgeTarget,paint)
        }
        repeat(top) {edge(source.top,target.top+it)}
        repeat(bottom) {edge(source.bottom-1,target.bottom-1-it)}
    }

    fun draw(canvas: Canvas,screen: TerminalScreen,layer: Int,left: Float,top: Float,right: Float,bottom: Float,cw: Float,ch: Float) {
        if(screen.images.none {it.layer==layer}) return
        val sx=cw/screen.imageCellWidth.coerceAtLeast(1);val sy=ch/screen.imageCellHeight.coerceAtLeast(1)
        val save=canvas.save();canvas.clipRect(left,top,right,bottom)
        for(p in screen.images) {
            if(p.layer!=layer) continue
            val x=left+p.col*cw+p.offsetX*sx;val y=top+p.row*ch+p.offsetY*sy
            target.set(x,y,x+p.width*sx,y+p.height*sy)
            if(!target.intersects(left,top,right,bottom)) continue
            source.set(p.sourceX,p.sourceY,p.sourceX+p.sourceWidth,p.sourceY+p.sourceHeight)
            drawCrop(canvas,checkNotNull(p.image.bitmap))
        }
        canvas.restoreToCount(save)
    }
}
