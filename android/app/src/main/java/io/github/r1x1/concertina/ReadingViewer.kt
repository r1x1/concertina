package io.github.r1x1.concertina

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.*

private data class ReadingResult(val page: Int,val row: Int)

private fun OfficeReading.sectionAt(position: Int): Int {
    val result=outline.binarySearchBy(position) {it.position}
    return if(result>=0) result else -result-2
}

private suspend fun OfficeReading.find(query: String)=buildList {
    for((page,blocks) in pages.withIndex()) {
        for((row,block) in blocks.withIndex()) {
            if(row%256==0) currentCoroutineContext().ensureActive()
            val found=when(block) {
                is ReadingBlock.Paragraph -> block.content.text.contains(query,ignoreCase=true)
                is ReadingBlock.Row -> block.table.cells[block.index].any {it.contains(query,true)}
                is ReadingBlock.Picture -> false
            }
            if(found) add(ReadingResult(page,row))
        }
    }
}

@Composable internal fun ReadingViewer(file: ViewerFile,archive: PreviewArchive,book: OfficeReading) {
    val pager=rememberPagerState {book.pages.size}
    val firstPage=rememberLazyListState()
    val scope=rememberCoroutineScope()
    var overview by remember {mutableStateOf<Int?>(null)}
    val pictures=remember(archive) {archive.members.associateBy {it.path}}
    var selected by remember {mutableStateOf<ArchiveMember?>(null)}
    var search by remember {mutableStateOf(false)}
    var query by remember {mutableStateOf("")}
    var index by remember {mutableIntStateOf(0)}
    val settings=LocalFileHandling.current
    val change=LocalChangeFileHandling.current
    val size=settings.documentSize(book.slides)
    val filter=query
    val results=key(filter) {
        produceState<List<ReadingResult>?>(null) {
            if(filter.isNotBlank()) {
                delay(110)
                value=withContext(Dispatchers.Default) {book.find(filter)}
            }
        }.value
    }
    val result=results?.getOrNull(index)
    LaunchedEffect(result) {if(result!=null) pager.scrollToPage(result.page)}
    Column(Modifier.fillMaxSize()) {
        if(search) {
            val count=results?.size ?: 0
            val label=when {
                filter.isBlank() -> ""
                results==null -> "…"
                count==0 -> "No results"
                else -> "${index+1} / $count"
            }
            ViewerFind(query,{index=0;query=it},label,{index=0;query="";search=false},count>0,
                {if(count>0) index=(index+it+count)%count},"Find in document")
        } else {
            val kind=if(book.slides) "PowerPoint" else "Word"
            val browse=if(book.slides) "Browse slides" else "Table of contents"
            ViewerHeader(file,"$kind · Reading view",compactDetail="Reading view",
                mode=if(book.outline.size>1) ViewerAction(ChromeIcon.GRID,browse) {
                    overview=if(book.slides) pager.currentPage else firstPage.firstVisibleItemIndex
                } else null,
                tool=ViewerAction.search("Find in document") {search=true})
        }
        HorizontalPager(pager,Modifier.weight(1f).fillMaxWidth(),pageSpacing=16.dp) {page->
            val blocks=book.pages[page]
            val list=if(page==0) firstPage else rememberLazyListState()
            val tables=remember(blocks) {mutableMapOf<ReadingTable,ScrollState>()}
            LaunchedEffect(result) {
                if(result?.page==page) list.scrollToItem(result.row,-list.layoutInfo.viewportSize.height/5)
            }
            if(blocks.isEmpty()) {
                Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                    Text(if(book.slides) "No readable content on this slide" else "Empty document",style=SettingsType.body)
                }
            } else BoxWithConstraints(Modifier.fillMaxSize(),contentAlignment=Alignment.TopCenter) {
                val width=minOf(maxWidth,720.dp)
                val margin=if(width>=500.dp) 32.dp else 20.dp
                LazyColumn(Modifier.width(width).fillMaxHeight(),state=list,contentPadding=PaddingValues(vertical=18.dp),
                    verticalArrangement=if(book.slides && !search) Arrangement.Center else Arrangement.Top) {
                    items(blocks.size) {row->
                        val active=result?.page==page && result.row==row
                        val background=if(active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
                        val layout=Modifier.fillMaxWidth().background(background).padding(horizontal=margin)
                        when(val block=blocks[row]) {
                            is ReadingBlock.Paragraph -> ReadingParagraph(block,layout,size,filter,row==0)
                            is ReadingBlock.Picture -> {
                                val member=pictures[block.path]
                                if(member!=null) ReadingPicture(layout,archive,member) {selected=member}
                            }
                            is ReadingBlock.Row -> {
                                val table=block.table
                                val scroll=tables.getOrPut(table) {ScrollState(0)}
                                val cellWidth=maxOf(104.dp,(width-margin*2)/table.columns)
                                val color=when {
                                    active -> background
                                    block.index==0 -> MaterialTheme.colorScheme.surfaceContainerHigh
                                    block.index%2==0 -> MaterialTheme.colorScheme.surfaceContainerLow
                                    else -> MaterialTheme.colorScheme.surface
                                }
                                Row(layout.horizontalScroll(scroll).background(color)) {
                                    val values=table.cells[block.index]
                                    for(i in 0 until table.columns) SelectionContainer {
                                        Text(mark(AnnotatedString(values.getOrNull(i).orEmpty()),filter),
                                            Modifier.width(cellWidth).padding(horizontal=9.dp,vertical=8.dp),
                                            style=SettingsType.body.copy(fontSize=(size-2).coerceAtLeast(ViewerTextSizes.first).sp,lineHeight=(size*1.35f).sp),
                                            fontWeight=if(block.index==0) FontWeight.SemiBold else FontWeight.Normal)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val paginated=book.slides && book.pages.size>1
        val options: @Composable ()->Unit={
            val offset=documentSizeOffset(book.slides)
            ReadingOptions(size,{change(settings.copy(readingSize=it-offset))},minimum=ViewerTextSizes.first+offset,
                top={if(paginated) pager.requestScrollToPage(0) else firstPage.requestScrollToItem(0)},
                bottom={if(paginated) pager.requestScrollToPage(book.pages.lastIndex)
                    else firstPage.requestScrollToItem(book.pages.first().lastIndex.coerceAtLeast(0))})
        }
        if(paginated) {
            PageNavigation(pager,"slide",options) {overview=pager.currentPage}
        } else if(!search) ViewerFooter {
            if(!book.slides && book.outline.size>1) {
                val section by remember(book,firstPage) {derivedStateOf {book.sectionAt(firstPage.firstVisibleItemIndex)}}
                TextButton(onClick={overview=firstPage.firstVisibleItemIndex},
                    modifier=Modifier.weight(1f).semantics {contentDescription="Go to section"},
                    contentPadding=PaddingValues(horizontal=12.dp)) {
                    Text(book.outline.getOrNull(section)?.title ?: "Contents",Modifier.weight(1f,fill=false),
                        style=SettingsType.section,maxLines=1,overflow=TextOverflow.Ellipsis)
                    Spacer(Modifier.width(6.dp))
                    ChromeSymbol(ChromeIcon.CHEVRON,Modifier.size(16.dp),MaterialTheme.colorScheme.primary)
                }
            } else {
                Text(if(book.slides) "Slide 1 / 1" else file.size,Modifier.weight(1f).padding(horizontal=12.dp),
                    style=SettingsType.section,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            options()
        }
    }
    overview?.let {position->
        ReadingOutline(book,position,{overview=null}) {
            overview=null
            scope.launch {if(book.slides) pager.scrollToPage(it) else firstPage.scrollToItem(it)}
        }
    }
    selected?.let {member->ArchiveEntry(file,archive,member) {selected=null}}
}

@Composable private fun ReadingOutline(book: OfficeReading,position: Int,close: ()->Unit,choose: (Int)->Unit) {
    val current=book.sectionAt(position)
    val list=rememberLazyListState((current-2).coerceAtLeast(0))
    val colors=MaterialTheme.colorScheme
    AlertDialog(onDismissRequest=close,title={Text(if(book.slides) "Slides" else "Contents",style=SettingsType.title)},
        text={
            LazyColumn(Modifier.fillMaxWidth(),state=list) {
                items(book.outline.size) {index->
                    val section=book.outline[index]
                    Row(Modifier.fillMaxWidth()
                        .background(if(index==current) colors.secondaryContainer else Color.Transparent,MaterialTheme.shapes.medium)
                        .clickable {choose(section.position)}.heightIn(min=52.dp).padding(10.dp),
                        verticalAlignment=Alignment.CenterVertically) {
                        if(book.slides) Text((index+1).toString(),Modifier.width(38.dp),
                            style=SettingsType.paneDetail.copy(fontFamily=MonoUi),color=colors.primary)
                        Text(section.title,style=SettingsType.body,maxLines=2,overflow=TextOverflow.Ellipsis)
                    }
                }
            }
        },confirmButton={TextButton(onClick=close) {Text("Close")}})
}

@Composable private fun ReadingParagraph(
    block: ReadingBlock.Paragraph,modifier: Modifier,size: Int,filter: String,first: Boolean,
) {
    val colors=MaterialTheme.colorScheme
    val heading=block.style==ReadingStyle.TITLE || block.style==ReadingStyle.HEADING
    val scale=when(block.style) {
        ReadingStyle.TITLE -> 1.8f
        ReadingStyle.HEADING -> 1.3f
        ReadingStyle.CAPTION -> .92f
        else -> 1f
    }
    val font=scale*size
    val top=if(heading && !first) 16.dp else 0.dp
    val bullet=block.style==ReadingStyle.BULLET
    Row(modifier.padding(top=top,bottom=if(bullet) 6.dp else 12.dp)) {
        if(bullet) Text("•",Modifier.width(22.dp),fontSize=font.sp,lineHeight=(font*1.52f).sp,color=colors.primary)
        SelectionContainer {
            Text(mark(block.content,filter),
                style=SettingsType.body.copy(fontSize=font.sp,lineHeight=(font*if(heading) 1.22f else 1.52f).sp,
                    fontWeight=if(heading) FontWeight.Bold else FontWeight.Normal),
                color=if(block.style==ReadingStyle.CAPTION) colors.onSurfaceVariant else colors.onSurface)
        }
    }
}

@Composable private fun mark(text: AnnotatedString,filter: String): AnnotatedString {
    if(filter.isBlank()) return text
    val colors=MaterialTheme.colorScheme
    return remember(text,filter,colors) {
        val output=AnnotatedString.Builder(text)
        val style=SpanStyle(color=colors.onPrimary,background=colors.primary)
        var start=0
        repeat(256) {
            val i=text.text.indexOf(filter,start,ignoreCase=true)
            if(i<0) return@remember output.toAnnotatedString()
            start=i+filter.length
            output.addStyle(style,i,start)
        }
        output.toAnnotatedString()
    }
}

@Composable private fun ReadingPicture(modifier: Modifier,archive: PreviewArchive,member: ArchiveMember,open: ()->Unit) {
    val result by produceState<Result<Bitmap?>?>(null,member) {
        value=withContext(Dispatchers.IO) {runCatching {decodeThumbnail(archive.thumbnailData(member))}}
    }
    val picture=result?.getOrNull()
    Box(modifier.padding(bottom=12.dp).clickable(onClick=open),contentAlignment=Alignment.Center) {
        when {
            result==null -> CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp))
            picture==null -> Text(member.name,Modifier.padding(12.dp),color=MaterialTheme.colorScheme.primary)
            else -> Image(remember(picture) {picture.asImageBitmap()},member.name,
                Modifier.fillMaxWidth().heightIn(max=360.dp).aspectRatio(picture.width.toFloat()/picture.height))
        }
    }
}
