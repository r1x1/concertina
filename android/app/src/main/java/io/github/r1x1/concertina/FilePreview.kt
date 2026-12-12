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
    class Media(private val fd: ParcelFileDescriptor,val audio: Boolean): FilePreview,AutoCloseable {
        // The player can outlive the transfer briefly during dialog teardown.
        @Synchronized fun open(): ParcelFileDescriptor=fd.dup()
        @Synchronized override fun close()=fd.close()
    }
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

internal enum class PreviewKind { PICTURE, PDF, VIDEO, AUDIO, TEXT }

internal fun previewKind(header: ByteArray,name: String): PreviewKind {
    val magic=String(header,Charsets.ISO_8859_1)
    val extension=name.substringAfterLast('.',"").lowercase()
    // ISO base media containers hold both stills and movies. The major brand follows ftyp.
    val brand=if(magic.startsWith("ftyp",4)) magic.drop(8).take(4) else null
    return when {
        magic.startsWith("%PDF-") -> PreviewKind.PDF
        imageExtension(header)!=null || magic.startsWith("BM") && magic.startsWith("\u0000".repeat(4),6) ||
            brand in setOf("heic","heix","hevc","hevx","mif1","msf1","avif","avis") -> PreviewKind.PICTURE
        brand in setOf("M4A ","M4B ","M4P ") || magic.startsWith("ID3") || magic.startsWith("fLaC") ||
            magic.startsWith("RIFF") && magic.startsWith("WAVE",8) ||
            extension in setOf("mp3","m4a","m4b","aac","flac","wav","ogg","opus","oga","amr","weba") -> PreviewKind.AUDIO
        brand!=null || magic.startsWith("\u001a\u0045\u00df\u00a3") || magic.startsWith("OggS") ||
            extension in setOf("mp4","m4v","mov","mkv","webm","avi","3gp","3gpp","mpeg","mpg","ogv","m2ts") -> PreviewKind.VIDEO
        else -> PreviewKind.TEXT
    }
}

/** Decode off the main thread and unlink before display. The PDF and media players
 * seek through open descriptors. Neither needs a cache entry or a public URI. */
internal suspend fun showTemporaryPreview(file: File,name: String=file.name,show: suspend (FilePreview)->Unit) {
    val header=ByteArray(32)
    file.inputStream().use {it.read(header)}
    val preview=when(val kind=previewKind(header,name)) {
        PreviewKind.PDF -> {
            val fd=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)
            try {FilePreview.Pdf(PdfRenderer(fd))} catch(error: Exception) {fd.close();throw error}
        }
        PreviewKind.PICTURE -> decodePicture(file)
        PreviewKind.AUDIO,PreviewKind.VIDEO -> FilePreview.Media(
            ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY),kind==PreviewKind.AUDIO)
        PreviewKind.TEXT -> file.inputStream().use {previewText(it,file.length())}
    }
    try {
        check(file.delete() || !file.exists()) {"Couldn’t remove the temporary file."}
        currentCoroutineContext().ensureActive()
        show(preview)
    } finally {
        if(preview is AutoCloseable) preview.close()
    }
}
