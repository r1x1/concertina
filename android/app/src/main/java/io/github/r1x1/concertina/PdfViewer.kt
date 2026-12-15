package io.github.r1x1.concertina

import android.graphics.Bitmap
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable internal fun PdfViewer(file: ViewerFile,pdf: FilePreview.Pdf) {
    val pager=rememberPagerState {pdf.pages}
    var reading by remember {mutableStateOf(false)}
    val options=LocalFileHandling.current
    var overview by remember(pdf) {mutableStateOf(options.pdfThumbnails && pdf.pages>1)}
    var finding by remember {mutableStateOf(false)}
    var match by remember {mutableStateOf<PdfMatch?>(null)}
    val keyboard=LocalSoftwareKeyboardController.current
    Column(Modifier.fillMaxSize()) {
        if(finding && Build.VERSION.SDK_INT>=35) {
            PdfSearch(pdf,close={finding=false;match=null}) {
                match=it
                if(it!=null && it.page!=pager.currentPage) pager.requestScrollToPage(it.page)
            }
        } else if(!reading) {
            ViewerHeader(file,"PDF · ${pdf.pages} ${if(pdf.pages==1) "page" else "pages"}",
                mode=if(pdf.pages>1) ViewerAction(ChromeIcon.GRID,"Browse pages") {overview=true} else null,
                tool=if(Build.VERSION.SDK_INT>=35) ViewerAction.search("Find in PDF") {finding=true} else null)
        }
        HorizontalPager(pager,Modifier.fillMaxWidth().weight(1f).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            pageSpacing=12.dp) {index->
            PdfPage(pdf,index,pager.settledPage==index,match?.takeIf {it.page==index}) {
                if(finding) keyboard?.hide() else reading=!reading
            }
        }
        if(!reading && pdf.pages>1) PageNavigation(pager,"page")
    }
    if(overview) PdfOverview(pdf,pager.currentPage,{overview=false}) {
        overview=false
        pager.requestScrollToPage(it)
    }
}

@RequiresApi(35)
@Composable private fun PdfSearch(pdf: FilePreview.Pdf,close: ()->Unit,highlight: (PdfMatch?)->Unit) {
    var query by remember {mutableStateOf("")}
    val term=query.trim()
    val hits=remember(pdf,term) {PdfHits()}
    var total by remember(hits) {mutableLongStateOf(0L)}
    var position by remember(hits) {mutableLongStateOf(0L)}
    var searching by remember(hits) {mutableStateOf(term.isNotEmpty())}
    var partial by remember(hits) {mutableStateOf(false)}
    LaunchedEffect(hits,position,total>0) {
        highlight(null)
        if(total==0L) return@LaunchedEffect
        val (page,offset)=hits.locate(position)
        val active=withContext(Dispatchers.IO) {
            try {pdf.find(page,term,offset)} catch(_: Exception) {null}
        }
        if(active==null) partial=true
        highlight(active)
    }
    LaunchedEffect(hits) {
        if(term.isEmpty()) return@LaunchedEffect
        delay(200)
        withContext(Dispatchers.IO) {
            for(page in 0 until pdf.pages) {
                ensureActive()
                val count=try {pdf.matchCount(page,term)} catch(_: Exception) {
                    withContext(Dispatchers.Main.immediate) {partial=true}
                    continue
                }
                if(count>0) withContext(Dispatchers.Main.immediate) {
                    hits.add(page,count)
                    total=hits.size
                }
            }
        }
        searching=false
    }
    val count=when {
        term.isEmpty() -> ""
        total>0 -> "${position+1} / $total"+if(searching || partial) "+" else ""
        searching -> "Searching…"
        partial -> "Incomplete"
        else -> "No results"
    }
    ViewerFind(query,{query=it},count,close,total>0,
        {if(total>0) position=(position+it+total)%total},"Find in PDF")
}

@Composable private fun PdfOverview(pdf: FilePreview.Pdf,current: Int,close: ()->Unit,choose: (Int)->Unit) {
    val grid=rememberLazyGridState(initialFirstVisibleItemIndex=(current-2).coerceAtLeast(0))
    val colors=MaterialTheme.colorScheme
    // PdfRenderer only opens one page at a time. Drop scrolled-away thumbnails
    // from the queue before starting more work on its descriptor.
    val queue=remember(pdf) {Dispatchers.IO.limitedParallelism(1)}
    AlertDialog(onDismissRequest=close,title={Text("Pages",style=SettingsType.title)},
        text={
            LazyVerticalGrid(columns=GridCells.Adaptive(100.dp),state=grid,modifier=Modifier.fillMaxWidth(),
                verticalArrangement=Arrangement.spacedBy(8.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                items(pdf.pages) {index->
                    val image by produceState<Bitmap?>(null,pdf,index) {
                        value=withContext(queue) {
                            try {pdf.render(index,thumbnail=true)} catch(_: Exception) {null}
                        }
                    }
                    val active=current==index
                    Column(Modifier.clip(MaterialTheme.shapes.medium)
                        .background(if(active) colors.secondaryContainer else colors.surfaceContainerHigh)
                        .clickable {choose(index)}.semantics {selected=active}.padding(8.dp),
                        horizontalAlignment=Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().aspectRatio(.78f),contentAlignment=Alignment.Center) {
                            val bitmap=image
                            if(bitmap==null) ChromeSymbol(ChromeIcon.FILE,color=colors.onSurfaceVariant)
                            else Image(remember(bitmap) {bitmap.asImageBitmap()},null,Modifier.fillMaxSize())
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("Page ${index+1}",style=SettingsType.section,
                            color=if(active) colors.onSecondaryContainer else colors.onSurface)
                    }
                }
            }
        },confirmButton={TextButton(onClick=close) {Text("Close")}})
}

@Composable internal fun PageNavigation(
    pager: PagerState,unit: String,options: (@Composable ()->Unit)?=null,overview: (()->Unit)?=null,
) {
    val scope=rememberCoroutineScope()
    var jump by remember {mutableStateOf(false)}
    ViewerFooter {
        Spacer(Modifier.width(48.dp))
        Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
            ChromeButton(ChromeIcon.LEFT,"Previous $unit",pager.currentPage>0) {
                scope.launch {pager.animateScrollToPage(pager.currentPage-1)}
            }
            TextButton(onClick=overview ?: {jump=true},contentPadding=PaddingValues(horizontal=4.dp),
                modifier=Modifier.weight(1f,fill=false).widthIn(min=96.dp).semantics {contentDescription="Go to $unit"}) {
                Text("${pager.currentPage+1} / ${pager.pageCount}",style=SettingsType.paneTitle.copy(fontFamily=MonoUi),maxLines=1)
            }
            ChromeButton(ChromeIcon.RIGHT,"Next $unit",pager.currentPage+1<pager.pageCount) {
                scope.launch {pager.animateScrollToPage(pager.currentPage+1)}
            }
        }
        Box(Modifier.width(48.dp)) {options?.invoke()}
    }
    if(jump) NumberPrompt("Go to $unit",unit.replaceFirstChar {it.uppercase()},pager.pageCount,{jump=false}) {page->
        scope.launch {pager.scrollToPage(page-1)}
    }
}

@Composable private fun PdfPage(pdf: FilePreview.Pdf,index: Int,current: Boolean,match: PdfMatch?,toggle: ()->Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(),contentAlignment=Alignment.Center) {
        val width=constraints.maxWidth
        val page by produceState<Result<Bitmap>?>(null,pdf,index,width) {
            value=try {Result.success(withContext(Dispatchers.IO) {pdf.render(index,width)})}
            catch(canceled: CancellationException) {throw canceled}
            catch(error: Exception) {Result.failure(error)}
        }
        val bitmap=page?.getOrNull()
        when {
            page==null -> CircularProgressIndicator()
            bitmap==null -> Text("Couldn’t display page ${index+1}.",style=SettingsType.body)
            else -> {
                // Virtual coordinates give the vector renderer room to zoom past
                // the resolution of the inexpensive first pass.
                val pageWidth=bitmap.width*8
                val pageHeight=bitmap.height*8
                val zoom=rememberPreviewZoom(pageWidth,pageHeight)
                val onTap by rememberUpdatedState(toggle)
                LaunchedEffect(current) {if(!current && zoom.zoomed) zoom.zoomTo(1f)}
                LaunchedEffect(match,zoom) {
                    match?.bounds?.firstOrNull()?.let {zoom.reveal(it.centerX(),it.centerY())}
                }
                Image(remember(bitmap) {bitmap.asImageBitmap()},"Page ${index+1}",
                    Modifier.fillMaxSize().previewGestures(zoom) {onTap()}.zoomLayer(zoom)
                        .drawWithContent {
                            drawContent()
                            if(match!=null) {
                                val fit=minOf(size.width/pageWidth,size.height/pageHeight)
                                val w=fit*pageWidth
                                val h=fit*pageHeight
                                val origin=Offset((size.width-w)/2,(size.height-h)/2)
                                for(rect in match.bounds) {
                                    drawRect(Color(0x77FFBA11),origin+Offset(w*rect.left,h*rect.top),
                                        Size(w*rect.width(),h*rect.height()))
                                }
                            }
                        }
                        .detailLayer(bitmap,pageWidth,pageHeight,bitmap.width,zoom) {region->
                            pdf.detail(index,pageWidth,pageHeight,region)
                        })
            }
        }
    }
}

@Composable internal fun NumberPrompt(title: String,label: String,last: Int,dismiss: ()->Unit,go: (Int)->Unit) {
    var value by remember {mutableStateOf("")}
    val focus=remember {FocusRequester()}
    val number=value.toIntOrNull()?.takeIf {it in 1..last}
    fun submit() {if(number!=null) {dismiss();go(number)}}
    AlertDialog(onDismissRequest=dismiss,title={Text(title,style=SettingsType.title)},text={
        OutlinedTextField(value,{if(it.length<=10 && it.all(Char::isDigit)) value=it},
            Modifier.fillMaxWidth().focusRequester(focus),singleLine=true,label={Text(label)},
            supportingText={Text("1 – $last")},isError=value.isNotEmpty() && number==null,
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number,imeAction=ImeAction.Go),
            keyboardActions=KeyboardActions(onGo={submit()}))
        LaunchedEffect(Unit) {focus.requestFocus()}
    },confirmButton={TextButton(onClick=::submit,enabled=number!=null) {Text("Go")}},
        dismissButton={TextButton(onClick=dismiss) {Text("Cancel")}})
}
