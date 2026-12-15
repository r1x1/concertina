package io.github.r1x1.concertina

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable internal fun WorkbookViewer(file: ViewerFile,book: Workbook) {
    var current by remember(book) {mutableIntStateOf(0)}
    val sheet=book.sheets[current]
    // Keep the tab strip's horizontal position across sheet changes.
    val tabs=rememberScrollState()
    val positions=rememberSaveableStateHolder()
    positions.SaveableStateProvider(current) {
        TableViewer(file,sheet.table,sheetBar={
            Row(Modifier.fillMaxWidth().horizontalScroll(tabs).padding(horizontal=12.dp),
                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                for((number,item) in book.sheets.withIndex()) {
                    FilterChip(number==current,onClick={current=number},label={
                        Text(item.name,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.widthIn(max=240.dp))
                    })
                }
            }
        },source=null)
    }
}

@Composable internal fun TableViewer(
    file: ViewerFile,table: PreviewTable,sheetBar: (@Composable ()->Unit)?=null,source: (()->Unit)?,
) {
    val colors=MaterialTheme.colorScheme
    val options=LocalFileHandling.current
    var header by rememberSaveable {mutableStateOf(options.tableHeader.useHeader(table))}
    var sort by rememberSaveable {mutableIntStateOf(-1)}
    var descending by rememberSaveable {mutableStateOf(false)}
    var find by remember {mutableStateOf(false)}
    var query by remember {mutableStateOf("")}
    var selected by remember {mutableIntStateOf(-1)}
    val list=rememberLazyListState()
    // Keep measured rows small even for very wide spreadsheets.
    val pageSize=32
    var first by rememberSaveable {mutableIntStateOf(0)}
    val end=minOf(first+pageSize,table.columns)
    var jump by remember {mutableStateOf(false)}
    if(jump) NumberPrompt("Go to column","Column",table.columns,{jump=false}) {first=it-1}
    // Freeze the input for each worker. A new query cancels publication of the previous result.
    val filter=query
    val skipHeader=header
    val column=sort
    val reverse=descending
    val visible=if(filter.isEmpty() && column<0) {
        remember(table,skipHeader) {table.order(skipHeader,"",-1,false)}
    } else produceState<List<Int>?>(null,table,skipHeader,filter,column,reverse) {
        if(filter.isNotEmpty()) delay(100)
        value=withContext(Dispatchers.Default) {table.order(skipHeader,filter,column,reverse)}
    }.value
    val count=visible?.size ?: 0
    // Only remeasure after the new row keys are installed, on the composition's UI thread.
    var initialized by remember {mutableStateOf(false)}
    LaunchedEffect(visible) {
        if(visible!=null) {
            if(initialized && count>0) list.scrollToItem(0)
            initialized=true
        }
    }
    Column(Modifier.fillMaxSize()) {
        if(find) ViewerFind(query,{query=it},"$count rows",{query="";find=false},placeholder="Filter rows")
        else {
            val kind=if(table.sheet) "Excel" else sourceSyntax(file.name).name
            ViewerHeader(file,"$kind · $count rows · ${table.columns} columns",mode=source?.let {ViewerAction.source(it)},
                tool=ViewerAction.search("Filter rows") {find=true},compactDetail="$kind · $count × ${table.columns}")
        }
        sheetBar?.invoke()
        if(table.columns>pageSize) {
            ViewerFooter {
                ChromeButton(ChromeIcon.LEFT,"Previous columns",first>0) {first=(first-pageSize).coerceAtLeast(0)}
                Spacer(Modifier.weight(1f))
                TextButton(onClick={jump=true},modifier=Modifier.semantics {contentDescription="Go to column"}) {
                    Text("Columns ${first+1}–$end",maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                Spacer(Modifier.weight(1f))
                ChromeButton(ChromeIcon.RIGHT,"Next columns",end<table.columns) {first=end}
            }
        }
        if(table.records.isEmpty()) {
            Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {Text("Empty sheet",style=SettingsType.body)}
            return@Column
        }
        when {
            visible==null -> Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {CircularProgressIndicator()}
            else -> BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val widths=remember(table,maxWidth,first) {
                    val page=table.widths.subList(first,end)
                    val extra=(maxWidth-page.sum().dp).coerceAtLeast(0.dp)/page.size
                    page.map {it.dp+extra}
                }
                // Header and rows share one horizontal scroll state, only the body scrolls vertically.
                val horizontal=key(first) {rememberScrollState()}
                Column(Modifier.horizontalScroll(horizontal)) {
                    Row(Modifier.background(colors.surfaceContainerHigh)) {
                        for(col in first until end) {
                            val name=table.columnName(col,skipHeader)
                            val direction=when {column!=col -> "Unsorted";reverse -> "Descending";else -> "Ascending"}
                            Row(Modifier.width(widths[col-first]).heightIn(min=48.dp).semantics {stateDescription=direction}.clickable {
                                when {
                                    sort!=col -> {sort=col;descending=false}
                                    !descending -> descending=true
                                    else -> {sort=-1;descending=false}
                                }
                            }.padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically) {
                                Text(name.take(128),Modifier.weight(1f),style=SettingsType.section,maxLines=1,
                                    overflow=TextOverflow.Ellipsis,color=if(column==col) colors.primary else colors.onSurface)
                                if(column==col) ChromeSymbol(if(reverse) ChromeIcon.DOWN else ChromeIcon.UP,
                                    Modifier.size(16.dp),colors.primary)
                            }
                        }
                    }
                    if(count==0) Text("No matching rows",Modifier.padding(20.dp),style=SettingsType.body)
                    else LazyColumn(Modifier.width(widths.reduce {a,b->a+b}).fillMaxHeight(),state=list) {
                        items(count,key={visible[it]}) {i->
                            val row=visible[i]
                            Row(Modifier.background(if(i%2==0) colors.surface else colors.surfaceContainerLow)
                                .fillMaxWidth().heightIn(min=46.dp).clickable {selected=row},verticalAlignment=Alignment.CenterVertically) {
                                for(col in first until end) {
                                    val value=table.records[row].getOrNull(col).orEmpty()
                                    Text(value.take(100),Modifier.width(widths[col-first]).padding(horizontal=10.dp),
                                        maxLines=1,style=SettingsType.paneDetail.copy(fontFamily=MonoUi),overflow=TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
        if(!find) ViewerFooter {
            Row(Modifier.weight(1f).heightIn(min=48.dp).toggleable(header,role=Role.Checkbox) {header=it},
                verticalAlignment=Alignment.CenterVertically) {
                Checkbox(header,onCheckedChange=null,modifier=Modifier.width(44.dp))
                Text("First row is a header",style=SettingsType.paneDetail)
            }
            if(sort>=0) TextButton(onClick={sort=-1;descending=false}) {Text("Reset sort")}
        }
    }
    if(selected>=0) TableRowDetails(table,selected,header) {selected=-1}
}

@Composable private fun TableRowDetails(table: PreviewTable,row: Int,header: Boolean,close: ()->Unit) {
    val context=LocalContext.current
    val values=table.records[row]
    AlertDialog(onDismissRequest=close,title={Text("Row ${row+1}",style=SettingsType.title)},text={
        LazyColumn(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            items(table.columns) {column->
                val name=table.columnName(column,header)
                val value=values.getOrNull(column).orEmpty()
                Row(verticalAlignment=Alignment.CenterVertically) {
                    SelectionContainer(Modifier.weight(1f)) {
                        Column {
                            Text(name.take(512),style=SettingsType.section,color=MaterialTheme.colorScheme.primary)
                            Text(value.ifEmpty {"—"},style=SettingsType.body)
                        }
                    }
                    ChromeButton(ChromeIcon.COPY,"Copy ${name.take(100)}",value.isNotEmpty()) {
                        context.copyPreviewText("Cell",value)
                    }
                }
            }
        }
    },confirmButton={TextButton(onClick=close) {Text("Done")}})
}
