package io.github.r1x1.concertina

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable internal fun ArchiveViewer(file: ViewerFile,archive: PreviewArchive) {
    if(archive.office is Workbook) return WorkbookViewer(file,archive.office)
    if(archive.office is OfficeReading) return ReadingViewer(file,archive,archive.office)
    var find by remember {mutableStateOf(false)}
    var query by remember {mutableStateOf("")}
    var selected by remember {mutableStateOf<ArchiveMember?>(null)}
    val filter=query
    val sort=LocalFileHandling.current.sortArchive
    val ordered=produceState(if(sort) null else archive.members,archive,sort) {
        value=if(!sort) archive.members else withContext(Dispatchers.Default) {
            archive.members.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) {it.path})
        }
    }.value
    val members=produceState(ordered,ordered,filter) {
        value=if(filter.isBlank() || ordered==null) ordered else withContext(Dispatchers.Default) {
            ordered.filter {it.path.contains(filter,ignoreCase=true)}
        }
    }.value
    Column(Modifier.fillMaxSize()) {
        if(find) ViewerFind(query,{query=it},"${members?.size ?: 0} files",{query="";find=false},placeholder="Find a file")
        else ViewerHeader(file,"ZIP · ${archive.members.size} files${if(archive.partial) " · Partial list" else ""}",
            compactDetail=if(archive.partial) "Partial list" else null,
            tool=ViewerAction.search("Find a file") {find=true})
        if(members==null) {
            Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {CircularProgressIndicator()}
        } else if(members.isEmpty()) {
            Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                Text(if(query.isNotBlank()) "No matching files" else "No files to preview",style=SettingsType.body)
            }
        } else LazyColumn(Modifier.fillMaxSize()) {
            items(members.size,key={members[it].path}) {index->
                val member=members[index]
                Row(Modifier.fillMaxWidth().clickable {selected=member}.heightIn(min=66.dp)
                    .padding(horizontal=18.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                    ChromeSymbol(ChromeIcon.FILE,color=MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)) {
                        Text(member.name,style=SettingsType.paneTitle,maxLines=1,overflow=TextOverflow.MiddleEllipsis)
                        val info=listOf(member.folder,formatTransferBytes(member.size)).filter(String::isNotEmpty)
                        Text(info.joinToString(" · "),style=SettingsType.detail,maxLines=1,overflow=TextOverflow.MiddleEllipsis,
                            color=MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    ChromeSymbol(ChromeIcon.RIGHT,color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(Modifier.padding(start=54.dp),color=MaterialTheme.colorScheme.outlineVariant.copy(.5f))
            }
        }
    }
    selected?.let {member->key(member) {ArchiveEntry(file,archive,member) {selected=null}}}
}

@Composable internal fun ArchiveEntry(file: ViewerFile,archive: PreviewArchive,member: ArchiveMember,close: ()->Unit) {
    val context=LocalContext.current
    val target=remember(member) {file.target.copy(path="${file.target.path}!/${member.path}",line=null,endLine=null)}
    var preview by remember {mutableStateOf<FilePreview?>(null)}
    var error by remember {mutableStateOf<String?>(null)}
    LaunchedEffect(member) {
        try {
            withContext(Dispatchers.IO) {
                archive.preview(context.cacheDir,member) {decoded->
                    withContext(Dispatchers.Main.immediate) {
                        preview=decoded
                        awaitCancellation()
                    }
                }
            }
        } catch(canceled: CancellationException) {throw canceled}
        catch(failure: Exception) {
            error=if(failure is IllegalStateException) failure.message ?: "Can’t preview this entry."
                else "Couldn’t read this entry."
        }
    }
    val message=error
    var viewText by remember(member) {mutableStateOf(false)}
    if(preview is TextFallback && !viewText) {
        AlertDialog(onDismissRequest=close,title={Text(member.name,maxLines=2,overflow=TextOverflow.Ellipsis)},
            text={Text(TextFallback.MESSAGE)},
            confirmButton={TextButton(onClick={viewText=true}) {Text("View as text")}},
            dismissButton={TextButton(onClick=close) {Text("Close")}})
    } else if(message==null) FileViewer(target,preview,null,0,member.size,close)
    else AlertDialog(onDismissRequest=close,title={Text(member.name,maxLines=2,overflow=TextOverflow.Ellipsis)},
        text={Text(message)},confirmButton={TextButton(onClick=close) {Text("OK")}})
}
