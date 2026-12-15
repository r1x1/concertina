package io.github.r1x1.concertina

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun openPreviewText(file: File): ReadableText {
    // Keep the common path (and structured document rendering) entirely in memory.
    if(file.length()<=PREVIEW_TEXT_BYTES) {
        val text=file.inputStream().use {previewText(it,file.length())}
        if(!text.truncated) return text
    }
    return PagedText.open(file) ?: file.inputStream().use {previewText(it,file.length())}
}

internal class TextBlock(val row: Int,val start: Int,val text: FilePreview.Text)

/** Large sources keep one offset per block, plus one integer per continuation of
 * a line longer than the shaping limit. Newlines do not need individual entries. */
internal class PagedText private constructor(
    private val file: RandomAccessFile,private val charset: Charset,
    private val blocks: List<Block>,private val continuations: IntArray,
    override val visibleRows: Int, override val widest: Int,
): ReadableText,LineIndex,AutoCloseable {
    private class Block(val position: Long,val length: Int,val row: Int,val start: Int)
    private var closed=false

    override val index get()=this
    override val encoding=charset.name()
    override val truncated=false
    override val lineCount=visibleRows-continuations.size

    override fun first(row: Int)=continuations.binarySearch(row)<0
    override fun line(row: Int): Int {
        val i=continuations.binarySearch(row)
        return row+1-(if(i<0) -i-1 else i+1)
    }
    override fun rowForLine(line: Int): Int? {
        if(line !in 1..lineCount) return null
        if(continuations.isEmpty()) return line-1
        var low=line-1
        var high=minOf(low+continuations.size,visibleRows-1)
        while(low<high) {
            val mid=(low+high) ushr 1
            if(line(mid)<line) low=mid+1 else high=mid
        }
        return low
    }

    val count get()=blocks.size
    fun blockAt(row: Int)=blocks.binarySearch {it.row.compareTo(row)}.floorIndex()
    private fun Int.floorIndex()=if(this>=0) this else -this-2

    @Synchronized private fun bytes(block: Block): ByteArray {
        if(closed) throw CancellationException("Preview closed")
        file.seek(block.position)
        return ByteArray(block.length).also(file::readFully)
    }

    fun load(number: Int): TextBlock {
        val block=blocks[number]
        val text=indexedText(String(bytes(block),charset),encoding)
        return TextBlock(block.row,block.start,text)
    }

    fun locate(offset: Int): TextBlock=load(blocks.binarySearch {it.start.compareTo(offset)}.floorIndex())

    fun selected(lines: IntRange): String? {
        val first=blockAt(requireNotNull(rowForLine(lines.first)))
        val last=blockAt(requireNotNull(rowForLine(lines.last)))
        if(blocks[last].start-blocks[first].start>MAX_CLIP_CHARS+blocks[first].length) return null
        val from=load(first)
        val to=if(last==first) from else load(last)
        val start=from.text.index.characters(from.text.source,(lines.first-line(from.row)+1)..from.text.index.lineCount).first
        val end=to.text.index.characters(to.text.source,1..(lines.last-line(to.row)+1)).last+1
        if(to.start+end-from.start-start>MAX_CLIP_CHARS) return null
        if(first==last) return from.text.source.substring(start,end)
        return buildString {
            append(from.text.source,start,from.text.source.length)
            for(i in first+1 until last) append(String(bytes(blocks[i]),charset))
            append(to.text.source,0,end)
        }
    }

    // Search is single-line. Blocks always end on a complete line, so a match
    // can cross display rows but cannot fall between independently decoded blocks.
    suspend fun find(query: String): TextMatches {
        if(query.isEmpty()) return TextMatches.Empty
        val found=IntArray(TextMatches.MAX_MATCHES)
        val pattern=TextMatches.literal(query)
        var size=0
        for(block in blocks) {
            currentCoroutineContext().ensureActive()
            val hits=TextMatches.find(String(bytes(block),charset),query,pattern)
            val n=minOf(found.size-size,hits.size)
            for(i in 0 until n) found[size++]=block.start+hits.offsets[i]
            if(n<hits.size || hits.more) return TextMatches(query,found,true)
        }
        return TextMatches(query,found.copyOf(size),false)
    }

    @Synchronized override fun close() {
        closed=true
        file.close()
    }

    companion object {
        private const val BLOCK_BYTES=64*1024

        suspend fun open(path: File): PagedText? {
            val file=RandomAccessFile(path,"r")
            var opened=false
            try {
                val result=indexFile(file) ?: return null
                opened=true
                return result
            } finally {if(!opened) file.close()}
        }

        private suspend fun indexFile(file: RandomAccessFile): PagedText? {
            val length=file.length()
            // Search offsets and row numbers are Ints. Fall back to a bounded preview.
            if(length>Int.MAX_VALUE) return null
            val prefix=ByteArray(3)
            file.read(prefix)
            val charset=when {
                prefix[0]==(-1).toByte() && prefix[1]==(-2).toByte() -> Charsets.UTF_16LE
                prefix[0]==(-2).toByte() && prefix[1]==(-1).toByte() -> Charsets.UTF_16BE
                else -> Charsets.UTF_8
            }
            val stride=if(charset==Charsets.UTF_8) 1 else 2
            val decoder=charset.newDecoder()
            var offset=when {
                stride==2 -> 2L
                prefix.contentEquals("\uFEFF".toByteArray()) -> 3L
                else -> 0L
            }
            val blocks=ArrayList<Block>()
            val continuations=ArrayList<Int>()
            var row=0
            var start=0
            var widest=0
            var buffer=ByteArray(BLOCK_BYTES)
            while(offset<length) {
                currentCoroutineContext().ensureActive()
                file.seek(offset)
                val read=minOf(length-offset,buffer.size.toLong()).toInt()
                file.readFully(buffer,0,read)
                val end=blockEnd(buffer,read,stride,charset,offset+read==length)
                if(end==0) {
                    if(buffer.size>=PREVIEW_TEXT_BYTES) return null
                    buffer=ByteArray(buffer.size*2)
                    continue
                }
                val source=try {decoder.decode(ByteBuffer.wrap(buffer,0,end)).toString()}
                    catch(_: CharacterCodingException) {throw BinaryContent()}
                if('\u0000' in source) throw BinaryContent()
                val index=TextIndex(source)
                if(index.end!=source.length) return null
                blocks+=Block(offset,end,row,start)
                if(index.lineCount!=index.visibleRows) {
                    for(i in 1 until index.visibleRows) if(!index.first(i)) continuations.add(row+i)
                }
                row+=index.visibleRows
                start+=source.length
                widest=maxOf(widest,index.widest)
                offset+=end
                if(buffer.size!=BLOCK_BYTES) buffer=ByteArray(BLOCK_BYTES)
            }
            if(blocks.isEmpty()) return null
            return PagedText(file,charset,blocks,continuations.toIntArray(),row,widest)
        }

        // A normal block ends on the last complete line. Grow for an unusually long
        // line and stop at its first terminator so we can't exceed the row budget.
        private fun blockEnd(buffer: ByteArray,read: Int,stride: Int,charset: Charset,last: Boolean): Int {
            fun code(pos: Int)=when(charset) {
                Charsets.UTF_16LE -> if(buffer[pos+1].toInt()==0) buffer[pos].toInt() else -1
                Charsets.UTF_16BE -> if(buffer[pos].toInt()==0) buffer[pos+1].toInt() else -1
                else -> buffer[pos].toInt()
            }
            if(buffer.size==BLOCK_BYTES) {
                if(last) return read
                for(end in read downTo stride step stride) {
                    val char=code(end-stride)
                    if(char==10 || char==13 && end<read) return end
                }
            } else {
                // The previous pass found no full separator in the first 64 KiB.
                for(pos in BLOCK_BYTES-stride..read-stride step stride) {
                    val char=code(pos)
                    val end=pos+stride
                    if(char==10 || char==13 && end+stride<=read && code(end)!=10) return end
                }
            }
            return if(last) read else 0
        }
    }
}
