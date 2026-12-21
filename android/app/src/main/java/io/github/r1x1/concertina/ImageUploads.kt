package io.github.r1x1.concertina

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.system.Os
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import java.io.DataInputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal data class ImageTarget(val server: String,val endpoint: String,val session: String,val block: String,
    val navigation: Long,val serverSwitch: Long,val program: ProgramKind,val label: String,val route: RexHost = RexHost.Local)
internal enum class ImagePhase { PREPARING, UPLOADING, FINISHING, SUCCESS, FAILED }
internal data class ImageUploadStatus(val target: ImageTarget,val phase: ImagePhase,
    val progress: Float=0f,val error: String="",val retrySafe: Boolean=true,
    val fileNumber: Int=1,val totalFiles: Int=1,
    val fileName: String="",val bytesSent: Long=0L,val bytesTotal: Long=0L)
internal data class PreparedUpload(val source: TransferFile, val name: String, val size: Long = source.length)
internal val imageMimeTypes=arrayOf("image/png","image/jpeg","image/webp","image/gif")

internal fun imageExtension(header: ByteArray): String? = when {
    header.take(8).toByteArray().contentEquals(byteArrayOf(0x89.toByte(),80,78,71,13,10,26,10))->"png"
    header.size>=3 && header[0]==0xff.toByte() && header[1]==0xd8.toByte() && header[2]==0xff.toByte()->"jpg"
    header.size>=6 && String(header,0,6,Charsets.US_ASCII) in listOf("GIF87a","GIF89a")->"gif"
    header.size>=12 && String(header,0,4,Charsets.US_ASCII)=="RIFF" && String(header,8,4,Charsets.US_ASCII)=="WEBP"->"webp"
    else->null
}

/** Use the last path component, falling back to image.<extension> or file. */
internal fun uploadName(displayName: String?,header: ByteArray): String {
    val name=displayName.orEmpty().substringAfterLast('/').filter {it>=' ' && it!='\u007f'}.trim()
    if(name.isNotEmpty() && name!="." && name!="..") return name
    return imageExtension(header)?.let {"image.$it"} ?: "file"
}

internal class ImageUploads(private val context: Context,private val scope: CoroutineScope,
    private val native: RexUploadBackend=RexImageUpload()) {
    var state by mutableStateOf<ImageUploadStatus?>(null);private set
    var notice by mutableStateOf("")
    private var job: Job?=null
    private var prepared: PreparedUpload?=null
    val retryable: Boolean get()=prepared!=null && state?.retrySafe==true
    private var operation=0L
    private val directory=File(context.cacheDir,"image-uploads")
    private var files = emptyList<Uri>()

    fun start(uri: Uri,target: ImageTarget,onCopied: ()->Unit={}): Boolean = start(listOf(uri), target, onCopied)

    fun start(uris: List<Uri>,target: ImageTarget,onCopied: ()->Unit={}): Boolean {
        if (uris.isEmpty()) {onCopied();return false}
        if(state?.phase==ImagePhase.SUCCESS) clear()
        if(state!=null) {onCopied();notice="Finish or cancel the current upload first.";return false}
        if(uris.any {it.scheme!="content"}) {onCopied();notice="Choose a file from your clipboard or file picker";return false}
        files = uris.toList()
        state=ImageUploadStatus(target,ImagePhase.PREPARING,totalFiles=uris.size)
        launchUpload(onCopied)
        return true
    }

    private fun launchUpload(onCopied: () -> Unit = {}) {
        val released = AtomicBoolean(false)
        val release = { if (released.compareAndSet(false, true)) onCopied() }
        val id = ++operation
        val uploadJob = scope.launch(start = CoroutineStart.LAZY) {
            var backend=native
            var opening: PreparedUpload? = null
            try {
                if(files.size>1) backend=native.beginSelection()
                val current = checkNotNull(state)
                for (index in (current.fileNumber - 1)..files.lastIndex) {
                    state = current.copy(phase = ImagePhase.PREPARING, error = "", progress = 0f, fileNumber = index + 1, fileName = "", bytesSent = 0L, bytesTotal = 0L)
                    val uri = files[index]
                    val ready = prepared ?: withContext(Dispatchers.IO) {
                        prepare(uri).also { opening = it }
                    }
                    prepared = ready
                    opening = null
                    release()
                    state = state?.copy(fileName = ready.name, bytesTotal = ready.size, bytesSent = 0L)
                    if (!upload(id,backend)) return@launch
                    prepared = null
                    // Failure to release a read handle cannot undo a confirmed upload.
                    withContext(Dispatchers.IO + NonCancellable) { runCatching { ready.source.close() } }
                    currentCoroutineContext().ensureActive()
                }
                state = state?.copy(phase = ImagePhase.SUCCESS, progress = 1f, bytesSent = state?.bytesTotal ?: 0L)
                delay(1_600)
                if (id == operation) clear()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (id == operation) state = state?.copy(phase = ImagePhase.FAILED,
                    error = error.message ?: if (prepared == null) "Could not prepare this file" else "Upload failed")
            } finally {
                backend.endSelection()
                // Cancellation can arrive between opening the file and returning to Main.
                opening?.let { discard(it.source) }
            }
        }
        job = uploadJob
        uploadJob.invokeOnCompletion { release() }
        uploadJob.start()
    }
    private suspend fun prepare(uri: Uri): PreparedUpload {
        val resolver = context.contentResolver
        val displayName = runCatching {
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
        }.getOrNull()
        val asset = resolver.openAssetFileDescriptor(uri, "r") ?: error("This file is no longer available")
        val file = File(directory, UUID.randomUUID().toString())
        try {
            // Never expose the backing file of an asset that grants only a byte range.
            val descriptor = asset.parcelFileDescriptor
            if (asset.startOffset == 0L && asset.declaredLength == AssetFileDescriptor.UNKNOWN_LENGTH && descriptor.statSize > 0) {
                val header = runCatching {
                    val bytes = ByteArray(12)
                    bytes.copyOf(Os.pread(asset.fileDescriptor, bytes, 0, bytes.size, 0L))
                }.getOrNull()
                if (header != null) {
                    return PreparedUpload(TransferFile.Document(descriptor), uploadName(displayName, header))
                }
            }
            // Pipes and asset ranges need a stable, rewindable source for reservations and retries.
            directory.mkdirs()
            directory.listFiles()?.filter {it.lastModified()<System.currentTimeMillis()-24*60*60*1000L}?.forEach {it.delete()}
            asset.createInputStream().use { source ->
                file.outputStream().use { sink -> source.copyLimited(sink, stagingBudget(file.usableSpace), file) }
            }
            val header = ByteArray(minOf(file.length(), 12L).toInt())
            DataInputStream(file.inputStream()).use { it.readFully(header) }
            return PreparedUpload(TransferFile.Staged(file), uploadName(displayName, header))
        } catch (error: Throwable) {
            file.delete()
            asset.close()
            throw error
        }
    }
    private suspend fun upload(id: Long,backend: RexUploadBackend): Boolean {
        val current=checkNotNull(state)
        val image=prepared ?: error("Choose the file again to retry")
        val result=backend.upload(current.target,image) {phase,sent,total->
            if(id==operation) {
                val totalBytes = if (total > 0) total else image.size
                val progress = if (totalBytes > 0) (sent.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f) else 0f
                val nextPhase = when(phase) {"preparing"->ImagePhase.PREPARING;"finishing"->ImagePhase.FINISHING;else->ImagePhase.UPLOADING}
                state=state?.copy(phase=nextPhase,progress=progress,fileName=image.name,bytesTotal=totalBytes,bytesSent=sent)
            }
        }
        if(id!=operation) return false
        when(result.phase) {
            "done"->return true
            "uncertain"->state=state?.copy(phase=ImagePhase.FAILED,error=result.error,retrySafe=false)
            "failed"->state=state?.copy(phase=ImagePhase.FAILED,error=result.error)
            "canceled"->clear()
            "unsupported"->state=state?.copy(phase=ImagePhase.FAILED,error="Update the Rex server to enable file uploads (API revision 11 or newer).")
            else->error("Unexpected upload state")
        }
        return false
    }
    fun retry() {
        if(state?.phase!=ImagePhase.FAILED || !retryable) return
        launchUpload()
    }
    fun cancel() {
        if(state?.phase==ImagePhase.FINISHING) notice="Upload stopped while finishing. Check the original terminal before trying again."
        clear()
    }
    private fun clear() {
        operation++;job?.cancel();job=null
        files = emptyList()
        prepared?.let { discard(it.source) }
        prepared=null
        state=null
    }
    private fun discard(source: TransferFile) {
        scope.launch(Dispatchers.IO + NonCancellable) { runCatching { source.close() } }
    }
    fun forget(serverId: String) {if(state?.target?.server==serverId) cancel()}
    fun close()=cancel()
}

internal fun pasteTerminalClipboard(context: Context,onImage: (Uri)->Boolean,onText: (String)->Unit): Boolean {
    val clip=(context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip ?: return false
    if(clip.itemCount==0) return false
    val item=clip.getItemAt(0);val uri=item.uri
    // A copied file (image or not) uploads; copied text, including text exposed as a URI, pastes.
    val type=uri?.let {runCatching {context.contentResolver.getType(it)}.getOrNull()}
    val file=uri!=null && uri.scheme=="content" && (clip.description.hasMimeType("image/*") || (type!=null && !type.startsWith("text/")))
    return if(file) onImage(uri!!)
        else {val text=item.coerceToText(context)?.toString().orEmpty();if(text.isEmpty()) false else {onText(text);true}}
}
