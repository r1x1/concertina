package io.github.r1x1.concertina

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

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
    if (listing != null) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).heightIn(min = 48.dp)
            .then(paneIdentityMotion(browser.selecting)), contentAlignment = Alignment.Center) {
            if (browser.selecting) {
                SelectionBar(browser.selected.size, canDownload, browser::clearSelection) { onDownload(browser.selected) }
            } else {
                WorkspaceSearch(browser.prefix, browser::filter, Modifier.fillMaxWidth(), placeholder = "Name starts with…")
            }
        }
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
                RemoteFileRow(entry, browser.selecting, entry in browser.selected,
                    onOpen = { onOpen(entry) },
                    onToggle = { focus.clearFocus(); browser.toggle(entry) })
            }
        }
    }
}

@Composable private fun SelectionBar(
    count: Int, canDownload: Boolean, onClear: () -> Unit, onDownload: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().background(colors.surfaceContainerHigh, RoundedCornerShape(14.dp)).padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChromeButton(ChromeIcon.CLOSE, "Clear selection", onClick = onClear)
        Text(
            if (count == 0) "Select items" else "$count selected",
            Modifier.weight(1f).padding(vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = SettingsType.paneDetail,
        )
        Button(onClick = onDownload, enabled = canDownload && count > 0,
            shape = RoundedCornerShape(10.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
            Text("Download")
        }
    }
}

@Composable private fun RemoteFileRow(
    entry: RemoteItem, selecting: Boolean, selected: Boolean, onOpen: () -> Unit, onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background by animateColorAsState(
        if (selected) colors.secondaryContainer else colors.surface,
        tween(FeedbackMillis), label = "FileSelection",
    )
    val action = if (selecting) {
        Modifier.toggleable(selected, role = Role.Checkbox, onValueChange = { onToggle() })
    } else {
        Modifier.combinedClickable(
            role = Role.Button,
            onClickLabel = if (entry.directory) "Open folder" else "Preview file",
            onClick = onOpen, onLongClickLabel = "Select to download", onLongClick = onToggle,
        )
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp).heightIn(min = 52.dp)
            .clip(RoundedCornerShape(12.dp)).background(background).then(action)
            .padding(start = 8.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(34.dp).then(if (entry.directory)
            Modifier.background(colors.primary.copy(alpha = .09f), RoundedCornerShape(10.dp)) else Modifier),
            contentAlignment = Alignment.Center) {
            ChromeSymbol(if (entry.directory) ChromeIcon.FOLDER else ChromeIcon.FILE,
                Modifier.size(21.dp), if (entry.directory) colors.primary else colors.onSurfaceVariant)
        }
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(entry.name, style = if (entry.directory) SettingsType.paneTitle else SettingsType.row,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (entry.link) Text("Symbolic link", style = SettingsType.detail, color = colors.onSurfaceVariant)
        }
        if (selecting || entry.directory) {
            Box(Modifier.size(24.dp).then(paneIdentityMotion(selecting)), contentAlignment = Alignment.Center) {
                if (selecting) Checkbox(selected, onCheckedChange = null)
                else ChromeSymbol(ChromeIcon.RIGHT, Modifier.size(17.dp), colors.onSurfaceVariant.copy(alpha = .68f))
            }
        }
    }
}
