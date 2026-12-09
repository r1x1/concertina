package io.github.r1x1.concertina

private fun TerminalCell.hasVisibleText()=attributes and 16==0 && text.isNotEmpty() && text.codePointAt(0)!=0x10eeee

internal fun TerminalScreen.visibleText(): String {
    if(columns<=0 || rows<=0) return ""
    return TerminalSelection(this,0,0).apply {all()}.text()
}

/** A frozen viewport selection. Coordinates are terminal cells, never UTF-16 offsets. */
class TerminalSelection(val frame: TerminalScreen, column: Int, row: Int) {
    data class Point(val column: Int,val row: Int): Comparable<Point> {
        override fun compareTo(other: Point): Int = compareValuesBy(this,other,Point::row,Point::column)
    }
    var anchor=point(column,row);private set
    var extent=anchor;private set
    val first: Point get()=minOf(anchor,extent)
    val last: Point get()=maxOf(anchor,extent)
    private fun cell(point: Point)=frame.lines[point.row].firstOrNull {it.width>0 && point.column>=it.x && point.column<it.x+it.width}
    private fun point(column: Int,row: Int): Point {
        val p=Point(column.coerceIn(0,frame.columns-1),row.coerceIn(0,frame.rows-1))
        return Point(cell(p)?.x ?: p.column,p.row)
    }
    fun word() {
        fun inWord(at: Point)=cell(at)?.let {it.hasVisibleText() && it.text.any {c->!c.isWhitespace()}}==true
        if(!inWord(anchor)) return
        while(true) {
            val previous=when {
                anchor.column>0 -> point(anchor.column-1,anchor.row)
                TerminalLinks.wrapsIntoNextRow(frame,anchor.row-1) -> point(frame.columns-1,anchor.row-1)
                else -> break
            }
            if(!inWord(previous)) break
            anchor=previous
        }
        while(true) {
            val column=endColumn(extent)
            val next=when {
                column<frame.columns -> point(column,extent.row)
                TerminalLinks.wrapsIntoNextRow(frame,extent.row) -> point(0,extent.row+1)
                else -> break
            }
            if(!inWord(next)) break
            extent=next
        }
    }
    fun move(column: Int,row: Int,moveAnchor: Boolean=false) {
        if(moveAnchor) anchor=point(column,row) else extent=point(column,row)
    }
    fun all() {anchor=Point(0,0);extent=point(frame.columns-1,frame.rows-1)}
    fun endColumn(point: Point)=point.column+(cell(point)?.width ?: 1)
    fun text(): String = buildString {
        for(row in first.row..last.row) {
            val start=if(row==first.row) first.column else 0
            val end=if(row==last.row) endColumn(last)-1 else frame.columns-1
            val result=StringBuilder();var column=start
            for(c in frame.lines[row]) {
                if(c.width==0 || c.x+c.width<=start || c.x>end) continue
                if(c.x>column) result.append(" ".repeat(c.x-column))
                if(c.hasVisibleText()) result.append(c.text) else repeat(c.width) {result.append(' ')}
                column=c.x+c.width
            }
            val wraps=row<last.row && TerminalLinks.wrapsIntoNextRow(frame,row)
            if(column<=end && end<frame.columns-1 && !wraps) result.append(" ".repeat(end-column+1))
            if(end>=frame.columns-1 && !wraps) append(result.trimEnd()) else append(result)
            if(row<last.row && !wraps) append('\n')
        }
    }.trimEnd('\n')
}
