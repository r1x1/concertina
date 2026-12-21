package io.github.r1x1.concertina

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Date

private enum class OverviewPage(val label: String) {
    OVERVIEW("Overview"), TERMINAL("Terminal"), CONNECTION("Connection")
}

@Composable private fun PaneOverviewScrim(onDismiss: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .42f))
        .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss)
        .clearAndSetSemantics {})
}

@Composable internal fun PaneOverviewDropdown(
    expanded: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit,
) {
    BackHandler(enabled = expanded, onBack = onDismiss)
    AnimatedVisibility(expanded, Modifier.fillMaxSize().clipToBounds(),
        enter = fadeIn(tween(FeedbackMillis)), exit = fadeOut(tween(DismissMillis))) {
        Box(Modifier.fillMaxSize()) {
            PaneOverviewScrim(onDismiss)
            Surface(
                modifier = Modifier.fillMaxWidth().animateEnterExit(
                    enter = slideInVertically(tween(NavigationMillis)) { -it },
                    exit = slideOutVertically(tween(FeedbackMillis)) { -it },
                ).semantics { paneTitle = "Terminal overview" },
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(bottomStart = 22.dp, bottomEnd = 22.dp),
                shadowElevation = 10.dp,
            ) {
                ProvideTextStyle(MaterialTheme.typography.bodyLarge.copy(fontFamily = PaneSans, letterSpacing = 0.sp)) {
                    content()
                }
            }
        }
    }
}

@Composable internal fun PaneOverviewContent(
    details: PaneOverview,
    window: WindowItem,
    programs: Map<String, ProgramIdentity>,
    titles: Map<String, String>,
    screen: TerminalScreen?,
    frames: Map<String, TerminalScreen>,
    onSelect: (String) -> Unit,
) {
    var page by remember { mutableStateOf(OverviewPage.OVERVIEW) }
    val scheme = MaterialTheme.colorScheme
    val map = remember(window) { window.overviewMap().takeIf { it.blocks.size > 1 } }
    val selected = details.pane.id
    val previousIndex = remember { mutableIntStateOf(details.index) }
    val arrival = paneIdentityMotion(selected, details.index.compareTo(previousIndex.intValue))
    SideEffect { previousIndex.intValue = details.index }
    val previews = remember(frames, selected, screen) {
        if (screen == null) frames else frames + (selected to screen)
    }
    BoxWithConstraints {
        val compact = maxHeight < 540.dp
        val mapHeight = when {
            map == null -> 0.dp
            compact -> 108.dp
            else -> 148.dp
        }
        // Reserve room for a typical tab, but let wrapped content use all the space below the header.
        // Keep the minimum outside the scroll container so unused space never needs scrolling.
        val scale = LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
        val floatingToggle = if (map?.layout?.any { it.floating } == true) 36.dp else 0.dp
        // The regular pages have six rows, including the 48dp copy target.
        // Allow for divider rounding at fractional densities and the extra
        // host or plugin row so changing tabs doesn't move the sheet edge.
        val extraRow = details.block?.let {
            it.renderable && (it.host.isNotBlank() || it.plugin != null)
        } == true
        val pageHeight = 432.dp + if (extraRow) 44.dp else 0.dp
        val minHeight = mapHeight + floatingToggle + pageHeight * scale
        val gutter = if (maxWidth < 350.dp) 10.dp else 16.dp
        Column(Modifier.fillMaxWidth().heightIn(min = minHeight).verticalScroll(rememberScrollState())
            .padding(horizontal = gutter).padding(top = 12.dp, bottom = 10.dp)) {
            OverviewIdentity(details, arrival)
            Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                CalmStatusDot(if (details.ready) workspaceConnectedColor() else scheme.onSurfaceVariant, false)
                val path = listOfNotNull(details.serverName.takeUnless { details.preview }, details.session,
                    details.tab.label.takeIf { map != null && it != details.pane.title })
                    .filter(String::isNotBlank)
                path.forEachIndexed { index, label ->
                    if (index > 0) ChromeSymbol(ChromeIcon.RIGHT, Modifier.size(14.dp), scheme.outline)
                    Text(label, Modifier.weight(1f, fill = false), fontSize = 14.sp, lineHeight = 19.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = scheme.onSurfaceVariant)
                }
            }
            if (map != null) PaneLayoutMap(map, selected, programs, titles, details.ready, mapHeight, previews) { id ->
                if (id != selected) onSelect(id)
            }
            OverviewTabs(page) { page = it }
            Crossfade(page, Modifier.fillMaxWidth().then(arrival),
                animationSpec = tween(FeedbackMillis), label = "Pane details") { current ->
                Column(Modifier.fillMaxWidth()) {
                    when (current) {
                        OverviewPage.OVERVIEW -> OverviewSummary(details, screen)
                        OverviewPage.TERMINAL -> TerminalDetails(details, screen, window.blocks.size > 1)
                        OverviewPage.CONNECTION -> ConnectionDetails(details)
                    }
                }
            }
        }
    }
}

@Composable private fun OverviewIdentity(details: PaneOverview, arrival: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val pane = details.pane
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(arrival.size(46.dp).background(scheme.primaryContainer, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center) {
            ProgramIcon(pane.program, Modifier.size(26.dp), scheme.onPrimaryContainer)
        }
        Column(Modifier.weight(1f).then(arrival)) {
            val multi = details.tab.panes.size > 1
            Text(if (multi) pane.title else details.tab.label, fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            val program = pane.program.label + if (details.cached) " (last known)" else ""
            if (multi || !program.equals(details.tab.label, ignoreCase = true)) {
                Text(if (multi) "$program · Pane ${details.index} of ${details.tab.panes.size}" else program,
                    color = scheme.onSurfaceVariant, fontSize = 14.sp, lineHeight = 19.sp)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun OverviewTabs(page: OverviewPage, onSelect: (OverviewPage) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        // Let the longer Connection label borrow space from the other tabs at large text sizes.
        val tight = with(LocalDensity.current) { maxWidth < 14.sp.toDp() * 17 }
        val width = if (tight) 90.dp else maxWidth / OverviewPage.entries.size
        PrimaryScrollableTabRow(
            selectedTabIndex = page.ordinal, edgePadding = 0.dp, containerColor = Color.Transparent,
            divider = { HorizontalDivider(color = scheme.outlineVariant) },
        ) {
            OverviewPage.entries.forEach { item ->
                Tab(
                    selected = item == page, onClick = { onSelect(item) },
                    modifier = Modifier.widthIn(min = width).heightIn(min = 48.dp),
                    selectedContentColor = scheme.primary, unselectedContentColor = scheme.onSurfaceVariant,
                ) {
                    Text(item.label, Modifier.padding(horizontal = 3.dp), maxLines = 1,
                        fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable private fun OverviewSummary(details: PaneOverview, screen: TerminalScreen?) {
    val scheme = MaterialTheme.colorScheme
    val status = details.status
    val color = workspaceStatusColor(status.state, status.terminalProgress)
    val progress = status.progress
    val context = LocalContext.current
    Row(Modifier.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        val diameter = 50.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
        Box(Modifier.size(diameter).background(color.copy(alpha = .08f), CircleShape),
            contentAlignment = Alignment.Center) {
            if (progress != null) {
                CircularProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxSize(),
                    color = color, trackColor = color.copy(alpha = .18f), strokeWidth = 3.dp, strokeCap = StrokeCap.Round)
                Text("$progress%", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = color)
            } else if (status.busy) {
                OperationSpinner(size = 26.dp, strokeWidth = 2.dp, color = color, indeterminateSemantics = true)
            } else {
                val glyph = when (status.state) {
                    ActivityState.DONE -> ChromeIcon.CHECK
                    ActivityState.BLOCKED -> ChromeIcon.PAUSE
                    ActivityState.ERROR -> ChromeIcon.INFO
                    else -> ChromeIcon.CODE
                }
                ChromeSymbol(glyph, Modifier.size(23.dp), color)
            }
        }
        Column {
            Text(details.message.ifBlank { details.activityLabel }, fontSize = 18.sp, lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold)
            val time = remember(context, details.updated) {
                if (details.updated > 0) "Updated " + DateFormat.getTimeFormat(context).format(Date(details.updated)) else ""
            }
            val caption = listOfNotNull(details.activityLabel.takeIf { details.message.isNotBlank() },
                time.takeIf { it.isNotBlank() }).joinToString(" · ")
            if (caption.isNotEmpty()) Text(caption, color = color, fontSize = 14.sp, lineHeight = 20.sp)
        }
    }
    HorizontalDivider(color = scheme.outlineVariant)
    Row(Modifier.padding(vertical = 14.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Working directory", fontSize = 14.sp, lineHeight = 19.sp, color = scheme.onSurfaceVariant)
            Text(details.directory.ifBlank { "Unavailable" }, fontFamily = PaneMono, fontSize = 13.sp, lineHeight = 19.sp)
        }
        if (details.directory.isNotBlank()) CopyDetail("path", details.directory)
    }
    HorizontalDivider(color = scheme.outlineVariant)
    Row(Modifier.fillMaxWidth().padding(vertical = 16.dp).height(IntrinsicSize.Min)) {
        OverviewMetric(ChromeIcon.KEYBOARD, "Input", details.input, Modifier.weight(1f))
        VerticalDivider(color = scheme.outlineVariant)
        OverviewMetric(ChromeIcon.ZOOM, "Grid", screen.gridLabel(), Modifier.weight(1f).padding(start = 20.dp))
    }
}

@Composable private fun OverviewMetric(icon: ChromeIcon, label: String, value: String, modifier: Modifier) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ChromeSymbol(icon, Modifier.size(16.dp), quiet)
            Text(label, fontSize = 14.sp, lineHeight = 19.sp, color = quiet)
        }
        Text(value, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    }
}

private fun TerminalScreen?.gridLabel() = if (this == null) "Unavailable" else "$columns × $rows"

@Composable private fun TerminalDetails(details: PaneOverview, screen: TerminalScreen?, multi: Boolean) {
    val block = details.block
    if (block != null && !block.shell) {
        DetailRow(ChromeIcon.CODE, "Pane type", block.flavor.ifBlank { block.creator }, mono = true)
    } else {
        DetailRow(ChromeIcon.CODE, "Executable", details.pane.program.executable, mono = true)
    }
    if (block != null && block.host.isNotBlank()) DetailRow(ChromeIcon.SERVER, "Pane host", block.hostName)
    block?.plugin?.let { DetailRow(ChromeIcon.INFO, "Plugin", it.description) }
    if (block?.renderable == false) {
        DetailRow(ChromeIcon.INFO, "Status", block.explanation)
        return
    }
    DetailRow(ChromeIcon.TAB, "Title", details.terminalTitle)
    DetailRow(ChromeIcon.ZOOM, "Grid", screen.gridLabel())
    DetailRow(ChromeIcon.READ, "Scrollback", screen?.let { "%,d lines".format(it.scroll.available) }.orEmpty())
    DetailRow(ChromeIcon.POINTER, "Mouse tracking", screen?.let { if (it.mouseTracking) "On" else "Off" }.orEmpty())
    if (multi) DetailRow(ChromeIcon.INFO, "Pane ID", details.pane.id, mono = true, copy = true)
}

@Composable private fun ConnectionDetails(details: PaneOverview) {
    val info = details.serverInfo
    DetailRow(ChromeIcon.SERVER, "Server", details.serverName)
    DetailRow(ChromeIcon.FORWARD, "Host", details.host)
    DetailRow(ChromeIcon.KEY, "Transport", details.transport)
    DetailRow(ChromeIcon.SETTINGS, "Platform", info.platformLabel)
    DetailRow(ChromeIcon.INFO, "Rex version", info.version)
    DetailRow(ChromeIcon.CODE, "Rex API", listOfNotNull(
        info.negotiatedRevision?.let { "$it in use" },
        info.apiRevision?.let { "$it available" },
    ).joinToString(" · "))
}

@Composable private fun DetailRow(icon: ChromeIcon, label: String, value: String, mono: Boolean = false, copy: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChromeSymbol(icon, Modifier.size(17.dp), scheme.onSurfaceVariant)
        Text(label, Modifier.weight(.9f), fontSize = 14.sp, lineHeight = 19.sp, color = scheme.onSurfaceVariant)
        Text(value.ifBlank { "Unavailable" }, Modifier.weight(1.5f).padding(vertical = 6.dp), textAlign = TextAlign.End,
            fontSize = if (mono) 13.sp else 15.sp, lineHeight = 19.sp,
            fontFamily = if (mono) PaneMono else PaneSans, fontWeight = if (mono) FontWeight.Normal else FontWeight.SemiBold)
        if (copy) CopyDetail(label, value)
    }
    HorizontalDivider(color = scheme.outlineVariant.copy(alpha = .6f), thickness = .5.dp)
}

@Composable private fun CopyDetail(label: String, value: String) {
    val context = LocalContext.current
    IconButton(onClick = { context.copyPreviewText(label.replaceFirstChar { it.uppercase() }, value) },
        modifier = Modifier.semantics { contentDescription = "Copy $label" }) {
        ChromeSymbol(ChromeIcon.COPY, Modifier.size(18.dp), MaterialTheme.colorScheme.primary)
    }
}
