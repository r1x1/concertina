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
}
