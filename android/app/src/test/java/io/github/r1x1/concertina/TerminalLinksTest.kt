package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class TerminalLinksTest {
    private fun cells(text: String)=text.mapIndexed {i,c->TerminalCell(i,0,c.toString(),-1,0,0,1)}
    private fun links(text: String)=TerminalLinks.row(cells(text),0,200)
    private fun transcript(vararg lines: String,columns: Int=62): TerminalScreen {
        val content=lines.flatMapIndexed {row,text->
            cells(text.padEnd(columns)).map {it.copy(y=row,attributes=TerminalLinks.ROW_METADATA)}
        }
        return TerminalScreen(columns,lines.size,null,null,-1,0,content)
    }
    @Test fun unquotedFileNamesIncludeSpacesButStopAtTheExtensionAndLocation() {
        val path="/tmp/rex-links-5DghkQ/Build Files/Color Bars.webp"
        val line="• $path — tap to preview"
        val link=links(line).single()
        assertEquals(path,TerminalLinks.filePath(link.url))
        assertEquals(path,line.substring(link.start,link.end))
        assertTrue(link.contains(line.indexOf(" Bars")))
        val file="/home/李/Build Output/Screen Shot (2).png"
        assertEquals(TerminalLinks.FileReference(file,14,20),
            TerminalLinks.fileReference(links("See $file#L14-L20.").single().url))
        assertEquals(listOf("/tmp/a.txt",path,"/tmp/b.csv"),links("/tmp/a.txt and $path /tmp/b.csv")
            .map {TerminalLinks.filePath(it.url)})
        assertEquals(path,TerminalLinks.filePath(TerminalLinks.Index().update(wrapped(path,17)).flatten().first().url))
    }
    @Test fun codexIndentedWrapLinksOnlyTheVisiblePathOnBothRowsAndInvalidatesBothHalves() {
        val prefix="/tmp/rex-links-5DghkQ/artifacts/android/preview/long-path/"
        val suffix="scroll-and-tap/portrait.jpg"
        val frame=transcript("• $prefix","  $suffix","Other text")
        val index=TerminalLinks.Index()
        val found=index.update(frame)
        assertEquals(listOf(2 to 2+prefix.length,2 to 2+suffix.length),found.flatten().map {it.start to it.end})
        for(link in found.flatten()) assertEquals(prefix+suffix,TerminalLinks.filePath(link.url))
        assertFalse(found[1].single().contains(1))
        val changed=transcript("• $prefix","  scroll-and-tap/other.jpg","Other text")
        val updated=changed.copy(lines=listOf(frame.lines[0],changed.lines[1],frame.lines[2]))
        assertEquals(prefix+"scroll-and-tap/other.jpg",TerminalLinks.filePath(index.update(updated)[0].single().url))
        val blank=transcript("• $prefix","","Other text")
        assertTrue(index.update(blank).flatten().isEmpty())
        assertEquals(found,index.update(frame))
        assertTrue(index.update(transcript("","  $suffix")).flatten().isEmpty())
    }
    @Test fun aRepeatedCodexDestinationPreservesTheLineNumberOnTheLabelAndContinuation() {
        val root="/tmp/rex-links-5DghkQ/"
        val path=root+"full.log"
        val first="• $path ($root"
        val last="  full.log:105001):105001 — 150,001 lines"
        val rows=TerminalLinks.Index().update(transcript(first,last))
        assertEquals(2,rows[0].size)
        assertTrue(rows[1].any {it.contains(3)})
        assertFalse(rows[0].any {it.contains(first.indexOf('('))})
        for(link in rows.flatten()) assertEquals(TerminalLinks.FileReference(path,105001),TerminalLinks.fileReference(link.url))
        assertEquals(listOf("/tmp/a.kt","/tmp/b.kt"),links("/tmp/a.kt (/tmp/b.kt:9)").map {TerminalLinks.filePath(it.url)})
    }
    @Test fun unrelatedRowsGapsAndHiddenTextDoNotGetJoinedIntoFileLinks() {
        val prefix="/tmp/rex-links-5DghkQ/artifacts/android/preview/long-path/"
        val index=TerminalLinks.Index()
        for(line in listOf("  Read the output.","  • /tmp/new.jpg","  /tmp/new.jpg","unrelated.jpg","  See also example.org")) {
            assertTrue(line,index.update(transcript("• $prefix",line))[0].isEmpty())
        }
        assertTrue(index.update(transcript("• /tmp/","  unrelated.jpg")).flatten().isEmpty())
        assertTrue(links("run /tmp/build then see https://example.com").none {TerminalLinks.filePath(it.url)!=null})
        assertEquals("https://www.example.com",links("/tmp/out see www.example.com").single().url)
        assertTrue(links("/tmp/out -o file.png").isEmpty())
        assertTrue(links("/tmp/build/ see results.txt").isEmpty())
        val text=cells("/tmp/prefix image.png")
        assertTrue(TerminalLinks.row(text.map {if(it.x==11) it.copy(attributes=16) else it},0,50).isEmpty())
        assertTrue(TerminalLinks.row(text.filter {it.x!=11},0,50).isEmpty())
    }
    @Test fun aFileEarlierOnTheRowDoesNotLetAHardBreakExtendAWebAddress() {
        val url="https://example.org/images/large/outputs/"
        val frame=transcript("/tmp/a.txt $url","  next/file.png")
        val rows=TerminalLinks.Index().update(frame)
        assertEquals(listOf("file:///tmp/a.txt",url),rows.flatten().map {it.url})
    }
    @Test fun coloredWrappedFileNamesCanContainSpacesAndStopAtAnUnstyledCaption() {
        val prefix="/tmp/rex-links-5DghkQ/artifacts/android/preview/long-path/"
        val frame=transcript("• $prefix","  Color Bars.webp — shows colors")
        val colored=frame.lines.map {row->row.map {cell->
            if(cell.x>=2 && (cell.y==0 || cell.x<17)) cell.copy(foreground=123) else cell
        }}
        val rows=TerminalLinks.Index().update(frame.copy(lines=colored,cells=colored.flatten()))
        assertEquals(2,rows.flatten().size)
        assertEquals(prefix+"Color Bars.webp",TerminalLinks.filePath(rows[1].single().url))
        assertEquals(17,rows[1].single().end)
    }
    @Test fun webLinksKeepPathsQueriesFragmentsAndLocalAddresses() {
        val urls=listOf("https://github.com/a/b?q=x&y=2#readme","http://localhost:8080/path","http://100.64.0.1:3000/","http://[::1]:8080/","https://example.com/λ")
        assertEquals(urls,links(urls.joinToString(" ")).map {it.url})
    }
    @Test fun punctuationAndMarkdownDoNotBecomePartOfTheUrl() {
        assertEquals(listOf("https://example.com/a_(b)","https://example.com/x","https://www.example.com"),
            links("(https://example.com/a_(b)). [docs](https://example.com/x), 'www.example.com'").map {it.url})
    }
    @Test fun onlyWebSchemesWithHostsAreOpened() {
        for(value in listOf("javascript:alert(1)","file:///etc/passwd","intent://example.com","https://","https://example.com/%zz"))
            assertNull(value,TerminalLinks.webUrl(value))
        assertTrue(links("nothttps://example.com ftp://www.example.com user@www.example.com").isEmpty())
    }
    @Test fun terminalFileLinksKeepTheirRemotePathAcrossOsc8AndSoftWraps() {
        val path="/Users/alex/project/dist/Concertina-arm64-release.apk"
        val file="file://mac/Users/alex/Build%20Artifacts/Concertina.apk#L1"
        val osc=cells("Signed APK").map {it.copy(hyperlink=file)}
        assertEquals(file,TerminalLinks.row(osc,0,200).single().url)
        assertEquals("/Users/alex/Build Artifacts/Concertina.apk",TerminalLinks.filePath(file))
        assertEquals(path,TerminalLinks.filePath(links("APK ($path).").single().url))
        val wrapped=TerminalLinks.Index().update(wrapped(path,18)).flatten()
        assertEquals(listOf(path),wrapped.mapNotNull {TerminalLinks.filePath(it.url)}.distinct())
        assertNull(TerminalLinks.filePath("file:///tmp/a%00.apk"))
        assertNull(TerminalLinks.filePath("file://user@other/tmp/file.apk"))
        assertNull(TerminalLinks.filePath("https://example.com/download.apk"))
        assertTrue(links("ftp://example.com/report.pdf").isEmpty())
    }
    @Test fun temporaryDirectoriesAreNotMistakenForDownloads() {
        val dir="/tmp/file-links.iHuuUUtg"
        assertTrue(links("export b=$dir src=android/app").isEmpty())
        assertEquals("$dir/example.txt",TerminalLinks.filePath(links("$dir/example.txt").single().url))
        assertEquals("/tmp/photo.JPEG",TerminalLinks.filePath(links("/tmp/photo.JPEG").single().url))
        assertNull(TerminalLinks.openableUrl("file:////remote/share/test.png"))
    }
    @Test fun quotedPathsAndSourceLocationsStayIntact() {
        val quoted=links("see \"/tmp/Build Files/moss.png\" here").single()
        assertEquals(5,quoted.start)
        assertEquals("/tmp/Build Files/moss.png",TerminalLinks.filePath(quoted.url))
        for(suffix in listOf(":27",":27:3","#L27","#L27-L23")) {
            val file=TerminalLinks.fileReference(links("/home/me/main.rs$suffix").single().url)
            assertEquals(TerminalLinks.FileReference("/home/me/main.rs",27),file)
        }
        val range=links("/home/me/main.rs#L27-L32").single().url
        assertEquals(TerminalLinks.FileReference("/home/me/main.rs",27,32),TerminalLinks.fileReference(range))
        val spaced=TerminalLinks.FileReference("/tmp/Build Files/a#b.kt",9,14)
        assertEquals(spaced,TerminalLinks.fileReference(links(spaced.url()).single().url))
        val explicit=cells("Image").map {it.copy(hyperlink="/tmp/a b.png")}
        assertEquals("/tmp/a b.png",TerminalLinks.filePath(TerminalLinks.row(explicit,0,40).single().url))
        assertEquals("/tmp/a#b.png",TerminalLinks.filePath("file:///tmp/a%23b.png#L13"))
    }
    @Test fun sparseAndWideCellsKeepAccurateTapColumns() {
        val prefix=listOf(TerminalCell(0,0,"🦖",-1,0,0,2),TerminalCell(1,0,"",-1,0,0,0))
        val url="https://example.com"
        val link=TerminalLinks.row(prefix+cells(url).map {it.copy(x=it.x+4)},0,100).single()
        assertEquals(4,link.start);assertEquals(4+url.length,link.end)
        assertFalse(link.contains(3));assertTrue(link.contains(4));assertFalse(link.contains(link.end))
    }
    @Test fun hiddenTextAndGapsAreNotClickable() {
        assertTrue(TerminalLinks.row(cells("https://example.com").map {it.copy(attributes=16)},0,100).isEmpty())
        val row=cells("https://example.com")
        val link=TerminalLinks.row(row,0,100).single()
        assertEquals("https://example.com",link.url)
        assertFalse(link.contains(90))
    }
    @Test fun osc8LabelsUseStoredDestinationAndOverrideVisibleUrlText() {
        val row=cells("https://shown.example").map {it.copy(hyperlink="https://actual.example/docs")}
        val link=TerminalLinks.row(row,0,100).single()
        assertEquals("https://actual.example/docs",link.url);assertTrue(link.explicit)
        assertEquals(0,link.start);assertEquals(row.size,link.end)
        assertTrue(TerminalLinks.row(row.map {it.copy(hyperlink="javascript:alert(1)")},0,100).isEmpty())
        assertTrue(TerminalLinks.row(row.map {it.copy(attributes=16)},0,100).isEmpty())
    }

    private fun wrapped(text: String,columns: Int): TerminalScreen {
        val count=(text.length+columns-1)/columns
        val cells=text.mapIndexed {i,c->
            val row=i/columns
            TerminalCell(i%columns,row,c.toString(),-1,0,TerminalLinks.ROW_METADATA or
                (if(row<count-1) TerminalLinks.WRAP else 0) or (if(row>0) TerminalLinks.CONTINUATION else 0),1)
        }
        return TerminalScreen(columns,count,null,null,-1,0,cells)
    }
    @Test fun trueSoftWrappedUrlsHaveOneDestinationAndPhysicalHitRanges() {
        val url="https://example.com/path/to/docs?q=one&next=two#here"
        val frame=wrapped("see: $url",12)
        val rows=TerminalLinks.Index().update(frame)
        assertEquals(listOf(url),rows.flatten().map {it.url}.distinct())
        assertTrue(rows[0].single().start==5);assertEquals(0,rows[1].single().start)
        assertTrue(rows.last().single().contains((5+url.length-1)%12))
    }
    @Test fun hardNewlinesAndIncompleteViewportFragmentsAreNotJoined() {
        val complete=wrapped("https://example.com/abc",12)
        val clipped=complete.copy(rows=1,cells=complete.lines[0],lines=listOf(complete.lines[0]))
        assertTrue(TerminalLinks.Index().update(clipped).flatten().isEmpty())
        val first="https://example.com/a";val second="different"
        val cells=(first.mapIndexed {i,c->TerminalCell(i,0,c.toString(),-1,0,TerminalLinks.ROW_METADATA,1)}+
            second.mapIndexed {i,c->TerminalCell(i,1,c.toString(),-1,0,TerminalLinks.ROW_METADATA,1)})
        val rows=TerminalLinks.Index().update(TerminalScreen(first.length,2,null,null,-1,0,cells))
        assertEquals(first,rows[0].single().url);assertTrue(rows[1].isEmpty())
    }
    @Test fun prefixPrecheckKeepsUppercaseAndPrefixesSplitAcrossWrappedRows() {
        for(url in listOf("HTTP://EXAMPLE.COM/a","HTTPS://example.com/path","www.example.com/docs")) {
            for(columns in 1..9) {
                val found=TerminalLinks.Index().update(wrapped(url,columns)).flatten().map {it.url}.distinct()
                assertEquals("$url wrapped at $columns",listOf(if(url.startsWith("www.")) "https://$url" else url),found)
            }
        }
    }
    @Test fun prefixPrecheckDoesNotBridgeHiddenCellsOrSparseGaps() {
        val row=cells("https://example.com")
        assertTrue(TerminalLinks.row(row.mapIndexed {i,c->if(i==2)c.copy(attributes=16)else c},0,100).isEmpty())
        assertTrue(TerminalLinks.row(row.mapIndexed {i,c->if(i>=2)c.copy(x=c.x+1)else c},0,100).isEmpty())
        val plain=cells("compiler ready www elsewhere http status ok")
        assertTrue(TerminalLinks.row(plain,0,100).isEmpty())
    }
    @Test fun plainOsc8LabelsStayClickableWithoutAnyVisibleWebPrefix() {
        val row=cells("Docs").map {it.copy(hyperlink="https://example.com/docs")}
        val result=TerminalLinks.row(row,0,100).single()
        assertEquals("https://example.com/docs",result.url);assertTrue(result.explicit)
    }

    @Test fun changingWrappedTailUpdatesUnchangedPrefixLinks() {
        val first=wrapped("https://example.com/aaaa",12);val next=wrapped("https://example.com/bbbb",12)
        val lines=next.lines.toMutableList();lines[0]=first.lines[0]
        val second=next.copy(lines=lines,cells=lines.flatten());val index=TerminalLinks.Index()
        assertEquals("https://example.com/aaaa",index.update(first)[0].single().url)
        assertSame(first.lines[0],second.lines[0])
        assertEquals("https://example.com/bbbb",index.update(second)[0].single().url)
    }
    @Test fun cursorOnlyUpdatesKeepTheExistingLinkIndex() {
        val frame=wrapped("https://example.com/long-path",6)
        val index=TerminalLinks.Index()
        val links=index.update(frame)
        assertSame(links,index.update(frame.copy(cursorX=2,cursorY=0,lines=frame.lines.toList())))
    }
    @Test fun repaintReusesLinkRangesUntilTextOrConcealmentChanges() {
        val frame=wrapped("https://example.com/long",10)
        val index=TerminalLinks.Index()
        val original=index.update(frame)
        val colored=frame.lines.map {row->row.map {it.copy(foreground=123,background=456,attributes=it.attributes or 1)}}
        val repainted=frame.copy(cells=colored.flatten(),lines=colored)
        val reused=index.update(repainted)
        for(row in original.indices) assertSame(original[row],reused[row])
        val hidden=colored.map {row->row.map {it.copy(attributes=it.attributes or 16)}}
        assertTrue(index.update(repainted.copy(cells=hidden.flatten(),lines=hidden)).flatten().isEmpty())
    }
    @Test fun legacyLinkAtRightEdgeDependsOnFollowingRow() {
        val url="https://example.com"
        val first=cells(url)
        val index=TerminalLinks.Index()
        val frame=TerminalScreen(url.length,2,null,null,-1,0,first)
        assertEquals(url,index.update(frame)[0].single().url)
        val next=listOf(first,listOf(TerminalCell(0,1,"x",-1,0,0,1)))
        assertTrue(index.update(frame.copy(cells=next.flatten(),lines=next))[0].isEmpty())
        assertEquals(url,index.update(frame)[0].single().url)
    }

}
