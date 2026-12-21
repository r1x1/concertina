package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class TerminalSelectionTest {
    @Test fun visibleTranscriptAndSelectionPreserveColumnsWithoutCopyingConcealedText() {
        val cells=listOf(
            TerminalCell(0,0,"a",-1,0,0,1),
            TerminalCell(1,0,"🦖",-1,0,16,2),TerminalCell(2,0,"",-1,0,16,0),
            TerminalCell(3,0,"b",-1,0,0,1),TerminalCell(5,0,"c",-1,0,0,1),
        )
        val screen=TerminalScreen(6,1,null,null,-1,0,cells)
        assertEquals("a  b c",screen.visibleText())
        assertEquals("a🦖bc",screen.plainText())
        val selected=TerminalSelection(screen,1,0)
        selected.word()
        assertEquals("  ",selected.text())
        selected.move(3,0)
        assertEquals("  b",selected.text())
        val adjacent=TerminalSelection(screen,0,0)
        adjacent.word()
        assertEquals("a",adjacent.text())
    }
    private val frame=TerminalScreen(12,2,null,null,-1,0,listOf(
        TerminalCell(0,0,"h",-1,0,0,1),TerminalCell(1,0,"i",-1,0,0,1),TerminalCell(3,0,"🦖",-1,0,0,2),TerminalCell(4,0,"",-1,0,0,0),
        TerminalCell(0,1,"o",-1,0,0,1),TerminalCell(1,1,"k",-1,0,0,1)))
    @Test fun wordSelectionKeepsWideGlyphsWhole() {
        val selection=TerminalSelection(frame,4,0);selection.word()
        assertEquals("🦖",selection.text());assertEquals(3,selection.first.column);assertEquals(5,selection.endColumn(selection.last))
    }
    @Test fun reversedMultilineSelectionPreservesSpacesAndLineBreaks() {
        val selection=TerminalSelection(frame,1,1);selection.move(0,0)
        assertEquals("hi 🦖\nok",selection.text())
    }
    @Test fun selectAllIncludesSparseCellsWithoutCopyingWideSpacers() {
        val selection=TerminalSelection(frame,0,0);selection.all()
        assertEquals("hi 🦖\nok",selection.text())
    }
    @Test fun wordSelectionAndCopyFollowSoftWrapsButKeepHardLineBreaks() {
        val lines=listOf(" abc","def ","next")
        val cells=lines.flatMapIndexed {row,text->
            val flags=TerminalLinks.ROW_METADATA or when(row) {0->TerminalLinks.WRAP;1->TerminalLinks.CONTINUATION;else->0}
            text.mapIndexed {column,char->TerminalCell(column,row,char.toString(),-1,0,flags,1)}
        }
        val selected=TerminalSelection(TerminalScreen(4,3,null,null,-1,0,cells),1,1)
        selected.word()
        assertEquals("abcdef",selected.text())
        selected.all()
        assertEquals(" abcdef\nnext",selected.text())
    }
    @Test fun eitherHandleCanCrossTheOtherAndBoundsAreClamped() {
        val selection=TerminalSelection(frame,0,0);selection.word();assertEquals("hi",selection.text())
        selection.move(1,1,true);assertEquals("i 🦖\nok",selection.text())
        selection.move(-50,-50,true);selection.move(100,100);assertEquals("hi 🦖\nok",selection.text())
    }

    private fun history(offset: Long,total: Long=20)=TerminalScreen(4,3,null,null,-1,0,
        (0 until 3).flatMap {row->"r%02d".format(offset+row).mapIndexed {x,c->TerminalCell(x,row,c.toString(),-1,0,0,1)}},TerminalScroll(total,offset,3))
    @Test fun selectionKeepsItsTextWhileTheViewScrollsPastIt() {
        val selection=TerminalSelection(history(10),1,1);selection.move(2,2)
        assertFalse(selection.extendsOffScreen)
        assertTrue(selection.follow(history(14)));selection.move(2,2)
        assertTrue(selection.extendsOffScreen);assertEquals(6,selection.lineCount)
        assertEquals("r11" to "r16",selection.firstText to selection.lastText)
        assertEquals(11L to 16L,selection.frame.scroll.offset+selection.first.row to selection.frame.scroll.offset+selection.last.row)
        assertTrue(selection.follow(history(11,total=30)))
        assertEquals("r11" to "r16",selection.firstText to selection.lastText)
        assertFalse(selection.follow(TerminalScreen(9,3,null,null,-1,0,emptyList())))
    }
    @Test fun selectAllCoversHistoryUntilAnEndIsMoved() {
        val selection=TerminalSelection(history(10),0,0);selection.all()
        assertTrue(selection.whole);assertEquals(20,selection.lineCount);assertNull(selection.firstText)
        assertEquals("r10\nr11\nr12",selection.text())
        selection.move(2,1);assertFalse(selection.whole);assertEquals(12,selection.lineCount)
    }
    @Test fun holdingAHandleAtTheEdgeScrollsFasterFartherOut() {
        assertEquals(0,selectionEdgeScroll(200f,0f,400f,20f))
        assertEquals(1,selectionEdgeScroll(390f,0f,400f,20f));assertEquals(-1,selectionEdgeScroll(5f,0f,400f,20f))
        assertEquals(3,selectionEdgeScroll(430f,0f,400f,20f));assertEquals(6,selectionEdgeScroll(4000f,0f,400f,20f))
        assertEquals(0,selectionEdgeScroll(5f,0f,40f,20f))
    }
    @Test fun findSummaryNamesThePosition() {
        fun find(total: Long,position: Long=0,complete: Boolean=true)=TerminalFind("x",total,position,complete,emptyList()).summary()
        assertEquals(listOf("No matches","9 of 31","Searching"),listOf(find(0),find(31,9),find(3,complete=false)))
    }
}
