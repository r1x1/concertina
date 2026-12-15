package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class PreviewTableTest {
    @Test fun quotedLinesEscapedQuotesAndTrailingBlankCellsSurvive() {
        val table=parseTable("name,info,value\r\n\"A, B\",\"blue\n\"\"green\"\"\",\r\nC,,3",',')!!
        assertEquals(3,table.records.size)
        assertEquals(3,table.columns)
        assertTrue(table.hasHeader)
        assertEquals(listOf("A, B","blue\n\"green\"",""),table.records[1])
        assertEquals(listOf("C","","3"),table.records.last())
        assertEquals("name",table.columnName(0,true))
        assertEquals("Column 1",table.columnName(0,false))
        assertNull(parseTable("x,\"open",','))
        val wide=parseTable("x,".repeat(128)+"last",',')!!
        assertEquals(129,wide.columns)
        assertEquals("last",wide.columnName(128,true))
        val budget=PreviewBudget(100)
        assertFalse(budget.reserve(Long.MAX_VALUE))
        assertTrue(budget.reserve(100))
        assertFalse(budget.reserve(1))
    }

    @Test fun naturalOrderSkipsOnlyTheHeaderAndHandlesEmptySheets() {
        val table=PreviewTable(List(200_000) {emptyList()},1)
        val rows=table.order(true,"",-1,false)
        assertEquals(199_999,rows.size)
        assertEquals(1,rows.first())
        assertEquals(199_999,rows.last())
        assertTrue(PreviewTable(emptyList(),1).order(true,"",-1,false).isEmpty())
    }

    @Test fun numericSortingFilteringAndHeaderToggleDoNotChangeSourceOrder() {
        val table=parseTable("n\tlabel\n10\tGreen\n2\tBlue\n1\tgreen", '\t')!!
        assertEquals(listOf(3,2,1),table.order(true,"",0,false))
        assertEquals(listOf(1,3),table.order(true,"green",0,true))
        assertEquals(listOf(0,1,2,3),table.order(false,"",-1,false))
        assertFalse(parseTable("24,5\n92,4",',')!!.hasHeader)
    }
}
