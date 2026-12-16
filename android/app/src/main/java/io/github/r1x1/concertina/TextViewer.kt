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
        TextMode.MARKDOWN -> true
        else -> false
    }
    val structured=complete && syntax.mode in setOf(TextMode.JSON,TextMode.CSV,TextMode.TSV)
    val options=LocalFileHandling.current
    val initialSource=remember(text) {options.openSource(syntax.mode,file.target.line)}
    var source by remember(text) {mutableStateOf(initialSource)}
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
    BackHandler(enabled=canSwitch && source!=initialSource) {source=initialSource}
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
            else -> Column(Modifier.fillMaxSize()) {
                ViewerHeader(file,syntax.name)
                Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {CircularProgressIndicator()}
            }
        }
    }
}

@Composable internal fun SourceReader(file: ViewerFile,text: ReadableText,syntax: SourceSyntax,preview: (()->Unit)?=null) {
    val plainText=syntax.mode==TextMode.PROSE
    val prose=plainText && file.target.line==null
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
    val options=LocalFileHandling.current
    var wrap by rememberSaveable {mutableStateOf(options.wrap(syntax.mode))}
    var numbers by rememberSaveable {mutableStateOf(!prose && options.lineNumbers)}
    val change=LocalChangeFileHandling.current
    val fontSize=if(plainText) options.readingSize else options.codeSize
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
    val outside=file.target.line!=null && initial==null
    val detail=if(outside) "Line ${file.target.line} outside preview" else "${syntax.name} · $size"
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
            ViewerHeader(file,detail,mode=preview?.let {ViewerAction.preview(it)},
                compactDetail=when {outside -> "Out of range";text.truncated -> "Partial";else -> null},
                tool=if(empty) null else ViewerAction.search("Find in file") {selection=null;searching=true})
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
            ViewerFooter {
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
                if(text is FilePreview.Text && !text.truncated && text.source.length<=MAX_CLIP_CHARS) {
                    ChromeButton(ChromeIcon.COPY,"Copy text") {context.copyPreviewText("Text",text.source)}
                }
                ChromeButton(ChromeIcon.WRAP,if(wrap) "Turn off line wrapping" else "Wrap long lines",
                    modifier=Modifier.background(if(wrap) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        RoundedCornerShape(12.dp))) {wrap=!wrap}
                ReadingOptions(fontSize,{size->
                    change(if(plainText) options.copy(readingSize=size) else options.copy(codeSize=size))
                },{goTo(1)},{goTo(index.lineCount)}) {
                    DropdownMenuItem(text={Text("Line numbers")},trailingIcon={Checkbox(numbers,onCheckedChange=null)},
                        onClick={numbers=!numbers})
                }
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
                    if(range.last-range.first+1>MAX_CLIP_CHARS) null else text.source.substring(range)
                }
                is PagedText -> withContext(Dispatchers.IO) {text.selected(lines)}
            }
        }
    }
    val label=if(lines.first==lines.last) "Line ${lines.first}" else "Lines ${lines.first}–${lines.last}"
    ViewerFooter {
        ChromeButton(ChromeIcon.CLOSE,"Clear selection",onClick=close)
        Text(if(value==null) "Too large to copy" else label,Modifier.weight(1f),
            style=SettingsType.section,maxLines=2,overflow=TextOverflow.Ellipsis)
        val link = remember(file.target.path, selection) {
            if ("!/" in file.target.path) null else selection.link(file.target.path)
        }
        if (link != null) {
            TextButton(onClick={context.copyPreviewText("Link",link);close()}) {Text("Copy link")}
        }
        TextButton(onClick={value?.let {context.copyPreviewText("Text",it);close()}},
            enabled=!value.isNullOrEmpty()) {Text("Copy text")}
    }
}

@Composable internal fun ReadingOptions(
    size: Int,resize: (Int)->Unit,top: ()->Unit,bottom: ()->Unit,minimum: Int=ViewerTextSizes.first,extra: @Composable ()->Unit={},
) {
    var expanded by remember {mutableStateOf(false)}
    Box {
        TextButton(onClick={expanded=true},modifier=Modifier.size(48.dp).semantics {contentDescription="Reading options"},
            contentPadding=PaddingValues(0.dp)) {Text("Aa",style=SettingsType.paneTitle,maxLines=1)}
        DropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) {
            Row(Modifier.padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
                ChromeButton(ChromeIcon.MINUS,"Smaller text",size>minimum) {resize(size-1)}
                Text("Text size · $size",style=SettingsType.paneDetail,modifier=Modifier.widthIn(min=100.dp),textAlign=TextAlign.Center)
                ChromeButton(ChromeIcon.ADD,"Larger text",size<ViewerTextSizes.last) {resize(size+1)}
            }
            extra()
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
    ViewerTopBar {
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
    LaunchedEffect(Unit) {focus.requestFocus()}
}
