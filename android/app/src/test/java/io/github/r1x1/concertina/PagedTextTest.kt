package io.github.r1x1.concertina

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PagedTextTest {
    @get:Rule val folder=TemporaryFolder()

    @Test fun anUnlinkedLargeLogCanJumpSearchAndCopyAcrossBlocks()=runBlocking {
        val file=folder.newFile()
        val lines=150_000
        file.bufferedWriter().use {out->
            for(i in 1..lines) out.write("2026-12-12 00:01:07 · Record $i\r\n")
            out.write("ERROR: Last observation 🍄")
        }
        assertTrue(file.length()>PREVIEW_TEXT_BYTES)
        showTemporaryPreview(file,"test.log") {content->
            val document=content as PagedText
            assertFalse(file.exists())
            assertFalse(document.truncated)
            assertEquals(lines+1,document.lineCount)
            assertEquals(lines,document.rowForLine(lines+1))
            val last=document.load(document.count-1)
            assertEquals("ERROR: Last observation 🍄",last.text.rows.last())
            val hit=document.find("error: last")
            assertEquals(1,hit.size)
            val page=document.locate(hit.offsets.first())
            assertEquals(lines,page.row+page.text.index.rowAt(hit.offsets.first()-page.start))
            val boundary=document.load(1).row
            assertEquals("2026-12-12 00:01:07 · Record $boundary\r\n2026-12-12 00:01:07 · Record "+(boundary+1),
                document.selected(boundary..boundary+1))
            assertTrue(document.selected(1..10_000)!!.length>INLINE_CLIP_CHARS)
            assertNull(document.selected(1..lines))
            val many=document.find("record")
            assertTrue(many.more)
            assertEquals(TextMatches.MAX_MATCHES,many.size)
        }
    }

    @Test fun utf16CrLfAndDisplayRowsPreserveSourceLineNumbers()=runBlocking {
        for(charset in listOf(Charsets.UTF_16LE,Charsets.UTF_16BE,Charsets.UTF_8)) {
            val file=folder.newFile()
            val long="a".repeat(70_001)+"🍄"
            val body="x\r\n".repeat(120_000)+long+"\rEnd\n"
            file.writeBytes(("\uFEFF"+body).toByteArray(charset))
            val document=openPreviewText(file) as PagedText
            document.use {
                assertEquals(120_002,it.lineCount)
                assertEquals(120_000,it.rowForLine(120_001))
                assertEquals(120_001,it.line(120_003))
                assertFalse(it.first(120_003))
                assertEquals(120_002,it.line(it.visibleRows-1))
                assertEquals(it.visibleRows-1,it.rowForLine(120_002))
                assertEquals(long,it.selected(120_001..120_001))
                assertEquals("End",it.selected(120_002..120_002))
                assertEquals(body,(0 until it.count).joinToString("") {n->document.load(n).text.source})
            }
        }
    }

    @Test fun aSingleOversizedLineHasAnExplicitlyPartialFallback()=runBlocking {
        val file=folder.newFile()
        file.writeText("a".repeat(PREVIEW_TEXT_BYTES+1))
        val result=openPreviewText(file) as FilePreview.Text
        assertTrue(result.truncated)
        assertEquals(PREVIEW_TEXT_BYTES,result.source.length)
    }

    @Test fun filesBeyondTheTextIndexRangeUseAPartialPreview()=runBlocking {
        val file=folder.newFile()
        file.writeText("one\ntwo\n".repeat(PREVIEW_TEXT_BYTES/8))
        java.io.RandomAccessFile(file,"rw").use {it.setLength(Int.MAX_VALUE+1L)}
        val result=openPreviewText(file) as FilePreview.Text
        assertTrue(result.truncated)
        assertEquals("one",result.rows.first())
    }

    @Test fun aLongLineFollowedByThousandsOfShortOnesDoesNotOverflowTheBlock()=runBlocking {
        val file=folder.newFile()
        val body="z".repeat(65_535)+"\r\n"+"b".repeat(155_000)+"\r"+"\n".repeat(140_000)+"Done"
        file.writeText(body)
        val document=openPreviewText(file) as PagedText
        document.use {
            assertEquals(140_002,it.lineCount)
            assertEquals("Done",it.selected(it.lineCount..it.lineCount))
            assertEquals(body,(0 until it.count).joinToString("") {n->document.load(n).text.source})
        }
    }
}
