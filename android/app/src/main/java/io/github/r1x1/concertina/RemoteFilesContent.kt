package io.github.r1x1.concertina

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.Year
import java.time.ZoneId

@Composable internal fun ColumnScope.RemoteFilesContent(
    browser: RemoteBrowser, canDownload: Boolean,
    onOpen: (RemoteItem) -> Unit, onDownload: (Set<RemoteItem>) -> Unit,
) {
    val listing = browser.listing
    val visit = browser.visit
    val prefix = browser.prefix
    val entries = browser.visibleEntries
    val focus = LocalFocusManager.current
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -browser.direction else browser.direction
    Row(Modifier.fillMaxWidth().padding(end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        FolderPath(visit.path, listing, direction, Modifier.weight(1f)) {
            focus.clearFocus()
            browser.navigate(it)
        }
        FavoriteFolders(browser)
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).heightIn(min = 48.dp)
        .then(paneIdentityMotion(browser.selecting)), contentAlignment = Alignment.Center) {
        if (browser.selecting) {
            SelectionBar(browser.selected.size, canDownload && !browser.loading, browser::clearSelection) {
                onDownload(browser.selected)
            }
        } else {
            val unavailable = listing?.failure != null && prefix.isEmpty()
            Row(verticalAlignment = Alignment.CenterVertically) {
                WorkspaceSearch(prefix, browser::filter, Modifier.weight(1f).graphicsLayer { alpha = if (unavailable) .5f else 1f },
                    placeholder = "Name starts with…", enabled = listing != null && !unavailable)
                SortFiles(browser)
            }
        }
    }

    val pending = listing == null || browser.loading && entries.isEmpty()
    val arrival = paneIdentityMotion(Triple(visit, pending, entries.isEmpty()), if (prefix.isEmpty()) direction else 0)
    Box(Modifier.fillMaxWidth().weight(1f).clipToBounds()) {
        // Only placeholders may linger during the handoff. Old filenames must stop accepting taps immediately.
        androidx.compose.animation.AnimatedVisibility(pending, enter = fadeIn(tween(FeedbackMillis, delayMillis = DismissMillis)),
            exit = fadeOut(tween(DismissMillis))) {
            FolderPlaceholder()
        }
        if (!pending) Box(Modifier.fillMaxSize().then(arrival)) {
            when {
                listing.failure != null -> FolderMessage(ChromeIcon.INFO, listing.failure, "Try again", browser::refresh)
                entries.isEmpty() -> EmptyFolder(browser, listing)
                else -> key(visit) { FolderEntries(browser, listing, entries, onOpen) }
            }
        }
        CalmActivityHairline(browser.loading && !pending, Modifier.align(Alignment.TopCenter))
    }
}

@Composable private fun FavoriteFolders(browser: RemoteBrowser) {
    var open by remember { mutableStateOf(false) }
    val saved = browser.visit.path in browser.favorites
    Box {
        ChromeButton(if (saved) ChromeIcon.FAVORITED else ChromeIcon.FAVORITE, "Favorite folders",
            tint = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) { open = true }
        ContextActionMenu(open, { open = false }, maxWidth = 320.dp) { FavoriteFolderActions(browser) { open = false } }
    }
}

@Composable internal fun FavoriteFolderActions(browser: RemoteBrowser, close: () -> Unit) {
    val path = browser.visit.path
    val favorites = browser.favorites
    val saved = path in favorites
    MenuAction(if (saved) "Remove from favorites" else "Add to favorites",
        if (saved) ChromeIcon.FAVORITED else ChromeIcon.FAVORITE, enabled = browser.canFavorite) {
        close()
        browser.toggleFavorite()
    }
    if (favorites.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = 6.dp))
    for (favorite in favorites) {
        val crumbs = remember(favorite) { remoteCrumbs(favorite) }
        MenuAction(crumbs.last().title, ChromeIcon.FOLDER, detail = crumbs.getOrNull(crumbs.lastIndex - 1)?.path,
            selected = favorite == path) {
            close()
            if (favorite != path) browser.navigate(favorite)
        }
    }
}

@Composable private fun SortFiles(browser: RemoteBrowser) {
    var open by remember { mutableStateOf(false) }
    Box {
        ChromeButton(ChromeIcon.SORT, "Sort files",
            tint = if (browser.sort == FileSort.NAME) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary) { open = true }
        ContextActionMenu(open, { open = false }) { SortActions(browser) { open = false } }
    }
}

@Composable internal fun SortActions(browser: RemoteBrowser, close: () -> Unit) {
    for (sort in FileSort.entries) {
        MenuAction(sort.label, if (sort.dated) ChromeIcon.CLOCK else ChromeIcon.SORT, selected = sort == browser.sort) {
            close()
            browser.sortBy(sort)
        }
    }
}

/** Time alone for today, with the date this year, and the date alone before that. Android adds a past year itself. */
private fun modifiedLabel(context: Context, seconds: Long): String {
    val time = seconds * 1000
    val date = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    val zone = ZoneId.systemDefault()
    val flags = when {
        DateUtils.isToday(time) -> DateUtils.FORMAT_SHOW_TIME
        Instant.ofEpochSecond(seconds).atZone(zone).year == Year.now(zone).value -> date or DateUtils.FORMAT_SHOW_TIME
        else -> date
    }
    return DateUtils.formatDateTime(context, time, flags)
}

@Composable private fun EmptyFolder(browser: RemoteBrowser, listing: RemoteListing) {
    when {
        browser.prefix.isEmpty() && listing.entries.isNotEmpty() ->
            FolderMessage(ChromeIcon.FOLDER, "All items are hidden", "Show hidden files") { browser.hidden = true }
        listing.truncated -> FolderMessage(ChromeIcon.SEARCH, "Type more of the name to search this large folder.")
        browser.prefix.isNotEmpty() ->
            FolderMessage(ChromeIcon.SEARCH, "No matching items", "Clear filter") { browser.filter("") }
        else -> FolderMessage(ChromeIcon.FOLDER, "This folder is empty")
    }
}

@Composable private fun FolderMessage(
    icon: ChromeIcon, message: String, action: String? = null, onClick: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(48.dp).background(colors.surfaceContainerHigh, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center) {
                ChromeSymbol(icon, Modifier.size(24.dp), colors.onSurfaceVariant)
            }
            Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = SettingsType.body, textAlign = TextAlign.Center)
            if (action != null) FilledTonalButton(onClick = onClick) { Text(action) }
        }
    }
}

@Composable private fun FolderPath(
    path: String, listing: RemoteListing?, direction: Int, modifier: Modifier, onNavigate: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val crumbs = remember(path) {
        listing?.crumbs?.takeIf { it.isNotEmpty() } ?: try {
            remoteCrumbs(path)
        } catch (_: IllegalArgumentException) {
            emptyList()
        }
    }
    val scroll = key(path) { rememberScrollState() }
    Row(modifier.then(paneIdentityMotion(path, direction))
        .drawWithCache {
            val fade = 26.dp.toPx()
            val left = Brush.horizontalGradient(listOf(colors.surface, Color.Transparent), endX = fade)
            val right = Brush.horizontalGradient(listOf(Color.Transparent, colors.surface), startX = size.width - fade)
            onDrawWithContent {
                drawContent()
                val ltr = layoutDirection == LayoutDirection.Ltr
                if (scroll.canScrollForward) drawRect(if (ltr) left else right)
                if (scroll.canScrollBackward) drawRect(if (ltr) right else left)
            }
        }
        .horizontalScroll(scroll, reverseScrolling = true).heightIn(min = 48.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (crumbs.isEmpty()) {
            Text(if (path == "~") "Home folder" else "Terminal folder",
                Modifier.padding(horizontal = 10.dp), style = SettingsType.paneTitle)
        }
        crumbs.forEachIndexed { index, crumb ->
            if (index != 0) ChromeSymbol(ChromeIcon.RIGHT, Modifier.size(16.dp), colors.onSurfaceVariant.copy(alpha = .55f))
            val current = index == crumbs.lastIndex
            val action = if (current) Modifier.semantics { heading() }
                else Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { onNavigate(crumb.path) }
            Box(Modifier.sizeIn(minWidth = 36.dp, minHeight = 48.dp).then(action).padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center) {
                Text(crumb.title, style = if (current) SettingsType.paneTitle else SettingsType.paneDetail,
                    color = if (current) colors.onSurface else colors.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

@Composable private fun FolderPlaceholder() {
    val transition = rememberInfiniteTransition(label = "LoadingFolder")
    val opacity by transition.animateFloat(.07f, .13f, infiniteRepeatable(
        animation = tween(950), repeatMode = RepeatMode.Reverse), label = "PlaceholderOpacity")
    val color = MaterialTheme.colorScheme.onSurface
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, start = 16.dp, end = 16.dp)
        .semantics { contentDescription = "Loading folder" }.progressSemantics()
        .graphicsLayer { alpha = opacity }) {
        for (width in listOf(.46f, .30f, .57f, .39f, .64f, .48f)) {
            Row(Modifier.fillMaxWidth().height(54.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Spacer(Modifier.size(34.dp).background(color, RoundedCornerShape(10.dp)))
                Spacer(Modifier.fillMaxWidth(width).height(12.dp).background(color, RoundedCornerShape(6.dp)))
            }
        }
    }
}

@Composable private fun FolderEntries(
    browser: RemoteBrowser, listing: RemoteListing, entries: List<RemoteItem>, onOpen: (RemoteItem) -> Unit,
) {
    val visit = browser.visit
    val prefix = browser.prefix
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val unfiltered = rememberLazyListState(visit.index, visit.offset)
    DisposableEffect(visit, unfiltered) {
        onDispose {
            visit.index = unfiltered.firstVisibleItemIndex
            visit.offset = unfiltered.firstVisibleItemScrollOffset
        }
    }
    val state = if (prefix.isEmpty()) unfiltered else key(prefix) { rememberLazyListState() }
    // Rows are keyed by name, so a reordered list would otherwise follow the old first row.
    val order = browser.sort to listing.dated
    var shown by remember { mutableStateOf(order) }
    SideEffect {
        if (shown != order) {
            shown = order
            state.requestScrollToItem(0)
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(top = 8.dp, bottom = 20.dp)) {
        if (listing.truncated) item {
            Text("Showing a partial list. Type more of the name to narrow it down.",
                Modifier.padding(horizontal = 18.dp, vertical = 8.dp), style = SettingsType.detail, color = colors.onSurfaceVariant)
        }
        if (browser.sort.dated && listing.undated) item {
            Text("Couldn’t read modified dates. Sorted by name.",
                Modifier.padding(horizontal = 18.dp, vertical = 8.dp), style = SettingsType.detail, color = colors.onSurfaceVariant)
        }
        items(entries, key = { it.name }) { entry ->
            RemoteFileRow(entry, browser.sort.dated, browser.selecting, entry in browser.selected,
                modifier = Modifier.animateItem(fadeInSpec = tween(FeedbackMillis),
                    placementSpec = tween(FeedbackMillis), fadeOutSpec = tween(DismissMillis)),
                onOpen = { if (browser.listing === listing) onOpen(entry) },
                onToggle = { if (browser.listing === listing) { focus.clearFocus(); browser.toggle(entry) } })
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
    entry: RemoteItem, dated: Boolean, selecting: Boolean, selected: Boolean, modifier: Modifier,
    onOpen: () -> Unit, onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val background by animateColorAsState(
        if (selected) colors.secondaryContainer else colors.surface,
        tween(FeedbackMillis), label = "FileSelection",
    )
    val trailing = paneIdentityMotion(selecting)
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
        modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 1.dp).heightIn(min = 52.dp)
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
            val context = LocalContext.current
            val modified = entry.modified?.takeIf { dated }?.let { remember(it) { modifiedLabel(context, it) } }
            val detail = listOfNotNull(modified, if (entry.link) "Symbolic link" else null).joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, style = SettingsType.detail, color = colors.onSurfaceVariant)
        }
        if (selecting || entry.directory) {
            Box(Modifier.size(24.dp).then(trailing), contentAlignment = Alignment.Center) {
                if (selecting) Checkbox(selected, onCheckedChange = null)
                else ChromeSymbol(ChromeIcon.RIGHT, Modifier.size(17.dp), colors.onSurfaceVariant.copy(alpha = .68f))
            }
        }
    }
}
