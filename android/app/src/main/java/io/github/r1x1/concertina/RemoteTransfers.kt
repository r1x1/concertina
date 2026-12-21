package io.github.r1x1.concertina

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class RemotePane(
    val server: ServerProfile, val session: String, val block: String, val wsl: Boolean,
    val route: RexHost = RexHost.Local, val filesystem: String = "",
) {
    val location get() = route.location(server.label)
    fun request(): JSONObject = JSONObject().put("endpoint", server.endpoint).put("session", session).put("block", block)
        .put("route", route.id)
}

internal class FolderTransfer(val pane: RemotePane, val upload: Boolean, val directory: String, val destination: String) {
    var title by mutableStateOf(if (upload) "Preparing upload" else "Preparing download")
    var bytes by mutableStateOf(0L)
    var total by mutableStateOf(0L)
    var finishing by mutableStateOf(false)
    var job: Job? = null

    fun conflicts(other: FolderTransfer): Boolean {
        if (upload != other.upload) return false
        if (!upload) return destination == other.destination
        if (pane.filesystem.isNotEmpty() && other.pane.filesystem.isNotEmpty()) {
            if (pane.filesystem != other.pane.filesystem) return false
        } else if (pane.server.endpoint != other.pane.server.endpoint) return false
        fun path(directory: String) = directory.replace('\\', '/').trimEnd('/') + "/"
        val a = path(directory)
        val b = path(other.directory)
        return a.startsWith(b, ignoreCase = true) || b.startsWith(a, ignoreCase = true)
    }
}

internal class TransferResult(val message: String, val error: Boolean)

internal class RemoteTransfers(private val context: Context, private val scope: CoroutineScope) {
    val active = mutableStateListOf<FolderTransfer>()
    val results = mutableStateListOf<TransferResult>()
    var changes by mutableStateOf(0)
        private set

    // Two archive jobs plus one ordered terminal batch or individual download.
    fun available(upload: Boolean) = active.count { it.upload == upload } < 2
    fun forget(id: String) {
        active.filter { it.pane.server.id == id }.forEach { it.job?.cancel() }
    }

    fun upload(pane: RemotePane, directory: String, uris: List<Uri>, folder: Boolean) {
        start(FolderTransfer(pane, true, directory, directory)) { staged ->
            val counts = context.packDocuments(uris, folder, staged)
            val request = pane.request().put("directory", directory).put("roots", counts.roots)
                .put("entries", counts.entries).put("size", counts.bytes)
            transfer(request, staged)
            "Uploaded to $directory"
        }
    }

    fun download(pane: RemotePane, directory: String, items: Map<String, Boolean>, destination: Uri) {
        start(FolderTransfer(pane, false, directory, destination.toString())) { staged ->
            val request = pane.request().put("paths", JSONArray(items.keys.map { directory + it }))
                .put("max_bytes", stagingBudget(staged.usableSpace))
            transfer(request, staged)
            currentCoroutineContext().ensureActive()
            title = "Saving to device"
            bytes = 0
            total = 0
            val links = context.contentResolver.saveDocuments(destination, staged, items)
            if (links == 0) "Saved to device" else "Saved to device. Skipped $links symbolic links."
        }
    }

    private fun start(task: FolderTransfer, action: suspend FolderTransfer.(File) -> String) {
        if (!available(task.upload) || active.any { it.conflicts(task) }) {
            results.add(TransferResult("Wait for the current transfer or choose a different folder.", true))
            return
        }
        active.add(task)
        task.job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val message = withContext(Dispatchers.IO) {
                    TemporaryDownloads.stage(context.cacheDir) { task.action(it) }
                }
                results.add(TransferResult(message, false))
            } catch (canceled: CancellationException) {
                val uncertain = task.upload && task.finishing
                results.add(TransferResult(if (uncertain) "Check the remote folder before trying again."
                    else "Transfer canceled", uncertain))
                throw canceled
            } catch (failure: Exception) {
                val message = (failure as? IllegalStateException)?.message?.takeUnless { it == "Check failed." }
                    ?: "Couldn’t complete the transfer. Check the selection and folder permissions."
                results.add(TransferResult(message, true))
            } finally {
                if (task.upload) changes++
                active.remove(task)
            }
        }
    }

    private suspend fun FolderTransfer.transfer(request: JSONObject, staged: File) {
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
                        "different host" in status.optString("error") ->
                            "The selected files are on a different host. Reopen Files from the original pane."
                        "staging limit" in status.optString("error") -> "Not enough temporary space for this download."
                        "code=too_large" in status.optString("error") -> "This selection exceeds the Rex server’s $direction limit."
                        "literal paths" in status.optString("error") -> "Rex can’t copy paths containing *, ? or [ as a group."
                        else -> "Rex couldn’t $direction this selection. Check the folder and its permissions."
                    })
                    "sending", "receiving", "finishing" -> {
                        finishing = phase == "finishing"
                        title = if (finishing) "Finishing upload" else if (upload) "Uploading" else "Downloading"
                        bytes = status.optLong("sent")
                        total = status.optLong("total")
                    }
                }
            }
        } finally { destroy(handle) }
    }
}
