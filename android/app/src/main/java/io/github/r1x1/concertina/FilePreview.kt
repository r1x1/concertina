package io.github.r1x1.concertina

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal sealed interface FilePreview {
    class Picture(val drawable: Drawable,val width: Int,val height: Int): FilePreview
    class Text(val rows: List<String>,val truncated: Boolean): FilePreview
    class Pdf(private val renderer: PdfRenderer): FilePreview, AutoCloseable {
        val pages=renderer.pageCount

        // PdfRenderer allows a single open page. Closing on the IO dispatcher
        // also waits for an in-flight render when the viewer is dismissed.
        @Synchronized fun render(index: Int,viewport: Int=0): Bitmap = renderer.openPage(index).use {page->
            val scale=if(viewport>0) viewport*2.0/page.width else 3.0
            val (width,height)=previewSize(page.width,page.height,scale)
            createBitmap(width,height).apply {
                eraseColor(Color.WHITE)
                page.render(this,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                prepareToDraw()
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

internal const val PREVIEW_TEXT_BYTES=2*1024*1024
private const val MAX_ROWS=50_000
private const val MAX_LINE=4096

internal fun previewText(input: InputStream,length: Long): FilePreview.Text {
    val bytes=ByteArray(min(length,PREVIEW_TEXT_BYTES.toLong()).toInt())
    java.io.DataInputStream(input).readFully(bytes)
    val truncated=length>bytes.size
    // A byte limit may cut through the last UTF-8 character.
    val buffer=ByteBuffer.wrap(bytes)
    val chars=java.nio.CharBuffer.allocate(bytes.size)
    val decoded=Charsets.UTF_8.newDecoder().decode(buffer,chars,!truncated)
    if(decoded.isError || bytes.contains(0)) error("No preview for this format. Long-press the link and choose Save as… to keep a copy.")
    val text=chars.flip().toString().removePrefix("\uFEFF")
    val rows=ArrayList<String>()
    for(line in text.lineSequence()) {
        // Bound layout work even for a single line of minified source.
        if(line.isEmpty()) rows.add("")
        var start=0
        while(start<line.length && rows.size<MAX_ROWS) {
            var end=min(start+MAX_LINE,line.length)
            if(end<line.length && line[end-1].isHighSurrogate()) end--
            rows.add(line.substring(start,end))
            start=end
        }
        if(rows.size>=MAX_ROWS) return FilePreview.Text(rows,true)
    }
    return FilePreview.Text(rows,truncated)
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
    (drawable as? BitmapDrawable)?.bitmap?.prepareToDraw()
    return FilePreview.Picture(drawable,width,height)
}

/** Called off the main thread. After decoding, even a PDF only needs its
 * open descriptor. Remove the directory entry before presenting any content.
 */
internal suspend fun showTemporaryPreview(file: File,show: suspend (FilePreview)->Unit) {
    val header=ByteArray(16)
    file.inputStream().use {it.read(header)}
    val preview=when {
        String(header,0,5,Charsets.US_ASCII)=="%PDF-" -> {
            val fd=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)
            try {FilePreview.Pdf(PdfRenderer(fd))} catch(error: Exception) {fd.close();throw error}
        }
        imageExtension(header)!=null || String(header,0,2,Charsets.US_ASCII)=="BM" ||
            String(header,4,4,Charsets.US_ASCII)=="ftyp" -> decodePicture(file)
        else -> file.inputStream().use {previewText(it,file.length())}
    }
    try {
        check(file.delete() || !file.exists()) {"Couldn’t remove the temporary file."}
        currentCoroutineContext().ensureActive()
        show(preview)
    } finally {
        if(preview is FilePreview.Pdf) preview.close()
    }
}
