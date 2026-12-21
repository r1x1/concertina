package io.github.r1x1.concertina

private fun TerminalCell.hasVisibleText()=attributes and 16==0 && text.isNotEmpty() && text.codePointAt(0)!=0x10eeee

internal fun TerminalScreen.visibleText(): String {
    if(columns<=0 || rows<=0) return ""
    return TerminalSelection(this,0,0).apply {all()}.text()
}

/**
 * A selection over a frozen viewport. Coordinates are terminal cells, never UTF-16 offsets.
 * Rows count from the top of [frame], so an end that has scrolled away is negative or past the last row.
 */
class TerminalSelection(frame: TerminalScreen, column: Int, row: Int) {
    var frame=frame;private set
    data class Point(val column: Int,val row: Int): Comparable<Point> {
        override fun compareTo(other: Point): Int = compareValuesBy(this,other,Point::row,Point::column)
    }
    var anchor=point(column,row);private set
    var extent=anchor;private set
    val first: Point get()=minOf(anchor,extent)
    val last: Point get()=maxOf(anchor,extent)
    /** Everything in the terminal, including rows that have not been on screen. */
    var whole=false;private set
    val lineCount: Int get()=last.row-first.row+1
    val extendsOffScreen: Boolean get()=first.row<0 || last.row>=frame.rows
    // What each end showed when it was last visible. The engine checks it before copying.
    private var anchorText: String?=null
    private var extentText: String?=null
    private fun shownText(point: Point,seen: String?)=if(point.row in 0 until frame.rows) frame.rowText(point.row) else seen
    val firstText: String? get()=if(anchor<=extent) shownText(anchor,anchorText) else shownText(extent,extentText)
    val lastText: String? get()=if(anchor<=extent) shownText(extent,extentText) else shownText(anchor,anchorText)
    /** Continue over a newer view of the same terminal. Both ends stay on their text. */
    fun follow(next: TerminalScreen): Boolean {
        if(next.columns!=frame.columns) return false
        anchorText=shownText(anchor,anchorText);extentText=shownText(extent,extentText)
        val moved=(next.scroll.offset-frame.scroll.offset).toInt()
        anchor=anchor.copy(row=anchor.row-moved);extent=extent.copy(row=extent.row-moved)
        frame=next
        return true
    }
    private fun cell(point: Point)=frame.lines.getOrNull(point.row)?.firstOrNull {it.width>0 && point.column>=it.x && point.column<it.x+it.width}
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
        whole=false
        if(moveAnchor) anchor=point(column,row) else extent=point(column,row)
    }
    fun all() {
        whole=frame.scroll.available>0
        if(whole) {
            anchorText=null;extentText=null
            anchor=Point(0,-frame.scroll.offset.toInt())
            extent=Point(frame.columns-1,(frame.scroll.total-frame.scroll.offset).toInt()-1)
        } else {anchor=Point(0,0);extent=point(frame.columns-1,frame.rows-1)}
    }
    fun endColumn(point: Point)=point.column+(cell(point)?.width ?: 1)
    /** The part on screen. The engine supplies text beyond it. */
    fun text(): String = buildString {
        for(row in maxOf(first.row,0)..minOf(last.row,frame.rows-1)) {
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

/** Lines to scroll per step while a finger holds a selection handle at or past the edge. Farther is faster. */
internal fun selectionEdgeScroll(y: Float,top: Float,bottom: Float,cellHeight: Float): Int {
    val inside=cellHeight*.75f
    fun speed(distance: Float)=(1+(distance/cellHeight).toInt()).coerceAtMost(6)
    return when {
        cellHeight<=0f || bottom-top<cellHeight*3 -> 0
        y<top+inside -> -speed(top+inside-y)
        y>bottom-inside -> speed(y-(bottom-inside))
        else -> 0
    }
}
