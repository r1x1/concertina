package io.github.r1x1.concertina

import android.util.JsonToken
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

private val expansionSaver=Saver<Set<Int>,IntArray>(save={it.toIntArray()},restore={it.toSet()})

@Composable internal fun JsonViewer(file: ViewerFile,json: PreviewJson,source: ()->Unit) {
    val fields=json.fields
    val colors=MaterialTheme.colorScheme
    val list=rememberLazyListState()
    val branches=remember(json) {fields.indices.filterTo(mutableSetOf()) {it>0 && fields[it].children>0}}
    var expanded by rememberSaveable(json,stateSaver=expansionSaver) {
        mutableStateOf<Set<Int>>(branches.filterTo(mutableSetOf()) {fields[it].depth==1})
    }
    var find by remember {mutableStateOf(false)}
    var query by remember {mutableStateOf("")}
    var selected by remember {mutableIntStateOf(-1)}
    val filter=query
    val opened=expanded
    val rows=produceState<List<Int>>(emptyList(),json,opened,filter) {
        if(filter.isNotEmpty()) delay(100)
        value=withContext(Dispatchers.Default) {json.visible(opened,filter)}
    }.value
    var previousQuery by remember {mutableStateOf("")}
    LaunchedEffect(query) {
        if(previousQuery!=query) list.scrollToItem(0)
        previousQuery=query
    }
    Column(Modifier.fillMaxSize()) {
        if(find) ViewerFind(query,{query=it},"${rows.size} results",{find=false;query=""},placeholder="Find keys or values")
        else ViewerHeader(file,"JSON · ${fields.first().summary}",mode=ViewerAction.source(source),
            tool=ViewerAction.search("Find keys or values") {find=true})
        if(rows.isEmpty() && query.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f),contentAlignment=Alignment.Center) {Text("No matching values")}
        } else LazyColumn(Modifier.fillMaxWidth().weight(1f),state=list,contentPadding=PaddingValues(vertical=8.dp)) {
            items(rows.size,key={rows[it]}) {position->
                val index=rows[position]
                val field=fields[index]
                val group=field.children>0
                val open=index in expanded
                val filtering=query.isNotEmpty()
                val indent=if(filtering) 0 else (field.depth-1).coerceIn(0,6)
                Row(Modifier.fillMaxWidth().background(if(group && open && !filtering) colors.surfaceContainerLow else colors.surface)
                    .semantics {if(group && !filtering) stateDescription=if(open) "Expanded" else "Collapsed"}
                    .clickable {
                        if(group && !filtering) expanded=if(open) expanded-index else expanded+index
                        else selected=index
                    }.padding(start=(12+indent*16).dp,end=16.dp).heightIn(min=48.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    if(group && !filtering) {
                        ChromeSymbol(if(open) ChromeIcon.CHEVRON else ChromeIcon.RIGHT,Modifier.size(20.dp),colors.primary)
                    } else Spacer(Modifier.width(20.dp))
                    Spacer(Modifier.width(6.dp))
                    val key=if(filtering) remember(index) {json.path(index)} else field.key
                    Text(key,Modifier.weight(1f).padding(vertical=6.dp),
                        style=SettingsType.paneDetail.copy(fontFamily=MonoUi),maxLines=2,overflow=TextOverflow.MiddleEllipsis)
                    Spacer(Modifier.width(10.dp))
                    val valueColor=when(field.type) {
                        JsonToken.STRING -> colors.primary
                        JsonToken.NUMBER,JsonToken.BOOLEAN -> colors.tertiary
                        else -> colors.onSurfaceVariant
                    }
                    Text(field.summary.take(180),Modifier.weight(.85f,fill=false).padding(vertical=6.dp),maxLines=2,
                        overflow=TextOverflow.Ellipsis,color=valueColor,
                        style=if(group) SettingsType.detail else SettingsType.paneDetail.copy(fontFamily=MonoUi))
                }
            }
        }
        if(!find && branches.isNotEmpty()) {
            ViewerFooter {
                TextButton(onClick={expanded=emptySet()},enabled=expanded.isNotEmpty(),modifier=Modifier.weight(1f)) {Text("Collapse all")}
                TextButton(onClick={expanded=branches},enabled=expanded.size<branches.size,modifier=Modifier.weight(1f)) {Text("Expand all")}
            }
        }
    }
    if(selected>=0) JsonDetails(json,selected) {selected=-1}
}

@Composable private fun JsonDetails(json: PreviewJson,index: Int,close: ()->Unit) {
    val context=LocalContext.current
    val path=remember(json,index) {json.path(index)}
    val field=json.fields[index]
    val title=when(field.type) {
        JsonToken.BEGIN_OBJECT -> "Object"
        JsonToken.BEGIN_ARRAY -> "Array"
        else -> field.type.name.lowercase().replaceFirstChar {it.uppercase()}
    }
    AlertDialog(onDismissRequest=close,title={Text(title,style=SettingsType.title)},text={
        SelectionContainer {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Text(path,style=SettingsType.paneDetail.copy(fontFamily=MonoUi),color=MaterialTheme.colorScheme.primary)
                Text(field.summary,style=SettingsType.body)
            }
        }
    },confirmButton={TextButton(onClick=close) {Text("Done")}},dismissButton={
        Row {
            TextButton(onClick={context.copyPreviewText("Path",path);close()}) {Text("Copy path")}
            if(!field.branch) TextButton(onClick={context.copyPreviewText("Value",field.value);close()}) {Text("Copy value")}
        }
    })
}
