package io.github.r1x1.concertina

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp

@Composable internal fun RemoteFilesSheet(
    browser: RemoteBrowser, downloads: FileDownloads, transfers: RemoteTransfers,
    withNetwork: (() -> Unit) -> Unit, onOpenPane: ((String) -> Unit)? = null, onClose: () -> Unit,
) {
    val pane = browser.pane
    val listing = browser.listing
    val available = !browser.loading && listing != null && listing.failure == null
    val canTransfer = transfers.available(upload = true)
    val canOpen = downloads.active == null && downloads.pendingSave == null
    val canDownload = transfers.available(upload = false)
    val focus = LocalFocusManager.current
    LaunchedEffect(browser, browser.revision, transfers.changes) { browser.load() }
    var uploadMenu by remember { mutableStateOf(false) }
    var more by remember { mutableStateOf(false) }

    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val directory = browser.uploadDirectory
        browser.uploadDirectory = null
        if (directory != null && uris.isNotEmpty()) browser.upload = PendingUpload(directory, uris, false)
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val directory = browser.uploadDirectory
        browser.uploadDirectory = null
        if (directory != null && uri != null) browser.upload = PendingUpload(directory, listOf(uri), true)
    }
    val destination = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val selection = browser.download
        browser.download = null
        if (selection != null && uri != null) withNetwork {
            transfers.download(pane, selection.directory, selection.items, uri)
            browser.clearSelection()
        }
    }
    fun picker(launch: () -> Unit) {
        focus.clearFocus()
        try { launch() } catch (_: Exception) {
            browser.download = null
            browser.uploadDirectory = null
            downloads.notice = "Android couldn’t open the file picker."
        }
    }
    fun download(items: Set<RemoteItem>) {
        if (!available || !canDownload || items.isEmpty()) return
        val single = items.singleOrNull()
        if (single != null && !single.directory) {
            if (!canOpen) {
                downloads.notice = "Finish the current single file download first."
                return
            }
            downloads.offer(browser.target(single))
            browser.clearSelection()
        } else {
            browser.download = PendingDownload(checkNotNull(listing).directory, items.associate { it.name to it.directory })
            picker { destination.launch(null) }
        }
    }
    SettingsDrawer("Files", "Close files", onClose, subtitle = pane.server.label,
        headerActions = {
            Box {
                ChromeButton(ChromeIcon.UPLOAD, "Upload", enabled = available && canTransfer) { uploadMenu = true }
                ContextActionMenu(uploadMenu, { uploadMenu = false }) {
                    MenuAction("Upload files", ChromeIcon.FILE) {
                        uploadMenu = false
                        browser.uploadDirectory = listing?.directory
                        picker { files.launch(arrayOf("*/*")) }
                    }
                    MenuAction("Upload folder", ChromeIcon.FOLDER) {
                        uploadMenu = false
                        browser.uploadDirectory = listing?.directory
                        picker { folder.launch(null) }
                    }
                }
            }
            ChromeButton(ChromeIcon.REFRESH, "Refresh folder", !browser.loading) { browser.refresh() }
            Box {
                ChromeButton(ChromeIcon.MORE, "File options") { more = true }
                ContextActionMenu(more, { more = false }) {
                    if (onOpenPane != null) MenuAction("Open folder in Rex tab", ChromeIcon.TAB,
                        enabled = available && !listing?.path.isNullOrBlank()) {
                        more = false
                        listing?.let { onOpenPane(it.path) }
                    }
                    MenuAction("Select to download", ChromeIcon.DOWNLOAD,
                        enabled = available && !browser.selecting && browser.visibleEntries.isNotEmpty()) {
                        more = false
                        focus.clearFocus()
                        browser.selecting = true
                    }
                    MenuAction(if (browser.hidden) "Hide hidden files" else "Show hidden files", ChromeIcon.FILE) {
                        more = false
                        browser.clearSelection()
                        browser.hidden = !browser.hidden
                    }
                    MenuAction("Terminal folder", ChromeIcon.FOLDER) { more = false; browser.navigate("") }
                    MenuAction("Home folder", ChromeIcon.FOLDER) { more = false; browser.navigate("~") }
                    MenuAction("Close files", ChromeIcon.CLOSE) { more = false; onClose() }
                }
            }
        }) {
        BackHandler(enabled = browser.canGoBack) { browser.back(onClose) }
        RemoteFilesContent(browser, canDownload, onOpen = { item ->
            focus.clearFocus()
            if (item.directory) browser.navigate(browser.target(item).path)
            else if (canOpen) {
                val target = browser.target(item)
                withNetwork { downloads.open(target) }
            } else downloads.notice = "Finish the current transfer before opening a file."
        }, onDownload = ::download)
    }
    browser.upload?.let { selection ->
        val what = when {
            selection.folder -> "folder and its contents"
            selection.uris.size == 1 -> "file"
            else -> "${selection.uris.size} files"
        }
        AlertDialog(onDismissRequest = { browser.upload = null },
            title = { Text("Upload $what?", style = SettingsType.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(pane.server.label, style = SettingsType.section, color = MaterialTheme.colorScheme.primary)
                    Text(selection.directory, style = SettingsType.detail.copy(fontFamily = PaneMono))
                    Text("Folders with the same name will merge. Matching files will be replaced.")
                }
            },
            confirmButton = {
                TextButton(enabled = canTransfer, onClick = {
                    browser.upload = null
                    withNetwork { transfers.upload(pane, selection.directory, selection.uris, selection.folder) }
                }) { Text("Upload") }
            },
            dismissButton = { TextButton(onClick = { browser.upload = null }) { Text("Cancel") } })
    }
}

@Composable internal fun RemoteTransferNotices(transfers: RemoteTransfers) {
    transfers.active.forEach { transfer -> key(transfer) {
        FloatingNotice(transfer, timeout = null) {
            TransferNotice(transfer.title, "${transfer.pane.server.label} · ${transfer.directory}",
                if (transfer.total > 0) transfer.bytes.toFloat() / transfer.total else null,
                MaterialTheme.colorScheme.primary, direction = if (transfer.upload) ChromeIcon.UP else ChromeIcon.DOWN,
                actions = { if (!transfer.finishing) NoticeAction("Cancel") { transfer.job?.cancel() } }) {
                if (transfer.bytes > 0) Text(formatTransferProgress(transfer.bytes, transfer.total), style = NoticeType.detail)
            }
        }
    } }
    transfers.results.forEach { result -> key(result) {
        MessageNotice(result.message, error = result.error) { transfers.results.remove(result) }
    } }
}
