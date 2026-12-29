package io.github.r1x1.concertina

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class FileDownloadTarget(val server: ServerProfile,val session: String,val block: String,val path: String,
    val wsl: Boolean=false,val line: Int?=null,val endLine: Int?=null, val route: RexHost = RexHost.Local) {
    val location get() = route.location(server.label)
    val source: String get()=if(wsl) wslFilePath(path,server.wslDistribution) else path
    val name=path.substringAfterLast('/').substringAfterLast('\\').takeUnless {it.isBlank() || it=="." || it==".."} ?: "Download"
}

internal data class CompletedDownload(
    val target: FileDownloadTarget,
    val destination: Uri,
    val mimeType: String,
    val bytesTotal: Long,
)

internal data class PreviewFailure(val target: FileDownloadTarget,val message: String,val received: Boolean,
    val fallback: TextFallback?=null)

internal enum class PreviewDispatch { OPENED, BUSY, CANCELED, UNSUPPORTED, FAILED }

internal class FileDownloads(private val context: Context,private val scope: CoroutineScope,
    private val receive: suspend (FileDownloadTarget, TransferFile, (Long, Long)->Unit)->Unit = ::receiveDownload,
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
    /** Files to swipe between, including the one on screen. Empty for a file opened on its own. */
    var gallery by mutableStateOf(emptyList<FileDownloadTarget>())
        private set
    private var job: Job?=null
    private var current: Any?=null

    fun offer(target: FileDownloadTarget) {
        if(active==null && pendingSave==null && prompt==null && failure==null) prompt=target
        else notice="Finish the current file download before starting another."
    }

    fun cancel() {
        failure=null
        if(job==null) gallery=emptyList()
        job?.cancel()
    }

    fun recover(item: PreviewFailure) {
        if(failure!==item) return
        failure=null
        if(item.received) offer(item.target) else open(item.target,gallery)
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

    private val occupied get() = active!=null || pendingSave!=null || prompt!=null || failure!=null

    // Signal the caller from the transfer itself. The preview window might
    // not have drawn a frame before Rex's client.perform deadline.
    suspend fun openRequested(target: FileDownloadTarget): PreviewDispatch {
        if (occupied) return PreviewDispatch.BUSY
        val dispatch = CompletableDeferred<PreviewDispatch>()
        gallery = emptyList()
        transfer(target,null,dispatch)
        return dispatch.await()
    }

    fun open(target: FileDownloadTarget,files: List<FileDownloadTarget> = emptyList()) {
        if(occupied) {
            notice="Finish the current file download before starting another."
            return
        }
        gallery=if(files.size>1 && target in files) files else emptyList()
        transfer(target,null)
    }

    /** Move the open viewer to another file in the gallery. */
    fun show(target: FileDownloadTarget) {
        val shown=viewing ?: failure?.target
        if(shown==null || shown==target || target !in gallery || job?.isCancelled==true) return
        failure=null
        transfer(target,null,replace=job)
    }

    fun start(target: FileDownloadTarget,destination: Uri) = transfer(target,destination)

    private fun transfer(target: FileDownloadTarget,destination: Uri?,dispatch: CompletableDeferred<PreviewDispatch>?=null,
        replace: Job?=null) {
        if(active!=null && replace==null) return
        val token=Any()
        current=token
        active=target
        clearProgress()
        viewing=target.takeIf {destination==null}
        completed=null
        notice=""
        job=scope.launch {
            var receivedFile=false
            try {
                // The previous file releases its player and temporary storage first.
                replace?.cancelAndJoin()
                val savedBytes=withContext(Dispatchers.IO) {
                    val progress = { received: Long, total: Long ->
                        if (received>0 && received<total) dispatch?.complete(PreviewDispatch.OPENED)
                        if (current===token) {
                            bytesReceived=received.coerceAtLeast(0L)
                            bytesTotal=total.coerceAtLeast(0L)
                            if(total>0) fraction=(received.toDouble()/total).toFloat().coerceIn(0f,1f)
                        }
                    }
                    if (destination != null) {
                        context.contentResolver.emptyDownloadDocument(destination)?.use { document ->
                            receive(target, document, progress)
                            document.descriptor.checkError()
                            return@withContext document.length
                        }
                    }
                    TemporaryDownloads.stage(context.cacheDir) {file->
                        receive(target,TransferFile.Staged(file),progress)
                        currentCoroutineContext().ensureActive()
                        val size=file.length()
                        if(destination==null) {
                            receivedFile=true
                            showTemporaryPreview(file,target.name) {content->
                                withContext(Dispatchers.Main.immediate) {
                                    if(content is TextFallback) {
                                        failure=PreviewFailure(target,TextFallback.MESSAGE,true,content)
                                        dispatch?.complete(PreviewDispatch.UNSUPPORTED)
                                    } else {
                                        bytesTotal=size
                                        preview=content
                                        dispatch?.complete(PreviewDispatch.OPENED)
                                        // Keep seekable descriptors alive until dismissal.
                                        awaitCancellation()
                                    }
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
                dispatch?.complete(if(receivedFile) PreviewDispatch.UNSUPPORTED else PreviewDispatch.FAILED)
            } finally {
                dispatch?.complete(PreviewDispatch.CANCELED)
                if(current===token) {
                    viewing=null
                    active=null
                    clearProgress()
                    job=null
                    if(failure==null) gallery=emptyList()
                }
            }
        }
    }

    private fun clearProgress() {
        preview=null
        fraction=null
        bytesReceived=0L
        bytesTotal=0L
    }

    // Once the selected document is opened, finish replacing it even if
    // cancellation arrives. Stopping mid-copy can corrupt an existing file.
    private suspend fun saveFile(file: File,destination: Uri) = withContext(NonCancellable) {
        val output=context.contentResolver.openOutputStream(destination,"wt")
            ?: error("Android couldn't open the selected destination.")
        output.use {out->file.inputStream().use {it.copyTo(out, 64 * 1024)}}
    }
}

internal fun previewError(error: Exception): String=when(error) {
    is ZipDirectoryTooLarge -> "This archive has too much metadata to preview."
    is java.util.zip.ZipException -> "The archive is damaged or uses an unsupported format."
    is SecurityException -> "The document may be encrypted or password protected."
    else -> "This file is damaged or uses a format the viewer can’t display."
}

internal fun downloadError(target: FileDownloadTarget,error: Exception): String {
    val message=error.message.orEmpty()
    return when {
        "is a directory" in message || "not a regular file" in message -> "${target.name} isn’t a regular file."
        "code=not_found" in message || "does not exist" in message ->
            "Couldn’t find ${target.name} on ${target.location}." +
                if(target.wsl) " Check the path and WSL distribution (${target.server.wslDistribution})." else ""
        "staging limit" in message -> "There isn’t enough temporary space for this file."
        "code=too_large" in message -> "This file exceeds the Rex server’s download limit."
        "code=" in message || "com.superlogical." in message -> "Rex couldn’t read ${target.name}. Check the file and its permissions."
        error is IllegalStateException && message.isNotBlank() -> message
        else -> "Couldn’t open ${target.name} on ${target.location}. Try the link again."
    }
}

private suspend fun receiveDownload(target: FileDownloadTarget,output: TransferFile,progress: (Long,Long)->Unit) {
    currentCoroutineContext().ensureActive()
    val budget = when (output) {
        is TransferFile.Staged -> stagingBudget(output.file.usableSpace)
        is TransferFile.Document -> output.availableBytes()
    }
    val request=JSONObject().put("endpoint",target.server.endpoint)
        .put("session",target.session).put("block",target.block).put("route",target.route.id)
        .put("max_bytes",budget)
        .put("source",target.source).put("ref","download:${UUID.randomUUID()}")
    val handle=output.start(request,NativeBridge::downloadCreate)
    check(handle!=0L) {"Could not start the Rex download."}
    try {
        var revision=0L
        while(true) {
            val status=awaitTransfer(handle,revision,NativeBridge::downloadDestroy)
            revision=status.optLong("revision")
            when(status.getString("phase")) {
                "done" -> break
                "unsupported" -> error("Update this Rex server to download files.")
                "failed","uncertain","canceled" -> {
                    val message = status.optString("error")
                    if (output is TransferFile.Document && "staging limit" in message) {
                        error("There isn’t enough space at the selected destination.")
                    }
                    error(message.ifBlank {"Rex could not download this file."})
                }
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
    val shown=viewing ?: downloads.failure?.target
    if(shown!=null && shown in downloads.gallery) {
        FileGallery(downloads,shown)
        return
    }
    if(viewing!=null) {
        FileViewer(viewing,downloads.preview,downloads.fraction,downloads.bytesReceived,downloads.bytesTotal,downloads::cancel)
        return
    }
    downloads.failure?.let {failure->
        val fallback=failure.fallback
        var viewText by remember(failure) {mutableStateOf(false)}
        if(viewText && fallback!=null) {
            FileViewer(failure.target,fallback,1f,fallback.length,fallback.length,downloads::cancel)
            return
        }
        val context=LocalContext.current
        AlertDialog(onDismissRequest=downloads::cancel,title={
            Text(if(failure.received) "Preview unavailable" else "File unavailable",style=SettingsType.title)
        },text={
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(failure.message,style=SettingsType.body)
                if(fallback!=null) FilledTonalButton(onClick={viewText=true}) {Text("View as text")}
                Text(failure.target.location,style=SettingsType.section,color=scheme.primary)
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
        DownloadNoticeContent(active, downloads.fraction, downloads.bytesReceived, downloads.bytesTotal, downloads::cancel)
    }
    if (prompt == null && completed != null) FloatingNotice(
        completed,
        timeout=10_000L,
        onDismiss={downloads.dismissCompleted(completed)},
    ) {
        SavedFileNoticeContent(completed.target, completed.bytesTotal,
            onShare = { downloads.shareCompleted(completed) },
            onOpen = { downloads.openCompleted(completed) },
        )
    }
    if (prompt != null) {
        val target=prompt
        AlertDialog(onDismissRequest={downloads.prompt=null},title={Text("Download file?", style = SettingsType.title)},
            text={
                Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text("Save ${target.name} from ${target.location}?")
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

@Composable internal fun DownloadNoticeContent(
    target: FileDownloadTarget,
    progress: Float?,
    bytesReceived: Long,
    bytesTotal: Long,
    onCancel: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val sizeDetail = formatTransferProgress(bytesReceived, bytesTotal)
    val detail = listOf(target.location, sizeDetail).filter { it.isNotBlank() }.joinToString(" · ")
    TransferNotice(
        title = "Downloading",
        fileName = target.name,
        progress = progress,
        accent = scheme.primary,
        modifier = Modifier.semantics { paneTitle = "File download" },
        direction = ChromeIcon.DOWN,
        actions = { NoticeAction("Cancel", onClick = onCancel) },
    ) {
        if (detail.isNotBlank()) Text(detail, style = NoticeType.detail, color = scheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable internal fun SavedFileNoticeContent(
    target: FileDownloadTarget,
    bytesTotal: Long,
    onShare: () -> Unit,
    onOpen: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val accent = noticeToneColor(NoticeTone.SUCCESS)
    val detail = listOf(
        bytesTotal.takeIf { it > 0L }?.let(::formatTransferBytes).orEmpty(),
        target.location,
    ).filter { it.isNotBlank() }.joinToString(" · ")
    NoticeLayout(
        accent = accent,
        icon = { ChromeSymbol(ChromeIcon.CHECK, Modifier.size(20.dp), accent) },
        actions = {
            NoticeAction("Share", description = "Share downloaded file", onClick = onShare)
            NoticeAction("Open", primary = true, description = "Open downloaded file", onClick = onOpen)
        },
    ) {
        Text("Saved ${target.name}", style = NoticeType.title, color = scheme.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (detail.isNotBlank()) Text(detail, style = NoticeType.detail, color = scheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
