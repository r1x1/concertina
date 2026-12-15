package io.github.r1x1.concertina

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

/** Load the current viewport first, then its immediate neighbors. A scrub to a
 * distant row doesn't visit any of the intervening blocks. */
@Composable private fun rememberBlocks(text: PagedText,list: LazyListState): MutableMap<Int,TextBlock> {
    val blocks=remember(text) {mutableStateMapOf<Int,TextBlock>()}
    LaunchedEffect(text,list) {
        snapshotFlow {
            val first=list.firstVisibleItemIndex
            val last=list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: first
            text.blockAt(first)..text.blockAt(maxOf(first,last))
        }.collectLatest {visible->
            val start=maxOf(0,visible.first-1)
            val end=minOf(text.count-1,visible.last+1)
            for(key in blocks.keys.toList()) if(key !in start..end) blocks.remove(key)
            suspend fun load(i: Int) {
                if(i !in blocks) blocks[i]=withContext(Dispatchers.IO) {text.load(i)}
            }
            for(i in visible) load(i)
            load(end)
            load(start)
        }
    }
    return blocks
}

@Composable internal fun SourceRows(
    text: ReadableText,mode: TextMode,list: LazyListState,horizontal: ScrollState,style: TextStyle,
    wrap: Boolean,numbers: Boolean,highlight: IntRange,matches: TextMatches,hit: Int?,select: ((Int)->Unit)?,
) {
    val colors=MaterialTheme.colorScheme
    val dark=colors.surface.luminance()<.5f
    val palette=LocalTerminalPalette.current.takeIf {it.dark==dark}
        ?: if(dark) TerminalPalette.Dark else TerminalPalette.Light
    val density=LocalDensity.current
    val index=text.index
    val single=remember(text) {if(text is FilePreview.Text) TextBlock(0,0,text) else null}
    val blocks=if(text is PagedText) rememberBlocks(text,list) else null
    val ink=remember(colors,palette) {SourceColors(colors,palette)}
    val measurer=rememberTextMeasurer()
    val cell=remember(style,measurer) {measurer.measure("0000000000",style).size.width/10f}
    val margin=if(numbers) 12.dp else 20.dp
    val gutter=if(numbers) with(density) {(index.lineCount.toString().length*cell).toDp()+22.dp} else 0.dp
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewport=constraints.maxWidth
        val contentWidth=if(wrap) maxWidth else with(density) {
            maxOf(maxWidth,gutter+margin*2+(index.widest*cell).coerceAtMost(120_000f).toDp())
        }
        val rowWidth=with(density) {(maxWidth-gutter-margin*2).roundToPx().coerceAtLeast(1)}
        LaunchedEffect(hit,matches,wrap,style,rowWidth) {
            if(hit==null) return@LaunchedEffect
            val block=single ?: withContext(Dispatchers.IO) {(text as PagedText).locate(hit)}
            // Install the destination before scrolling into a long wrapped line. An
            // empty placeholder has a different height. Never force layout from IO.
            withContext(Dispatchers.Main.immediate) {
                if(text is PagedText) blocks?.put(text.blockAt(block.row),block)
                val local=block.text.index.rowAt(hit-block.start)
                val row=block.row+local
                val layout=measurer.measure(block.text.rows[local],style,softWrap=wrap,
                    constraints=if(wrap) Constraints(maxWidth=rowWidth) else Constraints())
                val offset=hit-block.start-block.text.index.offset(local)
                val bounds=if(offset<layout.layoutInput.text.length) layout.getBoundingBox(offset)
                    else layout.getCursorRect(layout.layoutInput.text.length)
                list.requestScrollToItem(row,bounds.top.roundToInt()-list.layoutInfo.viewportSize.height/4)
                if(!wrap) horizontal.scrollTo((bounds.left-viewport*.22f).roundToInt().coerceAtLeast(0))
            }
        }
        val scroll=if(wrap) Modifier else Modifier.horizontalScroll(horizontal)
        SelectionContainer {
            Box(scroll) {
                LazyColumn(Modifier.width(contentWidth).fillMaxHeight(),state=list,contentPadding=PaddingValues(vertical=16.dp)) {
                    items(index.visibleRows) {row->
                        val line=index.line(row)
                        val block=single ?: blocks?.get((text as PagedText).blockAt(row))
                        val start=if(block==null) 0 else block.start+block.text.index.offset(row-block.row)
                        val value=remember(block,row) {if(block==null) "" else block.text.rows[row-block.row]}
                        val active=hit?.takeIf {it<start+value.length && it+matches.query.length>start}
                        val selected=if(hit==null) line in highlight else active!=null
                        val background=if(selected) colors.secondaryContainer.copy(alpha=.58f) else Color.Transparent
                        val styled=remember(value,start,mode,ink,matches,active) {
                            ink.annotate(value,start,mode,matches,active)
                        }
                        Box(Modifier.fillMaxWidth().background(background)) {
                            Text(styled,Modifier.padding(start=gutter+margin,end=margin),style=style,softWrap=wrap)
                            if(numbers) DisableSelection {
                                // The content scrolls in one piece. Counter-scroll the opaque gutter in placement.
                                Row(Modifier.matchParentSize().offset {IntOffset(if(wrap) 0 else horizontal.value,0)}) {
                                    val tap=if(select==null) Modifier else Modifier
                                        .semantics {contentDescription="Select line $line"}
                                        .clickable {select(line)}
                                    Box(Modifier.width(gutter).fillMaxHeight().background(
                                        if(selected) colors.secondaryContainer else colors.surfaceContainerLow).then(tap)) {
                                        if(index.first(row)) Text(line.toString(),
                                            Modifier.fillMaxWidth().padding(end=10.dp),
                                            style=style.copy(fontFamily=MonoUi,fontSize=style.fontSize*.86f),
                                            textAlign=TextAlign.End,maxLines=1,
                                            color=if(selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                    if(text.truncated) item {
                        Text("End of partial preview",Modifier.padding(16.dp),style=SettingsType.detail,color=colors.onSurfaceVariant)
                    }
                }
            }
        }
        if(index.visibleRows>100) LineScrubber(list,index)
    }
}

/** The thumb moves in placement, without recomposing the reader during a fling. While
 * dragging, request at most one positioning pass per frame even with high-rate touch input. */
@Composable private fun BoxWithConstraintsScope.LineScrubber(list: LazyListState,index: LineIndex) {
    if(maxHeight<128.dp) return
    val travel=with(LocalDensity.current) {(maxHeight-52.dp).toPx()}
    val colors=MaterialTheme.colorScheme
    var held by remember {mutableStateOf(false)}
    var fraction by remember {mutableFloatStateOf(0f)}
    fun position(): Float=when {
        held -> fraction
        !list.canScrollForward -> 1f
        else -> list.firstVisibleItemIndex.toFloat()/(index.visibleRows-1)
    }
    fun row()=(fraction*(index.visibleRows-1)).roundToInt().coerceIn(0,index.visibleRows-1)
    val drag=rememberDraggableState {dy->
        fraction=(fraction+dy/travel).coerceIn(0f,1f)
        list.requestScrollToItem(row())
    }
    Row(Modifier.align(Alignment.TopEnd).offset {IntOffset(0,(position()*travel).roundToInt())},
        verticalAlignment=Alignment.CenterVertically) {
        if(held) Surface(shape=CircleShape,color=colors.primary) {
            Text("Line ${index.line(row())}",Modifier.padding(horizontal=14.dp,vertical=7.dp),style=SettingsType.section)
        }
        Box(Modifier.size(32.dp,52.dp).semantics {contentDescription="Scroll by line"}
            .draggable(drag,Orientation.Vertical,onDragStarted={fraction=position();held=true},onDragStopped={held=false})
            .padding(end=3.dp),contentAlignment=Alignment.CenterEnd) {
            Box(Modifier.size(if(held) 10.dp else 5.dp,40.dp)
                .background(if(held) colors.primary else colors.onSurfaceVariant.copy(alpha=.45f),CircleShape))
        }
    }
}

internal class SourceColors(private val colors: ColorScheme,private val palette: TerminalPalette) {
    internal fun color(ink: Ink): Color=when(ink) {
        Ink.COMMENT -> colors.onSurfaceVariant.copy(alpha=.88f)
        Ink.STRING -> Color(palette.ansi[2])
        Ink.KEY -> Color(palette.ansi[4])
        Ink.KEYWORD -> Color(palette.ansi[5])
        Ink.NUMBER,Ink.WARNING -> Color(palette.ansi[3])
        Ink.TYPE -> Color(palette.ansi[6])
        Ink.ERROR -> colors.error
    }

    fun annotate(row: String,start: Int,mode: TextMode,hits: TextMatches,active: Int?)=buildAnnotatedString {
        append(row)
        sourceTokens(row,mode) {ink,from,to->addStyle(SpanStyle(color=color(ink)),from,to)}
        if(hits.size==0) return@buildAnnotatedString
        fun mark(location: Int,selected: Boolean) {
            val from=maxOf(0,location-start)
            val to=minOf(row.length,location-start+hits.query.length)
            if(from<to) addStyle(
                if(selected) SpanStyle(color=colors.onPrimary,background=colors.primary)
                else SpanStyle(color=colors.onTertiaryContainer,background=colors.tertiaryContainer),from,to)
        }
        val result=hits.offsets.binarySearch(start)
        var i=if(result>=0) result else maxOf(0,-result-2)
        val limit=minOf(hits.size,i+256)
        while(i<limit && hits.offsets[i]<start+row.length) mark(hits.offsets[i++],false)
        if(active!=null) mark(active,true)
    }
}
