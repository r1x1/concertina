package io.github.r1x1.concertina

import java.net.URI

internal data class TerminalLink(val row: Int,val start: Int,val end: Int,val url: String,val explicit: Boolean=false) {
    fun contains(column: Int)=column>=start && column<end
}

/** Links retain physical cell hit ranges while genuine soft wraps share one URL. */
internal object TerminalLinks {
    const val WRAP=1 shl 27
    const val CONTINUATION=1 shl 28
    const val ROW_METADATA=1 shl 29
    fun wrapsIntoNextRow(frame: TerminalScreen,row: Int): Boolean {
        val current=frame.lines.getOrNull(row)?.firstOrNull()?.attributes ?: return false
        val next=frame.lines.getOrNull(row+1)?.firstOrNull()?.attributes ?: return false
        return current and (ROW_METADATA or WRAP)==(ROW_METADATA or WRAP) &&
            next and (ROW_METADATA or CONTINUATION)==(ROW_METADATA or CONTINUATION)
    }
    private val candidate=Regex("""(?i)(["'`])(/[^\p{Cc}"'`]+?\.[\p{L}\p{N}]+)\1|(?<![\p{L}\p{N}_@/])(?:https?://|www\.|file://)[^\s\p{Cc}<>"`“”]+|(?<![\p{L}\p{N}_@/:~])/(?:[\p{L}\p{N}_.@+~-]+/)*[\p{L}\p{N}_.@+~-]+\.[\p{L}\p{N}]+(?::[0-9]+(?::[0-9]+)?|#L[0-9]+(?:-L?[0-9]+)?)?(?![\p{L}\p{N}_@+~/%-])""")
    private val location=Regex("""(?::([0-9]+)(?::[0-9]+)?|#L([0-9]+)(?:-L?([0-9]+))?)$""")
    private val temporaryName=Regex("""^/(?:var/)?tmp/[^/]+\.[a-zA-Z0-9]{6,16}$""")
    fun webUrl(value: String): String? {
        val normalized=if(value.startsWith("www.",true)) "https://$value" else value
        val uri=runCatching {URI(normalized)}.getOrNull() ?: return null
        return normalized.takeIf {(uri.scheme.equals("https",true) || uri.scheme.equals("http",true)) && !uri.host.isNullOrBlank()}
    }

    /** File links resolve on the terminal server and are never dispatched to Android as file URIs. */
    data class FileReference(val path: String,val line: Int?,val endLine: Int?=null) {
        fun url(): String {
            val anchor=line?.let {"L$it"+if(endLine==null) "" else "-L$endLine"}
            return URI("file","",path,anchor).toASCIIString()
        }
    }
    fun fileReference(value: String): FileReference? {
        val suffix=location.find(value)
        val address=if(suffix==null) value else value.substring(0,suffix.range.first)
        val path=when {
            address.startsWith("/") -> address
            address.startsWith("file:/",true) -> {
                val uri=runCatching {URI(address)}.getOrNull() ?: return null
                if(uri.rawQuery!=null || uri.rawUserInfo!=null || uri.port!=-1 ||
                    (uri.rawAuthority!=null && uri.host==null)) return null
                uri.path ?: return null
            }
            else -> return null
        }
        if(!path.startsWith('/') || path.startsWith("//") || path.endsWith('/') ||
            path.any {it.isISOControl() || it=='\\'}) return null
        val line=suffix?.let {(it.groups[1] ?: it.groups[2])?.value?.toIntOrNull()}?.takeIf {it>0}
        val end=suffix?.groups?.get(3)?.value?.toIntOrNull()?.takeIf {line!=null && it>line}
        return FileReference(path,line,end)
    }

    fun filePath(value: String): String?=fileReference(value)?.path

    fun openableUrl(value: String): String? {
        if(!value.startsWith('/') && !value.startsWith("file:/",true)) return webUrl(value)
        val file=fileReference(value) ?: return null
        return if(value.startsWith('/')) file.url() else value
    }

    private data class Position(val row: Int,val start: Int,val end: Int)
    /** Conservative allocation-free scan of the same logical text used below.
     * Keep state across wrapped rows/cells, but break it at gaps, hidden or OSC 8 cells.
     */
    private fun hasLinkPrefix(source: List<List<TerminalCell>>,columns: Int): Boolean {
        var tail=0L
        for(cells in source) {
            var column=0
            for(cell in cells) {
                if(cell.width<=0 || cell.x<column || cell.x>=columns) continue
                if(cell.x>column) tail=0L
                if(cell.attributes and 16!=0 || cell.hyperlink!=null || cell.text.isEmpty()) tail=0L
                else for(char in cell.text) {
                    val previous=(tail and 0xff).toInt().toChar()
                    if(char=='/' && !previous.isLetterOrDigit() && previous !in "_@/:~") return true
                    val code=when(char) {in 'A'..'Z'->char.code+32;in '\u0000'..'\u007f'->char.code;else->0}
                    tail=(tail shl 8) or code.toLong()
                    if(tail==0x68747470733a2f2fL || tail and 0x00ffffffffffffffL==0x687474703a2f2fL ||
                        tail and 0xffffffffL==0x7777772eL || tail and 0x00ffffffffffffffL==0x66696c653a2f2fL) return true
                }
                column=cell.x+cell.width
            }
        }
        return false
    }
    private fun detect(source: List<List<TerminalCell>>,firstRow: Int,columns: Int,partialStart: Boolean,partialEnd: Boolean): List<TerminalLink> {
        val explicit=ArrayList<TerminalLink>()
        var lastAddress: String?=null
        var resolved: String?=null
        source.forEachIndexed {offset,cells->
            val row=firstRow+offset
            for(cell in cells) {
                if(cell.width<=0 || cell.x<0 || cell.x>=columns || cell.attributes and 16!=0) continue
                val address=cell.hyperlink ?: continue
                // OSC 8 repeats the destination on every cell of the label.
                if(address!=lastAddress) {
                    lastAddress=address
                    resolved=openableUrl(address)
                }
                val uri=resolved ?: continue
                val previous=explicit.lastOrNull()
                if(previous!=null && previous.row==row && previous.end==cell.x && previous.url==uri)
                    explicit[explicit.lastIndex]=previous.copy(end=(cell.x+cell.width).coerceAtMost(columns))
                else explicit.add(TerminalLink(row,cell.x,(cell.x+cell.width).coerceAtMost(columns),uri,true))
            }
        }
        if(!hasLinkPrefix(source,columns)) return if(explicit.isEmpty()) emptyList() else explicit.sortedWith(compareBy({it.row},{it.start}))
        val text=StringBuilder();val positions=ArrayList<Position>()
        source.forEachIndexed {offset,cells->
            val row=firstRow+offset
            var column=0
            fun append(value: String,start: Int,end: Int) {
                text.append(value);repeat(value.length) {positions.add(Position(row,start,end))}
            }
            for(cell in cells) {
                if(cell.width<=0 || cell.x<column || cell.x>=columns) continue
                while(column<cell.x) {append(" ",column,column+1);column++}
                append(if(cell.attributes and 16!=0 || cell.hyperlink!=null) " " else cell.text.ifEmpty {" "},cell.x,(cell.x+cell.width).coerceAtMost(columns))
                column=cell.x+cell.width
            }
        }
        val inferred=ArrayList<TerminalLink>()
        for(match in candidate.findAll(text)) {
            val quoted=match.groups[2]
            val start=quoted?.range?.first ?: match.range.first
            var value=quoted?.value ?: match.value
            while(value.isNotEmpty()) {
                val last=value.last();val pair=when(last) {')'->'(';']'->'[';'}'->'{';else->null}
                if(last in ".,;!:'’" || (pair!=null && value.count {it==last}>value.count {it==pair})) value=value.dropLast(1) else break
            }
            // mktemp creates directories like /tmp/build.iHuuUUtg. A random
            // suffix alone is weak evidence for a file. Explicit links still win.
            if(quoted==null && temporaryName.matches(value) && value.substringAfterLast('.').any {it.isUpperCase()}) continue
            val url=openableUrl(value) ?: continue
            val first=positions[start];val last=positions[start+value.length-1]
            if(partialStart && first.row==firstRow && first.start==0) continue
            if(partialEnd && last.row==firstRow+source.lastIndex && last.end>=columns) continue
            for(index in start until start+value.length) {
                val at=positions[index];val previous=inferred.lastOrNull()
                if(previous!=null && previous.row==at.row && previous.url==url && at.start<=previous.end)
                    inferred[inferred.lastIndex]=previous.copy(end=maxOf(previous.end,at.end))
                else inferred.add(TerminalLink(at.row,at.start,at.end,url))
            }
        }
        return (explicit+inferred).sortedWith(compareBy({it.row},{it.start}))
    }
    fun row(cells: List<TerminalCell>,row: Int,columns: Int): List<TerminalLink> =
        detect(listOf(cells.sortedBy {it.x}),row,columns,false,false)

    /** Cache whole logical lines, so changed tails update unchanged URL prefixes. */
    class Index {
        private var frame: TerminalScreen?=null
        private var rows=emptyList<List<TerminalLink>>()

        private fun sameLinkCells(old: List<TerminalCell>,next: List<TerminalCell>): Boolean {
            if(old===next) return true
            if(old.size!=next.size) return false
            val linkFlags=ROW_METADATA or WRAP or CONTINUATION or 16
            for(i in old.indices) {
                val a=old[i];val b=next[i]
                if(a.x!=b.x || a.width!=b.width || (a.attributes xor b.attributes) and linkFlags!=0 ||
                    a.text!=b.text || a.hyperlink!=b.hyperlink) return false
            }
            return true
        }

        private fun partialEnd(screen: TerminalScreen,end: Int): Boolean {
            val flags=screen.lines[end].firstOrNull()?.attributes ?: 0
            return flags and WRAP!=0 || (flags and ROW_METADATA==0 &&
                screen.lines.getOrNull(end+1)?.firstOrNull {it.width>0 && it.x==0}?.text?.any {!it.isWhitespace()}==true)
        }

        fun update(next: TerminalScreen): List<List<TerminalLink>> {
            val previous=frame
            if(previous===next) return rows
            if(previous!=null && previous.columns==next.columns && previous.lines.size==next.lines.size &&
                (previous.lines===next.lines || next.lines.indices.all {previous.lines[it]===next.lines[it]})) {
                frame=next
                return rows
            }
            val result=MutableList<List<TerminalLink>>(next.rows) {emptyList()}
            var start=0
            while(start<next.rows) {
                var end=start
                while(wrapsIntoNextRow(next,end)) end++
                val clippedEnd=partialEnd(next,end)
                // The adjacent rows matter when a previously wrapped or clipped link becomes complete.
                if(previous!=null && previous.columns==next.columns && end<previous.rows &&
                    !wrapsIntoNextRow(previous,start-1) && !wrapsIntoNextRow(previous,end) &&
                    clippedEnd==partialEnd(previous,end) &&
                    (start..end).all {sameLinkCells(previous.lines[it],next.lines[it])}) {
                    for(row in start..end) result[row]=rows[row]
                } else {
                    val partialStart=(next.lines[start].firstOrNull()?.attributes ?: 0) and CONTINUATION!=0
                    val links=detect(next.lines.subList(start,end+1),start,next.columns,partialStart,clippedEnd)
                    if(end==start) result[start]=links
                    else if(links.isNotEmpty()) for((row,linksAtRow) in links.groupBy {it.row}) result[row]=linksAtRow
                }
                start=end+1
            }
            frame=next;rows=result;return rows
        }
    }
}
