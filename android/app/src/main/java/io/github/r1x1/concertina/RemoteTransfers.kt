package io.github.r1x1.concertina

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class RemotePane(val server: ServerProfile, val session: String, val block: String, val wsl: Boolean) {
    fun request(): JSONObject = JSONObject().put("endpoint", server.endpoint).put("session", session).put("block", block)
}

internal data class FolderTransfer(val pane: RemotePane, val upload: Boolean, val title: String,
    val bytes: Long = 0, val total: Long = 0, val finishing: Boolean = false)

internal class RemoteTransfers(private val context: Context, private val scope: CoroutineScope) {
    var active by mutableStateOf<FolderTransfer?>(null)
        private set
    var notice by mutableStateOf("")
    var error by mutableStateOf(false)
        private set
    var changes by mutableStateOf(0)
        private set
    private var job: Job? = null

    fun cancel() { job?.cancel() }
    fun forget(id: String) {
        if (active?.pane?.server?.id == id) cancel()
    }

    fun upload(pane: RemotePane, directory: String, uris: List<Uri>, folder: Boolean) {
        start(FolderTransfer(pane, true, "Preparing upload")) { staged ->
            val counts = context.packDocuments(uris, folder, staged)
            val request = pane.request().put("directory", directory).put("roots", counts.roots)
                .put("entries", counts.entries).put("size", counts.bytes)
            transfer(request, staged, true)
            "Uploaded to $directory"
        }
    }

    fun download(pane: RemotePane, directory: String, items: Map<String, Boolean>, destination: Uri) {
        start(FolderTransfer(pane, false, "Preparing download")) { staged ->
            val request = pane.request().put("paths", JSONArray(items.keys.map { directory + it }))
                .put("max_bytes", stagingBudget(staged.usableSpace))
            transfer(request, staged, false)
            currentCoroutineContext().ensureActive()
            active = active?.copy(title = "Saving to device", bytes = 0, total = 0)
            val links = context.contentResolver.saveDocuments(destination, staged, items)
            if (links == 0) "Saved to device" else "Saved to device. Skipped $links symbolic links."
        }
    }

    private fun start(initial: FolderTransfer, action: suspend (File) -> String) {
        if (active != null) return
        active = initial
        notice = ""
        error = false
        job = scope.launch {
            try {
                notice = withContext(Dispatchers.IO) {
                    TemporaryDownloads.stage(context.cacheDir, action)
                }
            } catch (canceled: CancellationException) {
                notice = if (initial.upload && active?.finishing == true)
                    "Check the remote folder before trying again." else "Transfer canceled"
                throw canceled
            } catch (failure: Exception) {
                error = true
                notice = (failure as? IllegalStateException)?.message?.takeUnless { it == "Check failed." }
                    ?: "Couldn’t complete the transfer. Check the selection and folder permissions."
            } finally {
                if (initial.upload) changes++
                active = null
                job = null
            }
        }
    }

    private suspend fun transfer(request: JSONObject, staged: File, upload: Boolean) {
        currentCoroutineContext().ensureActive()
        val direction = if (upload) "upload" else "download"
        val payload = request.put("archive", true).put("path", staged.absolutePath)
            .put("ref", "$direction:${UUID.randomUUID()}").toString()
        val handle = if (upload) NativeBridge.uploadCreate(payload) else NativeBridge.downloadCreate(payload)
        val destroy = if (upload) NativeBridge::uploadDestroy else NativeBridge::downloadDestroy
        try {
            var revision = 0L
            while (true) {
                val status = awaitTransfer(handle, revision, destroy)
                revision = status.getLong("revision")
                val phase = status.getString("phase")
                when (phase) {
                    "done" -> return
                    "unsupported" -> error("This Rex server doesn’t offer filesystem transfers.")
                    "uncertain" -> error("Check the remote folder before trying again.")
                    "failed", "canceled" -> error(when {
                        "staging limit" in status.optString("error") -> "Not enough temporary space for this download."
                        "code=too_large" in status.optString("error") -> "This selection exceeds the Rex server’s $direction limit."
                        "literal paths" in status.optString("error") -> "Rex can’t copy paths containing *, ? or [ as a group."
                        else -> "Rex couldn’t $direction this selection. Check the folder and its permissions."
                    })
                    "sending", "receiving", "finishing" -> active = active?.copy(
                        title = if (phase == "finishing") "Finishing upload" else if (upload) "Uploading" else "Downloading",
                        bytes = status.optLong("sent"), total = status.optLong("total"), finishing = phase == "finishing")
                }
            }
        } finally { destroy(handle) }
    }
}
