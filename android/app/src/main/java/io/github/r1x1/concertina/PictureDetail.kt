package io.github.r1x1.concertina

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.core.graphics.withSave
import androidx.exifinterface.media.ExifInterface
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

internal data class DetailRegion(val left: Int,val top: Int,val right: Int,val bottom: Int,val sample: Int)

/** Map the viewport back through the user rotation, then into original file pixels.
 * A narrow margin keeps small adjustments sharp. Bound both area and longest edge. */
internal fun detailRegion(
    width: Int,height: Int,decodedWidth: Int,viewportWidth: Int,viewportHeight: Int,
    scale: Float,x: Float,y: Float,turns: Int,
): DetailRegion? {
    if(scale<=1f || decodedWidth>=width) return null
    val w=if(turns%2==0) viewportWidth else viewportHeight
    val h=if(turns%2==0) viewportHeight else viewportWidth
    val factor=min(w.toFloat()/width,h.toFloat()/height)*scale
    if(factor*width<=decodedWidth) return null
    val shift=when(turns) {
        1 -> Offset(y,-x)
        2 -> Offset(-x,-y)
        3 -> Offset(-y,x)
        else -> Offset(x,y)
    }
    val cx=width*.5f-shift.x/factor
    val cy=height*.5f-shift.y/factor
    val left=floor(cx-w*.56f/factor).toInt().coerceIn(0,width)
    val top=floor(cy-h*.56f/factor).toInt().coerceIn(0,height)
    val right=ceil(cx+w*.56f/factor).toInt().coerceIn(0,width)
    val bottom=ceil(cy+h*.56f/factor).toInt().coerceIn(0,height)
    if(left>=right || top>=bottom) return null
    val pixels=(right-left).toLong()*(bottom-top)
    var sample=1
    while(pixels/sample/sample>4_500_000 || maxOf(right-left,bottom-top)/sample>4096 ||
        sample*2*factor<=1f) sample*=2
    if(width/sample<=decodedWidth) return null
    return DetailRegion(left,top,right,bottom,sample)
}

internal class PictureDetail private constructor(private val fd: ParcelFileDescriptor): AutoCloseable {
    private var decoder: BitmapRegionDecoder?=null
    private var unavailable=false

    @Suppress("DEPRECATION")
    @Synchronized fun read(region: DetailRegion): Bitmap? {
        if(unavailable) return null
        return try {
            val reader=decoder ?: BitmapRegionDecoder.newInstance(fd.fileDescriptor,false)?.also {decoder=it}
            reader?.decodeRegion(Rect(region.left,region.top,region.right,region.bottom),
                BitmapFactory.Options().apply {inSampleSize=region.sample})?.apply {prepareToDraw()}
        } catch(_: Exception) {
            unavailable=true
            null
        }
    }

    @Synchronized override fun close() {
        unavailable=true
        decoder?.recycle()
        decoder=null
        fd.close()
    }

    companion object {
        fun open(file: File): PictureDetail? {
            // ImageDecoder applies EXIF transforms but BitmapRegionDecoder doesn't. Keep the
            // correctly oriented preview for rotated or mirrored sources.
            return try {
                val orientation=ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL)
                if(orientation>ExifInterface.ORIENTATION_NORMAL) null
                else PictureDetail(ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY))
            } catch(_: Exception) {null}
        }
    }
}

@Composable internal fun Modifier.pictureDetailLayer(
    picture: FilePreview.Picture,bitmap: Bitmap,zoom: PreviewZoom,turns: Int,
): Modifier {
    val detail=picture.detail ?: return this
    return detailLayer(detail,picture.width,picture.height,bitmap.width,zoom,turns,detail::read)
}

/** A high-resolution patch stays attached to the page while it moves. Only the last
 * resting viewport starts a read. Keep showing the base layer if a decoder declines. */
@Composable internal fun Modifier.detailLayer(
    key: Any,width: Int,height: Int,decodedWidth: Int,zoom: PreviewZoom,turns: Int=0,
    read: (DetailRegion)->Bitmap?,
): Modifier {
    var crop by remember(key,zoom,turns) {mutableStateOf<Pair<DetailRegion,Bitmap>?>(null)}
    LaunchedEffect(key,zoom,turns) {
        snapshotFlow {
            detailRegion(width,height,decodedWidth,zoom.width,zoom.height,zoom.scale,zoom.x,zoom.y,turns)
        }.collectLatest {region->
            if(region==null) crop=null else {
                delay(140)
                val sharper=withContext(Dispatchers.IO) {read(region)}
                if(sharper!=null) crop=region to sharper
            }
        }
    }
    return drawWithCache {
        val tile=crop
        val paint=Paint(Paint.FILTER_BITMAP_FLAG)
        val dest=tile?.first?.let {region->
            val fit=min(size.width/width,size.height/height)
            val left=(size.width-fit*width)*.5f
            val top=(size.height-fit*height)*.5f
            RectF(left+fit*region.left,top+fit*region.top,left+fit*region.right,top+fit*region.bottom)
        }
        onDrawWithContent {
            if(tile==null || dest==null) drawContent()
            else {
                // Replace the crop instead of compositing translucent pixels twice.
                val canvas=drawContext.canvas.nativeCanvas
                canvas.withSave {
                    clipOutRect(dest)
                    drawContent()
                }
                canvas.drawBitmap(tile.second,null,dest,paint)
            }
        }
    }
}
