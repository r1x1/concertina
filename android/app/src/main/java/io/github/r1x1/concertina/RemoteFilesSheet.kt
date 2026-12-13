package io.github.r1x1.concertina

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable internal fun RemoteFilesSheet(
    browser: RemoteBrowser, downloads: FileDownloads, transfers: RemoteTransfers,
    withNetwork: (() -> Unit) -> Unit, onClose: () -> Unit,
) {
    val pane = browser.pane
    val listing = browser.listing
    val available = !browser.loading && listing != null && listing.failure == null
    val canTransfer = transfers.active == null
    val canDownload = canTransfer && downloads.active == null && downloads.pendingSave == null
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
            downloads.offer(browser.target(single))
            browser.clearSelection()
        } else {
            browser.download = PendingDownload(checkNotNull(listing).directory, items.associate { it.name to it.directory })
            picker { destination.launch(null) }
        }
    }
    SettingsDrawer("Files", "Close files", onClose, subtitle = pane.server.label,
        onBack = if (browser.canGoBack) ({ browser.back(onClose) }) else null, backDescription = "Back",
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
                    MenuAction("Select items", ChromeIcon.CHECK, enabled = available) {
                        more = false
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
        RemoteFilesContent(browser, canDownload, onOpen = { item ->
            focus.clearFocus()
            if (item.directory) browser.navigate(browser.target(item).path)
            else if (canDownload) {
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

@Composable internal fun ColumnScope.RemoteFilesContent(
    browser: RemoteBrowser, canDownload: Boolean,
    onOpen: (RemoteItem) -> Unit, onDownload: (Set<RemoteItem>) -> Unit,
) {
    val listing = browser.listing
    val colors = MaterialTheme.colorScheme
    val crumbs = listing?.crumbs.orEmpty()
    val focus = LocalFocusManager.current
    val scroll = rememberScrollState()
    LaunchedEffect(crumbs) { scroll.scrollTo(0) }
    if (crumbs.isNotEmpty()) {
        Row(Modifier.horizontalScroll(scroll, reverseScrolling = true).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            crumbs.forEachIndexed { index, crumb ->
                if (index != 0) ChromeSymbol(ChromeIcon.RIGHT, Modifier.size(16.dp), colors.outline)
                val current = index == crumbs.lastIndex
                Box(Modifier.heightIn(min = 48.dp).clickable(enabled = !current) {
                    focus.clearFocus()
                    browser.navigate(crumb.path)
                }.padding(horizontal = 9.dp), contentAlignment = Alignment.Center) {
                    Text(crumb.title, style = if (current) SettingsType.paneTitle else SettingsType.paneDetail,
                        color = if (current) colors.onSurface else colors.primary, maxLines = 1)
                }
            }
        }
    }
    if (browser.selecting) {
        Row(Modifier.fillMaxWidth().background(colors.secondaryContainer).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            ChromeButton(ChromeIcon.CLOSE, "Clear selection") { browser.clearSelection() }
            Text("${browser.selected.size} selected", Modifier.weight(1f), style = SettingsType.paneTitle)
            TextButton(enabled = canDownload && browser.selected.isNotEmpty(),
                onClick = { onDownload(browser.selected) }) { Text("Download") }
        }
    } else if (listing != null) {
        WorkspaceSearch(browser.prefix, browser::filter, Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            placeholder = "Filter by prefix")
    }
    val entries = remember(listing, browser.prefix, browser.hidden) { listing?.visible(browser.prefix, browser.hidden).orEmpty() }
    val state = rememberLazyListState()
    LaunchedEffect(listing?.path, browser.prefix) { state.scrollToItem(0) }
    if (browser.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    else if (listing?.failure != null) {
        Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState())) {
            Text(listing.failure, style = SettingsType.body)
            TextButton(onClick = browser::refresh) { Text("Try again") }
        }
    } else {
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state, contentPadding = PaddingValues(top = 8.dp, bottom = 20.dp)) {
            if (listing?.truncated == true) item {
                Text("Only some items are shown. Type a longer prefix to narrow the list.",
                    Modifier.padding(horizontal = 18.dp, vertical = 8.dp), style = SettingsType.detail, color = colors.onSurfaceVariant)
            }
            if (entries.isEmpty()) item {
                val text = when {
                    browser.prefix.isNotEmpty() -> "No matching items"
                    !listing?.entries.isNullOrEmpty() -> "Only hidden files in this folder"
                    else -> "This folder is empty"
                }
                Text(text, Modifier.padding(20.dp), style = SettingsType.body, color = colors.onSurfaceVariant)
            }
            items(entries, key = { it.name }) { entry ->
                val selected = entry in browser.selected
                Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
                    .background(if (selected) colors.secondaryContainer else colors.surface)
                    .combinedClickable(onClick = {
                        if (browser.selecting) browser.toggle(entry) else onOpen(entry)
                    }, onLongClickLabel = "Select", onLongClick = { focus.clearFocus(); browser.toggle(entry) })
                    .padding(start = 18.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ChromeSymbol(if (entry.directory) ChromeIcon.FOLDER else ChromeIcon.FILE,
                        Modifier.size(21.dp), if (entry.directory) colors.primary else colors.onSurfaceVariant)
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(entry.name, style = SettingsType.row, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (entry.link) Text("Symbolic link", style = SettingsType.detail, color = colors.onSurfaceVariant)
                    }
                    if (browser.selecting) Checkbox(selected, { browser.toggle(entry) },
                        Modifier.semantics { contentDescription = "Select ${entry.name}" })
                    else ChromeButton(ChromeIcon.DOWNLOAD, "Download ${entry.name}", canDownload) { onDownload(setOf(entry)) }
                }
            }
        }
    }
}

@Composable internal fun RemoteTransferNotices(transfers: RemoteTransfers) {
    transfers.active?.let { transfer ->
        FloatingNotice(transfer.pane, timeout = null) {
            TransferNotice(transfer.title, transfer.pane.server.label,
                if (transfer.total > 0) transfer.bytes.toFloat() / transfer.total else null,
                MaterialTheme.colorScheme.primary, direction = if (transfer.upload) ChromeIcon.UP else ChromeIcon.DOWN,
                actions = { if (!transfer.finishing) NoticeAction("Cancel", onClick = transfers::cancel) }) {
                if (transfer.bytes > 0) Text(formatTransferProgress(transfer.bytes, transfer.total), style = NoticeType.detail)
            }
        }
    }
    MessageNotice(transfers.notice, error = transfers.error) { transfers.notice = "" }
}
