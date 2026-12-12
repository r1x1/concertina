package io.github.r1x1.concertina

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

internal data class FileDownloadTarget(val server: ServerProfile,val session: String,val block: String,val path: String,
    val wsl: Boolean=false,val line: Int?=null,val endLine: Int?=null) {
    val source: String get()=if(wsl) wslFilePath(path,server.wslDistribution) else path
    val name=path.substringAfterLast('/').takeUnless {it.isBlank() || it=="." || it==".."} ?: "Download"
}

internal data class CompletedDownload(
    val target: FileDownloadTarget,
    val destination: Uri,
    val mimeType: String,
    val bytesTotal: Long,
)

internal data class PreviewFailure(val target: FileDownloadTarget,val message: String,val received: Boolean)

internal class FileDownloads(private val context: Context,private val scope: CoroutineScope,
    private val receive: suspend (FileDownloadTarget, File, (Long, Long)->Unit)->Unit = ::receiveDownload,
) {
    init {scope.launch(Dispatchers.IO) {TemporaryDownloads.prepare(context.cacheDir)}}
    var viewing by mutableStateOf<FileDownloadTarget?>(null)
        private set
    var preview by mutableStateOf<FilePreview?>(null)
        private set
    var failure by mutableStateOf<PreviewFailure?>(null)
        private set
    var prompt by mutableStateOf<FileDownloadTarget?>(null)
    var pendingSave: FileDownloadTarget?=null
    var notice by mutableStateOf("")
    var active by mutableStateOf<FileDownloadTarget?>(null)
        private set
    var fraction by mutableStateOf<Float?>(null)
        private set
    var bytesReceived by mutableLongStateOf(0L)
        private set
    var bytesTotal by mutableLongStateOf(0L)
        private set
    var completed by mutableStateOf<CompletedDownload?>(null)
    private var job: Job?=null

    fun offer(target: FileDownloadTarget) {
        if(active==null && pendingSave==null && prompt==null && failure==null) prompt=target
        else notice="Finish the current file download before starting another."
    }

    fun cancel() {failure=null;job?.cancel()}

    fun recover(item: PreviewFailure) {
        if(failure!==item) return
        failure=null
        if(item.received) offer(item.target) else open(item.target)
    }

    fun dismissCompleted(item: CompletedDownload) {
        if(completed==item) {
            completed=null
            if(notice=="Saved ${item.target.name}") notice=""
        }
    }

    fun openCompleted(item: CompletedDownload) {
        val intent=Intent(Intent.ACTION_VIEW)
            .setDataAndType(item.destination,item.mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching {context.startActivity(intent)}.onFailure {error->
            completed=null
            notice=if(error is ActivityNotFoundException) "No app can open ${item.target.name}." else "Could not open ${item.target.name}."
        }
    }

    fun shareCompleted(item: CompletedDownload) {
        val send=Intent(Intent.ACTION_SEND)
            .setType(item.mimeType)
            .putExtra(Intent.EXTRA_STREAM,item.destination)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser=Intent.createChooser(send,"Share ${item.target.name}")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching {context.startActivity(chooser)}.onFailure {
            completed=null
            notice="No app can share ${item.target.name}."
        }
    }

    fun forget(serverId: String) {
        var canceled=false
        if(prompt?.server?.id==serverId) {prompt=null;canceled=true}
        if(pendingSave?.server?.id==serverId) {pendingSave=null;canceled=true}
        if(active?.server?.id==serverId) {job?.cancel();canceled=true}
        if(failure?.target?.server?.id==serverId) failure=null
        if(completed?.target?.server?.id==serverId) completed=null
        if(canceled) notice="The download was canceled because the server changed or was removed."
    }

    fun open(target: FileDownloadTarget) {
        if(active!=null || pendingSave!=null || prompt!=null || failure!=null) {
            notice="Finish the current file download before starting another."
            return
        }
        transfer(target,null)
    }

    fun start(target: FileDownloadTarget,destination: Uri) = transfer(target,destination)

    private fun transfer(target: FileDownloadTarget,destination: Uri?) {
        if(active!=null) return
        active=target
        viewing=target.takeIf {destination==null}
        completed=null
        notice=""
        job=scope.launch {
            var receivedFile=false
            try {
                val savedBytes=withContext(Dispatchers.IO) {
                    TemporaryDownloads.stage(context.cacheDir) {file->
                        receive(target,file) {received,total->
                            bytesReceived=received.coerceAtLeast(0L)
                            bytesTotal=total.coerceAtLeast(0L)
                            if(total>0) fraction=(received.toDouble()/total).toFloat().coerceIn(0f,1f)
                        }
                        currentCoroutineContext().ensureActive()
                        val size=file.length()
                        if(destination==null) {
                            receivedFile=true
                            showTemporaryPreview(file,target.name) {content->
                                withContext(Dispatchers.Main.immediate) {
                                    bytesTotal=size
                                    preview=content
                                    // Keep seekable descriptors alive until dismissal.
                                    awaitCancellation()
                                }
                            }
                        } else saveFile(file,destination)
                        size
                    }
                }
                if(destination!=null) {
                    val mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(target.name.substringAfterLast('.',"").lowercase())
                    notice="Saved ${target.name}"
                    completed=CompletedDownload(target,destination,mime ?: "application/octet-stream",savedBytes)
                }
            } catch(canceled: CancellationException) {
                throw canceled
            } catch(error: Exception) {
                currentCoroutineContext().ensureActive()
                if(destination!=null) notice=downloadError(target,error)
                else failure=PreviewFailure(target,
                    if(receivedFile) previewError(error) else downloadError(target,error),receivedFile)
            } finally {
                viewing=null
                preview=null
                active=null
                fraction=null
                bytesReceived=0L
                bytesTotal=0L
                job=null
            }
        }
    }

    // Once the selected document is opened, finish replacing it even if
    // cancellation arrives. Stopping mid-copy can corrupt an existing file.
    private suspend fun saveFile(file: File,destination: Uri) = withContext(NonCancellable) {
        val output=context.contentResolver.openOutputStream(destination,"wt")
            ?: error("Android couldn't open the selected destination.")
        output.use {out->file.inputStream().use {it.copyTo(out)}}
    }
}

internal fun previewError(error: Exception): String=when(error) {
    is java.util.zip.ZipException -> "The archive is damaged or uses an unsupported format."
    is SecurityException -> "The document may be encrypted or password protected."
    else -> "This file is damaged or uses a format the viewer can’t display."
}

internal fun downloadError(target: FileDownloadTarget,error: Exception): String {
    val message=error.message.orEmpty()
    return when {
        "is a directory" in message || "not a regular file" in message -> "${target.name} isn’t a regular file."
        "code=not_found" in message || "does not exist" in message ->
            "Couldn’t find ${target.name} on ${target.server.label}." +
                if(target.wsl) " Check the path and WSL distribution (${target.server.wslDistribution})." else ""
        "staging limit" in message -> "There isn’t enough temporary space for this file, or it exceeds 256 MB."
        "code=" in message || "com.superlogical." in message -> "Rex couldn’t read ${target.name}. Check the file and its permissions."
        error is IllegalStateException && message.isNotBlank() -> message
        else -> "Couldn’t open ${target.name} on ${target.server.label}. Try the link again."
    }
}

private suspend fun receiveDownload(target: FileDownloadTarget,staged: File,progress: (Long,Long)->Unit) {
    val request=JSONObject().put("endpoint",target.server.endpoint)
        .put("session",target.session).put("block",target.block)
        .put("max_bytes",(staged.usableSpace - 64L * 1024 * 1024).coerceAtLeast(0))
        .put("source",target.source).put("path",staged.absolutePath).put("ref","download:${UUID.randomUUID()}")
    val handle=NativeBridge.downloadCreate(request.toString())
    check(handle!=0L) {"Could not start the Rex download."}
    try {
        var revision=0L
        while(true) {
            val status=awaitTransfer(handle,revision,NativeBridge::downloadDestroy)
            revision=status.optLong("revision")
            when(status.getString("phase")) {
                "done" -> break
                "unsupported" -> error("Update this Rex server to download files.")
                "failed","uncertain","canceled" -> error(status.optString("error").ifBlank {"Rex could not download this file."})
                "receiving" -> progress(status.optLong("sent"),status.optLong("total"))
            }
        }
    } finally {NativeBridge.downloadDestroy(handle)}
}

@Composable internal fun FileDownloadDialogs(downloads: FileDownloads,beforePicker: (()->Unit)->Unit) {
    val save=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {result->
        val target=downloads.pendingSave
        downloads.pendingSave=null
        val destination=result.data?.data
        if(result.resultCode==android.app.Activity.RESULT_OK && target!=null && destination!=null) downloads.start(target,destination)
    }
    val active=downloads.active
    val completed=downloads.completed
    val prompt=downloads.prompt
    val scheme=MaterialTheme.colorScheme
    val viewing=downloads.viewing
    if(viewing!=null) {
        FileViewer(viewing,downloads.preview,downloads.fraction,downloads.bytesReceived,downloads.bytesTotal,downloads::cancel)
        return
    }
    downloads.failure?.let {failure->
        val context=LocalContext.current
        AlertDialog(onDismissRequest=downloads::cancel,title={
            Text(if(failure.received) "Preview unavailable" else "File unavailable",style=SettingsType.title)
        },text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(failure.message,style=SettingsType.body)
                Text(failure.target.server.label,style=SettingsType.section,color=scheme.primary)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(failure.target.path,Modifier.weight(1f),style=SettingsType.paneDetail.copy(fontFamily=MonoUi))
                    ChromeButton(ChromeIcon.COPY,"Copy path") {context.copyPreviewText("Path",failure.target.path)}
                }
            }
        },confirmButton={
            TextButton(onClick={downloads.recover(failure)}) {Text(if(failure.received) "Save as…" else "Try again")}
        },dismissButton={TextButton(onClick=downloads::cancel) {Text("Close")}})
        return
    }
    if (active != null) FloatingNotice(active, timeout = null) {
        val fullWidth=LocalNoticeFillsWidth.current
        val width=if(fullWidth) Modifier.fillMaxWidth() else Modifier.widthIn(max=320.dp)
        val determinate=downloads.fraction!=null
        val sizeDetail=formatTransferProgress(downloads.bytesReceived,downloads.bytesTotal)
        val detail=listOf(active.server.label,sizeDetail).filter {it.isNotBlank()}.joinToString(" · ")
        Row(
            width.semantics {paneTitle="File download"}.floatingTransferPadding(fullWidth)
                .then(if(fullWidth) Modifier.padding(start=14.dp,end=2.dp,top=6.dp,bottom=6.dp) else Modifier),
            horizontalArrangement=Arrangement.spacedBy(8.dp),
            verticalAlignment=Alignment.CenterVertically,
        ) {
            Box(Modifier.width(18.dp),contentAlignment=Alignment.Center) {
                TransferProgressRing(
                    progress=downloads.fraction ?: 0f,
                    indeterminate=!determinate,
                    color=scheme.primary,
                    success=false,
                )
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),itemVerticalAlignment=Alignment.CenterVertically) {
                    Text("Downloading",style=SettingsType.paneTitle,color=scheme.onSurface)
                    downloads.fraction?.let {TransferPercentage((it.coerceIn(0f,1f)*100).roundToInt())}
                }
                Text(active.name,style=SettingsType.detail.copy(fontFamily=MonoUi),color=scheme.onSurfaceVariant,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
                if(detail.isNotBlank()) Text(detail,style=SettingsType.detail,color=scheme.onSurfaceVariant,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            TextButton(onClick=downloads::cancel,modifier=Modifier.heightIn(min=48.dp)) {Text("Cancel")}
        }
    }
    if (prompt == null && completed != null) FloatingNotice(
        completed,
        timeout=10_000L,
        onDismiss={downloads.dismissCompleted(completed)},
    ) {
        val fullWidth=LocalNoticeFillsWidth.current
        val width=if(fullWidth) Modifier.fillMaxWidth() else Modifier.widthIn(max=320.dp)
        val accent=workspaceConnectedColor()
        val detail=listOf(
            completed.bytesTotal.takeIf {it>0L}?.let(::formatTransferBytes).orEmpty(),
            completed.target.server.label,
        ).filter {it.isNotBlank()}.joinToString(" · ")
        Column(width.floatingTransferPadding(fullWidth)) {
            Row(
                modifier=if(fullWidth) Modifier.padding(start=14.dp,end=14.dp,top=12.dp) else Modifier,
                horizontalArrangement=Arrangement.spacedBy(10.dp),
                verticalAlignment=Alignment.Top,
            ) {
                Box(
                    Modifier.size(30.dp).background(accent.copy(alpha=.14f),RoundedCornerShape(10.dp)),
                    contentAlignment=Alignment.Center,
                ) {
                    ChromeSymbol(ChromeIcon.CHECK,Modifier.size(16.dp),accent)
                }
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)) {
                    Text("Saved ${completed.target.name}",style=SettingsType.paneTitle,color=scheme.onSurface,
                        maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(detail.isNotBlank()) Text(detail,style=SettingsType.detail,color=scheme.onSurfaceVariant,
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            }
            FlowRow(
                Modifier.align(Alignment.End).inlineTransferActions(fullWidth),
                horizontalArrangement=Arrangement.spacedBy(4.dp,Alignment.End),
            ) {
                TextButton(
                    onClick={downloads.shareCompleted(completed)},
                    modifier=Modifier.heightIn(min=48.dp).semantics {contentDescription="Share downloaded file"},
                ) {Text("Share")}
                FilledTonalButton(
                    onClick={downloads.openCompleted(completed)},
                    modifier=Modifier.heightIn(min=48.dp).semantics {contentDescription="Open downloaded file"},
                    contentPadding=PaddingValues(horizontal=16.dp,vertical=8.dp),
                ) {Text("Open")}
            }
        }
    }
    if (prompt != null) {
        val target=prompt
        AlertDialog(onDismissRequest={downloads.prompt=null},title={Text("Download file?", style = SettingsType.title)},
            text={
                Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text("Save ${target.name} from ${target.server.label}?")
                    Text(target.path,style=SettingsType.detail.copy(fontFamily=MonoUi),
                        color=MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton={TextButton(onClick={
                beforePicker {
                    if(downloads.prompt!=target) return@beforePicker
                    downloads.prompt=null
                    downloads.pendingSave=target
                    val mime=MimeTypeMap.getSingleton().getMimeTypeFromExtension(target.name.substringAfterLast('.',"").lowercase())
                    val destination=Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                        .setType(mime ?: "application/octet-stream").putExtra(Intent.EXTRA_TITLE,target.name)
                    runCatching {save.launch(destination)}.onFailure {
                        downloads.pendingSave=null
                        downloads.notice="Android couldn't open the file picker."
                    }
                }
            }) {Text("Save as…")}},
            dismissButton={TextButton(onClick={downloads.prompt=null}) {Text("Cancel")}})
    }
    if (prompt == null && completed == null) MessageNotice(downloads.notice) { downloads.notice = "" }
}
