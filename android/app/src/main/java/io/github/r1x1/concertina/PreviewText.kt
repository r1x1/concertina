package io.github.r1x1.concertina

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.regex.Pattern
import kotlin.math.min
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val PREVIEW_TEXT_BYTES=4*1024*1024
private const val MAX_ROWS=100_000
private const val MAX_LINE=4096

internal interface LineIndex {
    val widest: Int
    val visibleRows: Int
    val lineCount: Int
    fun line(row: Int): Int
    fun first(row: Int): Boolean
    fun rowForLine(line: Int): Int?
}

internal sealed interface ReadableText: FilePreview {
    val index: LineIndex
    val encoding: String
    val truncated: Boolean
}

/** Offsets reference the original string. Shaping is bounded even for minified source,
 * but links, clipboard selections and matches still refer to the original line numbers. */
internal class TextIndex(source: String): LineIndex {
    private var offsets=IntArray(256)
    private var numbers=IntArray(256)
    var size=0
        private set
    override var widest=0
        private set
    val end: Int
    override val lineCount: Int
    override val visibleRows: Int

    init {
        var start=0
        var line=1
        while(size<MAX_ROWS) {
            if(size==offsets.size) {
                offsets=offsets.copyOf(size*2)
                numbers=numbers.copyOf(size*2)
            }
            offsets[size]=start
            numbers[size++]=line
            var stop=start
            val limit=min(start+MAX_LINE,source.length)
            while(stop<limit && source[stop]!='\r' && source[stop]!='\n') stop++
            if(stop<source.length && source[stop].isLowSurrogate() && stop>start && source[stop-1].isHighSurrogate()) stop--
            widest=maxOf(widest,stop-start)
            start=stop
            if(stop==source.length) break
            if(source[start]=='\n' || source[start]=='\r') {
                if(source[start]=='\r' && source.getOrNull(start+1)=='\n') start++
                start++
                line++
            }
        }
        end=start
        visibleRows=if(size>1 && offsets[size-1]==end) size-1 else size
        lineCount=numbers[visibleRows-1]
    }

    fun offset(row: Int)=offsets[row]
    override fun line(row: Int)=numbers[row]
    override fun first(row: Int)=row==0 || numbers[row]!=numbers[row-1]

    fun row(source: String,row: Int): String {
        val from=offsets[row]
        var to=if(row+1<size) offsets[row+1] else end
        if(to>from && source[to-1]=='\n') to--
        if(to>from && source[to-1]=='\r') to--
        return source.substring(from,to)
    }

    override fun rowForLine(line: Int): Int? {
        if(line !in 1..lineCount) return null
        var i=numbers.binarySearch(line,0,visibleRows)
        while(i>0 && numbers[i-1]==line) i--
        return i
    }

    // Keep original indentation, line separators and visually split long lines. The last
    // terminator belongs outside the selection so pasting a command won't submit it.
    fun characters(source: String,lines: IntRange): IntRange {
        val start=offset(requireNotNull(rowForLine(lines.first)))
        var stop=rowForLine(lines.last+1)?.let(::offset) ?: end
        if(stop>start && source[stop-1]=='\n') stop--
        if(stop>start && source[stop-1]=='\r') stop--
        return start until stop
    }

    fun rowAt(offset: Int): Int {
        val result=offsets.binarySearch(offset,0,visibleRows)
        return if(result>=0) result else (-2-result).coerceAtLeast(0)
    }
}

internal data class LineSelection(val anchor: Int,val extent: Int=anchor) {
    val lines=minOf(anchor,extent)..maxOf(anchor,extent)
    fun select(line: Int)=if(line==anchor && line==extent) null else LineSelection(anchor,line)
    fun link(path: String): String? = runCatching {
        TerminalLinks.FileReference(path,lines.first,lines.last.takeIf {it>lines.first}).url()
    }.getOrNull()
}

internal fun indexedText(source: String,encoding: String="UTF-8",truncated: Boolean=false): FilePreview.Text {
    val index=TextIndex(source)
    return FilePreview.Text(source.take(index.end),index,encoding,truncated || index.end<source.length)
}

/** Keep only the preview prefix after unlinking. Decode it when the user opts in. */
internal class TextFallback(private val bytes: ByteArray,val length: Long): FilePreview {
    fun decode()=decodeText(bytes,length,allowBinary=true)

    companion object {
        const val MESSAGE="No preview for this format."
    }
}

internal class BinaryContent(val fallback: TextFallback?=null): IllegalStateException(TextFallback.MESSAGE)

internal fun readPreviewBytes(input: InputStream,length: Long): ByteArray {
    val bytes=ByteArray(min(length,PREVIEW_TEXT_BYTES.toLong()).toInt())
    DataInputStream(input).readFully(bytes)
    return bytes
}

internal fun previewText(input: InputStream,length: Long)=decodeText(readPreviewBytes(input,length),length,allowBinary=false)

private fun decodeText(bytes: ByteArray,length: Long,allowBinary: Boolean): FilePreview.Text {
    val truncated=length>bytes.size
    val charset=when {
        bytes.size>=2 && bytes[0]==(-1).toByte() && bytes[1]==(-2).toByte() -> Charsets.UTF_16LE
        bytes.size>=2 && bytes[0]==(-2).toByte() && bytes[1]==(-1).toByte() -> Charsets.UTF_16BE
        else -> Charsets.UTF_8
    }
    // A byte limit may cut through the last character.
    val buffer=ByteBuffer.wrap(bytes)
    val chars=CharBuffer.allocate(bytes.size)
    val decoder=charset.newDecoder()
    if(allowBinary) decoder.onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE)
    val decoded=decoder.decode(buffer,chars,!truncated)
    val text=chars.flip().toString().removePrefix("\uFEFF")
    if(!allowBinary && (decoded.isError || '\u0000' in text)) throw BinaryContent(TextFallback(bytes,length))
    return indexedText(if(allowBinary) text.replace('\u0000','\uFFFD') else text,charset.name(),truncated)
}

internal class TextMatches(val query: String,val offsets: IntArray,val more: Boolean) {
    val size get()=offsets.size
    fun next(current: Int,direction: Int)=if(size==0) 0 else (current+direction+size)%size

    companion object {
        val Empty=TextMatches("",IntArray(0),false)
        const val MAX_MATCHES=50_000

        fun literal(query: String): Pattern=Pattern.compile(query,Pattern.LITERAL or Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)

        suspend fun find(text: String,query: String,pattern: Pattern=literal(query)): TextMatches {
            if(query.isEmpty()) return Empty
            val matcher=pattern.matcher(text)
            var found=IntArray(64)
            var count=0
            while(matcher.find()) {
                if(count%256==0) currentCoroutineContext().ensureActive()
                if(count==MAX_MATCHES) return TextMatches(query,found.copyOf(count),true)
                if(count==found.size) found=found.copyOf(count*2)
                found[count++]=matcher.start()
            }
            return TextMatches(query,found.copyOf(count),false)
        }
    }
}
