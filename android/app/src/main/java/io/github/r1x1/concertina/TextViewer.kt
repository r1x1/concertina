package io.github.r1x1.concertina

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

internal sealed interface StructuredDocument

@Composable internal fun TextDocument(file: ViewerFile,text: FilePreview.Text) {
    val syntax=remember(file) {sourceSyntax(file.name)}
    val complete=!text.truncated && text.source.isNotEmpty()
    val web=complete && when(syntax.mode) {
        TextMode.HTML,TextMode.SVG -> true
        TextMode.MARKDOWN -> text.source.length<=750_000
        else -> false
    }
    val structured=complete && syntax.mode in setOf(TextMode.JSON,TextMode.CSV,TextMode.TSV)
    var source by remember(text) {mutableStateOf(file.target.line!=null)}
    val document by produceState<Result<StructuredDocument?>?>(null,text,syntax) {
        if(structured) value=withContext(Dispatchers.Default) {
            Result.success(when(syntax.mode) {
                TextMode.CSV -> parseTable(text.source,',')
                TextMode.TSV -> parseTable(text.source,'\t')
                TextMode.JSON -> parseJson(text.source)
                else -> null
            })
        }
    }
    val data=document?.getOrNull()
    val positions=rememberSaveableStateHolder()
    val canSwitch=web || data!=null
    BackHandler(enabled=canSwitch && source && file.target.line==null) {source=false}
    positions.SaveableStateProvider(source) {
        when {
            source || !web && !structured -> {
                val showPreview: (()->Unit)?=if(canSwitch) {{source=false}} else null
                SourceReader(file,text,syntax,showPreview)
            }
            web -> WebViewer(file,text,syntax) {source=true}
            data is PreviewJson -> JsonViewer(file,data) {source=true}
            data is PreviewTable -> TableViewer(file,data) {source=true}
            document!=null -> SourceReader(file,text,syntax)
            else -> Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {CircularProgressIndicator()}
        }
    }
}

@Composable internal fun SourceReader(file: ViewerFile,text: ReadableText,syntax: SourceSyntax,preview: (()->Unit)?=null) {
    val prose=syntax.mode==TextMode.PROSE && file.target.line==null
    val index=text.index
    val initial=file.target.line?.let(index::rowForLine)
    val list=rememberLazyListState(initialFirstVisibleItemIndex=((initial ?: 0)-3).coerceAtLeast(0))
    val horizontal=rememberScrollState()
    val scope=rememberCoroutineScope()
    val context=LocalContext.current
    var focusLine by rememberSaveable(text) {mutableIntStateOf(if(initial==null) 0 else index.line(initial))}
    var selection by remember(text) {mutableStateOf(file.target.endLine?.takeIf {initial!=null && it<=index.lineCount}
        ?.let {LineSelection(focusLine,it)})}
    var jump by remember {mutableStateOf(false)}
    var wrap by rememberSaveable {mutableStateOf(syntax.mode!=TextMode.LOG)}
    var numbers by rememberSaveable {mutableStateOf(!prose)}
    var fontSize by rememberSaveable {mutableIntStateOf(if(prose) 17 else 14)}
    var searching by remember {mutableStateOf(false)}
    var query by remember {mutableStateOf("")}
    var matches by remember(text) {mutableStateOf(TextMatches.Empty)}
    var match by remember {mutableIntStateOf(0)}
    val hit=matches.offsets.getOrNull(match)
    val selected=selection
    BackHandler(enabled=selected!=null && !searching) {selection=null}
    fun closeSearch() {searching=false;query=""}
    fun goTo(line: Int) {
        val row=index.rowForLine(line) ?: return
        focusLine=line
        scope.launch {
            horizontal.scrollTo(0)
            list.scrollToItem(row,-list.layoutInfo.viewportSize.height/4)
        }
    }
    val search=query
    LaunchedEffect(text,search) {
        matches=TextMatches.Empty
        match=0
        if(search.isNotEmpty()) {
            delay(if(text is PagedText) 260 else 110)
            matches=when(text) {
                is FilePreview.Text -> withContext(Dispatchers.Default) {TextMatches.find(text.source,search)}
                is PagedText -> withContext(Dispatchers.IO) {text.find(search)}
            }
        }
    }
    val size=if(text.truncated) "Partial preview" else text.encoding
    val detail=if(file.target.line!=null && initial==null) "Line ${file.target.line} outside preview"
        else "${syntax.name} · $size"
    val type=if(prose) SettingsType.body.copy(fontSize=fontSize.sp,lineHeight=(fontSize*1.55f).sp)
        else SettingsType.paneDetail.copy(fontSize=fontSize.sp,lineHeight=(fontSize*1.55f).sp,
            fontFamily=MonoUi,textDirection=TextDirection.Ltr)
    val style=type.copy(lineHeightStyle=LineHeightStyle(LineHeightStyle.Alignment.Center,LineHeightStyle.Trim.None))
    val empty=text is FilePreview.Text && text.source.isEmpty()
    Column(Modifier.fillMaxSize()) {
        if(searching) {
            val count=when {
                query.isEmpty() -> ""
                query!=matches.query -> "…"
                matches.size==0 -> "No results"
                else -> "${match+1} / ${matches.size}"+if(matches.more) "+" else ""
            }
            ViewerFind(query,{query=it},count,::closeSearch,canMove=matches.size>0,
                step={match=matches.next(match,it)})
        } else {
            ViewerHeader(file,detail) {
                if(preview!=null) ChromeButton(ChromeIcon.READ,"Show preview",onClick=preview)
                if(!empty) ChromeButton(ChromeIcon.SEARCH,"Find in file") {selection=null;searching=true}
            }
        }
        if(empty) {
            Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    ChromeSymbol(ChromeIcon.FILE,Modifier.size(34.dp),MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Empty file",style=SettingsType.paneTitle)
                }
            }
            return@Column
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            SourceRows(text,syntax.mode,list,horizontal,style,wrap,numbers,
                selected?.lines ?: focusLine..focusLine,matches,hit,if(searching) null else {line->
                    selection=if(selected==null) LineSelection(line) else selected.select(line)
                })
        }
        if(selected!=null) {
            LineActions(file,text,selected) {selection=null}
        } else if(!searching) {
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            Row(Modifier.fillMaxWidth().padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
                val line by remember(list,index) {derivedStateOf {
                    val first=index.line(list.firstVisibleItemIndex.coerceAtMost(index.visibleRows-1))
                    if(focusLine>0 && list.layoutInfo.visibleItemsInfo.any {
                            it.index<index.visibleRows && index.line(it.index)==focusLine
                        }) focusLine else first
                }}
                TextButton(onClick={jump=true},modifier=Modifier.weight(1f).semantics {contentDescription="Go to line"},
                    contentPadding=PaddingValues(horizontal=4.dp)) {
                    Text("Line $line / ${index.lineCount}",maxLines=1,overflow=TextOverflow.Ellipsis,style=SettingsType.section)
                }
                if(syntax.mode==TextMode.LOG) {
                    ChromeButton(ChromeIcon.CHEVRONS_DOWN,"End of log") {goTo(index.lineCount)}
                }
                if(text is FilePreview.Text && !text.truncated && text.source.length<=150_000) {
                    ChromeButton(ChromeIcon.COPY,"Copy text") {context.copyPreviewText("Text",text.source)}
                }
                ChromeButton(ChromeIcon.WRAP,if(wrap) "Turn off line wrapping" else "Wrap long lines",
                    modifier=Modifier.background(if(wrap) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        RoundedCornerShape(12.dp))) {wrap=!wrap}
                TextOptions(fontSize,{fontSize=it},numbers,{numbers=!numbers},{goTo(1)},{goTo(index.lineCount)})
            }
        }
    }
    if(jump) NumberPrompt("Go to line","Line",index.lineCount,{jump=false},::goTo)
}

@Composable private fun LineActions(file: ViewerFile,text: ReadableText,selection: LineSelection,close: ()->Unit) {
    val context=LocalContext.current
    val lines=selection.lines
    val value by key(text,lines) {
        produceState<String?>("") {
            value=when(text) {
                is FilePreview.Text -> {
                    val range=text.index.characters(text.source,lines)
                    if(range.last-range.first+1>150_000) null else text.source.substring(range)
                }
                is PagedText -> withContext(Dispatchers.IO) {text.selected(lines)}
            }
        }
    }
    val label=if(lines.first==lines.last) "Line ${lines.first}" else "Lines ${lines.first}–${lines.last}"
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
        ChromeButton(ChromeIcon.CLOSE,"Clear selection",onClick=close)
        Text(if(value==null) "Too large to copy" else label,Modifier.weight(1f),
            style=SettingsType.section,maxLines=2,overflow=TextOverflow.Ellipsis)
        if("!/" !in file.target.path) {
            TextButton(onClick={context.copyPreviewText("Link",selection.link(file.target.path));close()}) {Text("Copy link")}
        }
        TextButton(onClick={value?.let {context.copyPreviewText("Text",it);close()}},
            enabled=!value.isNullOrEmpty()) {Text("Copy text")}
    }
}

@Composable private fun TextOptions(
    size: Int,resize: (Int)->Unit,numbers: Boolean,toggleNumbers: ()->Unit,top: ()->Unit,bottom: ()->Unit,
) {
    var expanded by remember {mutableStateOf(false)}
    Box {
        TextButton(onClick={expanded=true},modifier=Modifier.width(52.dp).semantics {contentDescription="Reading options"},
            contentPadding=PaddingValues(0.dp)) {Text("Aa",style=SettingsType.paneTitle)}
        DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) {
            Row(Modifier.padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
                ChromeButton(ChromeIcon.MINUS,"Smaller text",size>12) {resize(size-1)}
                Text("Text size · $size",style=SettingsType.paneDetail,modifier=Modifier.widthIn(min=100.dp),textAlign=TextAlign.Center)
                ChromeButton(ChromeIcon.ADD,"Larger text",size<26) {resize(size+1)}
            }
            DropdownMenuItem(text={Text("Line numbers")},trailingIcon={Checkbox(numbers,onCheckedChange=null)},
                onClick=toggleNumbers)
            HorizontalDivider()
            DropdownMenuItem(text={Text("Go to start")},onClick={expanded=false;top()})
            DropdownMenuItem(text={Text("Go to end")},onClick={expanded=false;bottom()})
        }
    }
}

@Composable internal fun ViewerFind(
    query: String,change: (String)->Unit,count: String,close: ()->Unit,canMove: Boolean=false,
    step: ((Int)->Unit)?=null,placeholder: String="Find in file",
) {
    val focus=remember {FocusRequester()}
    val keyboard=LocalSoftwareKeyboardController.current
    val colors=MaterialTheme.colorScheme
    BackHandler(onBack=close)
    Row(Modifier.fillMaxWidth().heightIn(min=64.dp).padding(horizontal=6.dp),
        verticalAlignment=Alignment.CenterVertically) {
        ChromeButton(ChromeIcon.LEFT,"Close search",onClick=close)
        BasicTextField(query,{change(it.take(256))},Modifier.weight(1f).focusRequester(focus)
            .semantics {contentDescription=placeholder},singleLine=true,
            textStyle=SettingsType.body.copy(color=colors.onSurface),cursorBrush=SolidColor(colors.primary),
            keyboardOptions=KeyboardOptions(imeAction=ImeAction.Search),
            keyboardActions=KeyboardActions(onSearch={keyboard?.hide()}),decorationBox={field->
                Box(Modifier.fillMaxWidth().heightIn(min=46.dp).clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceContainerHigh).padding(horizontal=12.dp),
                    contentAlignment=Alignment.CenterStart) {
                    if(query.isEmpty()) Text(placeholder,style=SettingsType.row,color=colors.onSurfaceVariant,
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                    field()
                }
            })
        Text(count,Modifier.padding(horizontal=6.dp).widthIn(max=104.dp),style=SettingsType.section,
            maxLines=1,overflow=TextOverflow.Ellipsis)
        if(step!=null) {
            ChromeButton(ChromeIcon.UP,"Previous result",canMove) {step(-1)}
            ChromeButton(ChromeIcon.DOWN,"Next result",canMove) {step(1)}
        }
    }
    HorizontalDivider(color=colors.outlineVariant.copy(alpha=.55f))
    LaunchedEffect(Unit) {focus.requestFocus()}
}
