package io.github.r1x1.concertina

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import java.io.File
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Store cumulative counts only. Rectangles are fetched for the current match. */
internal class PdfHits {
    private val pages=ArrayList<Pair<Int,Long>>()
    val size get()=pages.lastOrNull()?.second ?: 0L
    fun add(page: Int,count: Int) {
        if(count>0) pages.add(page to size+count)
    }
    fun locate(position: Long): Pair<Int,Int> {
        require(position in 0 until size)
        val result=pages.binarySearchBy(position+1) {it.second}
        val index=if(result<0) result.inv() else result
        val start=pages.getOrNull(index-1)?.second ?: 0L
        return pages[index].first to (position-start).toInt()
    }
}

internal class PdfMatch(val page: Int,val bounds: List<RectF>)

internal sealed interface FilePreview {
    class Picture(val drawable: Drawable,val width: Int,val height: Int,val detail: PictureDetail?=null): FilePreview,AutoCloseable {
        override fun close() {detail?.close()}
    }
    class Media(private val fd: ParcelFileDescriptor,val audio: Boolean): FilePreview,AutoCloseable {
        // The player can outlive the transfer briefly during dialog teardown.
        @Synchronized fun open(): ParcelFileDescriptor=fd.dup()
        @Synchronized override fun close()=fd.close()
    }
    class Text(
        val source: String,override val index: TextIndex,override val encoding: String,override val truncated: Boolean,
    ): ReadableText {
        val rows=object: AbstractList<String>() {
            override val size=index.size
            override fun get(index: Int)=this@Text.index.row(source,index)
        }
    }
    class Pdf(private val renderer: PdfRenderer): FilePreview, AutoCloseable {
        val pages=renderer.pageCount

        // PdfRenderer allows a single open page. Closing on the IO dispatcher
        // also waits for an in-flight render when the viewer is dismissed.
        @Synchronized fun render(index: Int,viewport: Int=0,thumbnail: Boolean=false): Bitmap = renderer.openPage(index).use {page->
            val scale=when {
                thumbnail -> 384.0/maxOf(page.width,page.height)
                viewport>0 -> viewport*2.0/page.width
                else -> 3.0
            }
            val (width,height)=previewSize(page.width,page.height,scale)
            createBitmap(width,height).apply {
                eraseColor(Color.WHITE)
                page.render(this,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                prepareToDraw()
            }
        }

        // The virtual page is never allocated. Map its visible rectangle directly
        // from PDF points into a bounded bitmap, so vector text stays sharp on zoom.
        @Synchronized fun detail(index: Int,width: Int,height: Int,region: DetailRegion): Bitmap? = try {
            renderer.openPage(index).use {page->
                val w=region.right-region.left
                val h=region.bottom-region.top
                val tile=createBitmap((w+region.sample-1)/region.sample,(h+region.sample-1)/region.sample)
                val sx=tile.width.toFloat()/w
                val sy=tile.height.toFloat()/h
                val transform=Matrix().apply {
                    setScale(width*sx/page.width,height*sy/page.height)
                    postTranslate(-region.left*sx,-region.top*sy)
                }
                tile.eraseColor(Color.WHITE)
                page.render(tile,null,transform,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                tile.prepareToDraw()
                tile
            }
        } catch(_: Exception) {null}

        @RequiresApi(35)
        @Synchronized fun matchCount(index: Int,query: String): Int =
            renderer.openPage(index).use {it.searchText(query).size}

        @RequiresApi(35)
        @Synchronized fun find(index: Int,query: String,offset: Int): PdfMatch? =
            renderer.openPage(index).use {page->
                val width=page.width.toFloat()
                val height=page.height.toFloat()
                page.searchText(query).getOrNull(offset)?.let {match->
                    val rects=match.bounds.take(256).filterNot {it.isEmpty}.map {
                        RectF(it.left/width,it.top/height,it.right/width,it.bottom/height)
                    }
                    if(rects.isEmpty()) null else PdfMatch(index,rects)
                }
            }

        @Synchronized override fun close()=renderer.close()
    }
}

// Keep one decoded surface under six megapixels, including tall screenshots.
internal fun previewSize(width: Int,height: Int,scale: Double=1.0): Pair<Int,Int> {
    require(width>0 && height>0)
    val factor=min(scale,min(4096.0/maxOf(width,height),sqrt(6_000_000.0/width/height)))
    return (width*factor).roundToInt().coerceAtLeast(1) to (height*factor).roundToInt().coerceAtLeast(1)
}

private fun decodePicture(file: File): FilePreview.Picture {
    var width=0
    var height=0
    val drawable=ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) {decoder,info,_->
        width=info.size.width
        height=info.size.height
        val (w,h)=previewSize(width,height)
        if(w!=width || h!=height) decoder.setTargetSize(w,h)
    }
    val bitmap=(drawable as? BitmapDrawable)?.bitmap
    bitmap?.prepareToDraw()
    val detail=if(bitmap!=null && bitmap.width<width) PictureDetail.open(file) else null
    return FilePreview.Picture(drawable,width,height,detail)
}

private val pictureExtensions=setOf("png","jpg","jpeg","gif","webp","bmp","heic","heif","avif")
private val videoExtensions=setOf("mp4","m4v","mov","mkv","webm","avi","3gp","3gpp","mpeg","mpg","ogv","m2ts")

internal fun isGalleryFile(name: String): Boolean {
    val extension=name.substringAfterLast('.',"").lowercase()
    return extension in pictureExtensions || extension in videoExtensions
}

internal enum class PreviewKind { PICTURE, PDF, VIDEO, AUDIO, ZIP, TEXT }

internal fun previewKind(header: ByteArray,name: String): PreviewKind {
    val magic=String(header,Charsets.ISO_8859_1)
    val extension=name.substringAfterLast('.',"").lowercase()
    // ISO base media containers hold both stills and movies. The major brand follows ftyp.
    val brand=if(magic.startsWith("ftyp",4)) magic.drop(8).take(4) else null
    return when {
        magic.startsWith("%PDF-") -> PreviewKind.PDF
        magic.startsWith("PK\u0003\u0004") || magic.startsWith("PK\u0005\u0006") -> PreviewKind.ZIP
        imageExtension(header)!=null || magic.startsWith("BM") && magic.startsWith("\u0000".repeat(4),6) ||
            brand in setOf("heic","heix","hevc","hevx","mif1","msf1","avif","avis") -> PreviewKind.PICTURE
        brand in setOf("M4A ","M4B ","M4P ") || magic.startsWith("ID3") || magic.startsWith("fLaC") ||
            magic.startsWith("RIFF") && magic.startsWith("WAVE",8) ||
            extension in setOf("mp3","m4a","m4b","aac","flac","wav","ogg","opus","oga","amr","weba") -> PreviewKind.AUDIO
        brand!=null || magic.startsWith("\u001a\u0045\u00df\u00a3") || magic.startsWith("OggS") ||
            extension in videoExtensions -> PreviewKind.VIDEO
        else -> PreviewKind.TEXT
    }
}

/** Decode off the main thread and unlink before display. The PDF and media players
 * seek through open descriptors. Neither needs a cache entry or a public URI. */
internal suspend fun showTemporaryPreview(
    file: File,name: String=file.name,insideArchive: Boolean=false,show: suspend (FilePreview)->Unit,
) {
    val header=ByteArray(32)
    file.inputStream().use {it.read(header)}
    val preview=when(val kind=previewKind(header,name)) {
        PreviewKind.PDF -> {
            val fd=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)
            try {FilePreview.Pdf(PdfRenderer(fd))} catch(error: Exception) {fd.close();throw error}
        }
        PreviewKind.PICTURE -> decodePicture(file)
        PreviewKind.ZIP -> {
            check(!insideArchive) {"Nested archives aren’t supported."}
            PreviewArchive.open(file,name)
        }
        PreviewKind.AUDIO,PreviewKind.VIDEO -> FilePreview.Media(
            ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY),kind==PreviewKind.AUDIO)
        PreviewKind.TEXT -> try {openPreviewText(file)} catch(binary: BinaryContent) {
            val length=file.length()
            binary.fallback ?: file.inputStream().use {TextFallback(readPreviewBytes(it,length),length)}
        }
    }
    try {
        check(file.delete() || !file.exists()) {"Couldn’t remove the temporary file."}
        currentCoroutineContext().ensureActive()
        show(preview)
    } finally {
        if(preview is AutoCloseable) preview.close()
    }
}

internal fun decodeThumbnail(data: ByteArray): Bitmap? {
    if(data.size>8*1024*1024) return null
    val options=BitmapFactory.Options().apply {inJustDecodeBounds=true}
    BitmapFactory.decodeByteArray(data,0,data.size,options)
    if(options.outWidth<=0 || options.outHeight<=0) return null
    var factor=1
    while(maxOf(options.outWidth,options.outHeight)/factor>768) factor*=2
    options.inSampleSize=factor
    options.inJustDecodeBounds=false
    return BitmapFactory.decodeByteArray(data,0,data.size,options)?.apply {prepareToDraw()}
}
