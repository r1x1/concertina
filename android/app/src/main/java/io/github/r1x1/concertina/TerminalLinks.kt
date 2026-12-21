package io.github.r1x1.concertina

import java.net.URI

internal data class TerminalLink(val row: Int,val start: Int,val end: Int,val url: String,val explicit: Boolean=false) {
    fun contains(column: Int)=column>=start && column<end
}

/** Each visible piece of a wrapped link keeps its own physical hit range. */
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
    private const val SOURCE_LOCATION="""(?::[0-9]+(?::[0-9]+)?|#L[0-9]+(?:-L?[0-9]+)?)"""
    private val candidate=Regex("""(?i)(["'`])(/[^\p{Cc}"'`]+?\.[\p{L}\p{N}]+$SOURCE_LOCATION?)\1|(?<![\p{L}\p{N}_@/])(?:https?://|www\.|file://)[^\s\p{Cc}<>"`“”]+|(?<![\p{L}\p{N}_@/:~])/(?=[\p{L}\p{N}_.@+~-])""")
    private val fileEnding=Regex("""\.[\p{L}\p{N}]+$SOURCE_LOCATION?(?![\p{L}\p{N}_@+~/%-]|\.[\p{L}\p{N}_.])""")
    private val location=Regex("""(?::([0-9]+)(?::[0-9]+)?|#L([0-9]+)(?:-L?([0-9]+))?)$""")
    private val temporaryName=Regex("""^/(?:var/)?tmp/[^/]+\.[a-zA-Z0-9]{6,16}$""")
    private val drivePath=Regex("""[A-Za-z]:[/\\]""")

    // Codex prints bare file names, including spaces. Stop at the first complete
    // file suffix, before a caption, the next absolute path or a shell argument.
    private fun barePath(text: CharSequence,start: Int): String? {
        var component=start+1
        var parentheses=0
        for(i in component until minOf(text.length,start+4096)) {
            val char=text[i]
            when {
                char=='.' && i>component && parentheses==0 -> {
                    val ending=fileEnding.matchAt(text,i)
                    if(ending!=null) return text.substring(start,ending.range.last+1)
                }
                char=='/' -> {
                    if(i==component || text[i-1]==' ') break
                    component=i+1
                }
                char==' ' -> if(i==component || text[i-1]==' ' || text.getOrNull(i+1)=='/' ||
                    text.getOrNull(i+1)=='-' || text.startsWith("www.",i+1,ignoreCase=true)) break
                char=='(' -> parentheses++
                char==')' && parentheses>0 -> parentheses--
                !char.isLetterOrDigit() && char !in "_.@+~-" && char.category!=CharCategory.NON_SPACING_MARK -> break
            }
        }
        return null
    }
    fun webUrl(value: String): String? {
        val normalized=if(value.startsWith("www.",true)) "https://$value" else value
        val uri=runCatching {URI(normalized)}.getOrNull() ?: return null
        return normalized.takeIf {(uri.scheme.equals("https",true) || uri.scheme.equals("http",true)) && !uri.host.isNullOrBlank()}
    }

    /** File links resolve on the terminal server and are never dispatched to Android as file URIs. */
    data class FileReference(val path: String,val line: Int?,val endLine: Int?=null) {
        fun url(): String {
            val anchor=line?.let {"L$it"+if(endLine==null) "" else "-L$endLine"}
            val uri = when {
                drivePath.matchesAt(path, 0) -> URI("file", "", "/" + path.replace('\\','/'), anchor)
                path.startsWith("\\\\") -> {
                    val share = path.drop(2).replace('\\','/')
                    val host = share.substringBefore('/').let { if (it.equals("wsl$", true)) "wsl.localhost" else it }
                    URI("file", host, "/" + share.substringAfter('/'), anchor)
                }
                else -> URI("file","",path,anchor)
            }
            return uri.toASCIIString()
        }
    }
    fun fileReference(value: String): FileReference? = resolveFile(value,location.find(value))

    // A program can open a real file called "report:12". Only an explicit
    // line fragment has special meaning outside terminal link detection.
    fun requestedFile(value: String): FileReference? =
        resolveFile(value,location.find(value)?.takeIf { it.value.startsWith('#') })

    private fun resolveFile(value: String,suffix: MatchResult?): FileReference? {
        val address=if(suffix==null) value else value.substring(0,suffix.range.first)
        var wsl = false
        val path=when {
            address.startsWith("/") -> address
            address.startsWith("file:/",true) -> {
                val uri=runCatching {URI(address)}.getOrNull() ?: return null
                if(uri.rawQuery!=null || uri.rawUserInfo!=null || uri.port!=-1 ||
                    (uri.rawAuthority!=null && uri.host==null)) return null
                wsl = uri.host.equals("wsl.localhost", true)
                uri.path ?: return null
            }
            else -> return null
        }
        if(!path.startsWith('/') || path.startsWith("//") || path.endsWith('/') ||
            path.any {it.isISOControl() || it=='\\'}) return null
        val line=suffix?.let {(it.groups[1] ?: it.groups[2])?.value?.toIntOrNull()}?.takeIf {it>0}
        val end=suffix?.groups?.get(3)?.value?.toIntOrNull()?.takeIf {line!=null && it>line}
        val remote = when {
            wsl -> {
                val parts = path.drop(1).split('/')
                if (parts.size < 2 || !parts.all(::safeComponent)) return null
                val root = runCatching { wslFilePath("/", parts.first()) }.getOrNull() ?: return null
                root + parts.drop(1).joinToString("\\")
            }
            !address.startsWith('/') && drivePath.matchesAt(path, 1) -> path.drop(1).replace('/','\\')
            else -> path
        }
        return FileReference(remote,line,end)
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
            // A terminal wrap keeps every character. For application-inserted
            // breaks only, remove right padding and the continuation indent.
            val indented=offset>0 && (source[offset-1].firstOrNull()?.attributes ?: 0) and WRAP==0
            if(indented) {
                while(text.lastOrNull()==' ') {
                    text.setLength(text.length-1)
                    positions.removeAt(positions.lastIndex)
                }
            }
            var column=if(indented) cells.first {it.width>0 && it.text.isNotBlank()}.x else 0
            fun append(value: String,start: Int,end: Int) {
                text.append(value);repeat(value.length) {positions.add(Position(row,start,end))}
            }
            for(cell in cells) {
                if(cell.width<=0 || cell.x<column || cell.x>=columns) continue
                // A missing cell, concealed text or OSC 8 label is a boundary, never a filename space.
                if(column<cell.x) append("\u0000",column,cell.x)
                append(if(cell.attributes and 16!=0 || cell.hyperlink!=null) "\u0000" else cell.text.ifEmpty {" "},cell.x,(cell.x+cell.width).coerceAtMost(columns))
                column=cell.x+cell.width
            }
        }
        val inferred=ArrayList<TerminalLink>()
        var previousStart=0
        var previousEnd=-1
        for(match in candidate.findAll(text)) {
            val quoted=match.groups[2]
            val start=quoted?.range?.first ?: match.range.first
            if(start<previousEnd) continue
            var value=if(match.value=="/") barePath(text,start) ?: continue else quoted?.value ?: match.value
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
            // Codex can render "/path/file (/path/file:42)". Give the label
            // the same location only when both inferred paths agree exactly.
            if(previousEnd>=0 && start==previousEnd+2 && text[previousEnd]==' ' && text[start-1]=='(' &&
                text.getOrNull(start+value.length)==')' && url.startsWith("file:") && "#L" in url &&
                inferred.last().url==url.substringBefore('#')) {
                for(i in previousStart until inferred.size) inferred[i]=inferred[i].copy(url=url)
            }
            previousStart=inferred.size
            previousEnd=start+value.length
            var index=start
            while(index<previousEnd) {
                val at=positions[index++]
                while(index<previousEnd && positions[index].row==at.row) index++
                inferred.add(TerminalLink(at.row,at.start,positions[index-1].end,url))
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
        private var groupEnds=IntArray(0)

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

        /** Codex also lays out paths itself, without a terminal wrap flag.
         * Join a path split near the margin only to an indented path fragment.
         * These boundaries apply to link detection only, never to text selection.
         */
        private fun fileContinues(screen: TerminalScreen,start: Int,row: Int): Boolean {
            val next=screen.lines.getOrNull(row+1) ?: return false
            val cells=screen.lines[row]
            // Almost every row starts at column zero. Reject it before scanning
            // any trailing blank cells in the previous row.
            val first=next.firstOrNull {it.width>0 && it.text.isNotBlank()} ?: return false
            if(first.x !in 1..12 || first.hyperlink!=null || first.attributes and (CONTINUATION or 16)!=0) return false
            val head=first.text.first()
            if(!head.isLetterOrDigit() && head !in "_.") return false
            val last=cells.lastOrNull {it.width>0 && it.text.isNotBlank()} ?: return false
            if(last.text!="/" && last.text!="-" && last.text!="_") return false
            if(last.x+last.width<screen.columns*2/3 || first.foreground!=last.foreground ||
                last.attributes and (WRAP or 16)!=0 || last.hyperlink!=null) return false
            // Look for the path that actually reaches the margin. An unrelated
            // file earlier on this line must not extend a URL across a hard break.
            var absolute=start<row
            for(i in cells.indices.reversed()) {
                val cell=cells[i]
                if(cell.x>=last.x || cell.width<=0) continue
                if(cell.hyperlink!=null || cell.attributes and 16!=0 || cell.text==":") return false
                if(cell.text=="/" && (i==0 || cells[i-1].text.isBlank() || cells[i-1].text in "(['\"`=")) {
                    absolute=true
                    break
                }
                if(cell.text.isBlank() && first.foreground==screen.foreground) return false
            }
            if(!absolute) return false
            for(cell in next) {
                if(cell.x<first.x || cell.width<=0) continue
                if(cell.hyperlink!=null || cell.attributes and 16!=0 || cell.foreground!=first.foreground) return false
                // Only cross word breaks when Codex styles the whole path as a unit.
                if(cell.text.isBlank() && first.foreground==screen.foreground) return false
                if(cell.text=="." || cell.text=="/") return true
            }
            return false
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
            val ends=IntArray(next.rows)
            var start=0
            while(start<next.rows) {
                var end=start
                while(wrapsIntoNextRow(next,end) || fileContinues(next,start,end)) end++
                ends[start]=end+1
                val clippedEnd=partialEnd(next,end)
                // The adjacent rows matter when a previously wrapped or clipped link becomes complete.
                if(previous!=null && previous.columns==next.columns && end<previous.rows &&
                    groupEnds[start]==end+1 &&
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
            frame=next;rows=result;groupEnds=ends;return rows
        }
    }
}
