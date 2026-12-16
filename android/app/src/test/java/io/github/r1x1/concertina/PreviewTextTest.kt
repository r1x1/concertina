package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class PreviewTextTest {
    @Test fun windowsAndWslLineLinksRoundTripWithEscapedNames() {
        val selection = LineSelection(5, 3)
        val drive = """C:\Build Files\a#1.kt"""
        val wsl = """\\wsl.localhost\Debian\home\dev\a #1.kt"""
        val driveUrl = "file:///C:/Build%20Files/a%231.kt#L3-L5"
        val wslUrl = "file://wsl.localhost/Debian/home/dev/a%20%231.kt#L3-L5"
        assertEquals(driveUrl, selection.link(drive))
        assertEquals(driveUrl, selection.link(drive.replace('\\','/')))
        assertEquals(wslUrl, selection.link(wsl))
        assertEquals(TerminalLinks.FileReference(drive,3,5), TerminalLinks.fileReference(driveUrl))
        assertEquals(TerminalLinks.FileReference(wsl,3,5), TerminalLinks.fileReference(wslUrl))
        assertNull(TerminalLinks.fileReference("file://wsl.localhost/Debian/../file.kt"))
        assertNull(selection.link("relative/path.kt"))
    }

    @Test fun selectedLinesCopyExactlyAcrossDisplayChunksAndBackwardsSelections() {
        val long="  val x = " + "a".repeat(9000)
        val text=indexedText("start\r\n$long\r\n\r\n    return x\nend")
        val choice=requireNotNull(LineSelection(4).select(2))
        assertEquals(2..4,choice.lines)
        assertEquals("$long\r\n\r\n    return x",text.source.substring(text.index.characters(text.source,choice.lines)))
        assertEquals("",text.source.substring(text.index.characters(text.source,3..3)))
        assertEquals("end",text.source.substring(text.index.characters(text.source,5..5)))
        assertNull(LineSelection(2).select(2))
        assertEquals("file:///tmp/Build%20Files/a.kt#L2-L4",choice.link("/tmp/Build Files/a.kt"))
    }

    @Test fun formatAndHighlightingDistinguishSourceLogsAndProse() {
        fun tokens(source: String,mode: TextMode)=buildList {
            sourceTokens(source,mode) {ink,start,end->add(ink to source.substring(start,end))}
        }
        val kotlin=sourceSyntax("Viewer.kt")
        assertEquals("Kotlin",kotlin.name)
        assertEquals(listOf(Ink.KEYWORD to "val",Ink.STRING to "\"// text\"",Ink.COMMENT to "// end"),
            tokens("val x = \"// text\" // end",kotlin.mode))
        assertEquals(listOf(Ink.KEY to "\"key\"",Ink.NUMBER to "-12.5"),
            tokens("{\"key\":-12.5}",sourceSyntax("RESULTS.JSON").mode))
        assertTrue(tokens("WARN: test",sourceSyntax("large.log").mode).first().first==Ink.WARNING)
        assertTrue(tokens("hello 123",sourceSyntax("unicode.txt").mode).isEmpty())
    }
    @Test fun originalLineNumbersSurviveSplitsCrLfAndFinalNewlines() {
        val long="a".repeat(4095)+"🍄"+"b".repeat(5000)
        val text=indexedText("first\r\n$long\rlast\n")
        val index=text.index
        assertEquals(3,index.lineCount)
        assertEquals(5,index.visibleRows)
        assertEquals(listOf(1,2,2,2,3),(0 until index.visibleRows).map {index.line(it)})
        assertEquals(1,index.rowForLine(2))
        assertEquals(4,index.rowForLine(3))
        assertNull(index.rowForLine(4))
        assertEquals(4,index.rowAt(text.source.indexOf("last")))
        assertEquals(long,text.rows.subList(1,4).joinToString(""))
        assertEquals(listOf("",""),indexedText("\n").rows)
    }

    @Test fun literalSearchFindsRepeatedMatchesAcrossChunksAndWraps()=runBlocking {
        val text="Q".repeat(4095)+"a.B++ a.b++\n\na0B++"
        val hits=TextMatches.find(text,"A.b++")
        assertArrayEquals(intArrayOf(4095,4101),hits.offsets)
        assertEquals(1,hits.next(0,-1))
        assertEquals(0,hits.next(1,1))
        assertEquals(0,TextMatches.find(text,"").size)
        val many=TextMatches.find("a".repeat(90_000),"a")
        assertTrue(many.more)
        assertEquals(50_000,many.size)
    }

    @Test fun largeLogsHaveTheirTailAndUnicodeDocumentsKeepTheirCharacters() {
        val data=buildString {repeat(40_000) {append("Row $it "+".".repeat(64)+"\n")}}.toByteArray()
        val log=previewText(data.inputStream(),data.size.toLong())
        assertEquals(40_000,log.index.lineCount)
        assertFalse(log.truncated)
        assertTrue(log.rows[39_999].startsWith("Row 39999"))
        val utf="\uFEFFDécembre 🌙\r\nRésumé".toByteArray(Charsets.UTF_16LE)
        val text=previewText(utf.inputStream(),utf.size.toLong())
        assertEquals("UTF-16LE",text.encoding)
        assertEquals(listOf("Décembre 🌙","Résumé"),text.rows)
        val huge=indexedText("\n".repeat(150_000))
        assertTrue(huge.truncated)
        assertEquals(100_000,huge.index.visibleRows)
    }
}
