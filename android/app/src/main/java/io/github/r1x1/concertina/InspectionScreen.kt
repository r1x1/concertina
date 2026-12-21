package io.github.r1x1.concertina

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable internal fun InspectionScreen(
    model: RexModel, view: PaneInspection,
    allowNetwork: (() -> Unit, () -> Unit) -> Unit,
) {
    val source = model.activitySources.find { it.server.id == view.server.id && it.server.endpoint == view.server.endpoint }
    val report = view.report ?: view.alert?.let { alert -> source?.items?.find(alert::matches) }
    val newer = source?.items?.find { it.block == view.block && it.attentionKey.isNotBlank() &&
        it.attentionKey == (report?.attentionKey ?: view.alert?.attentionKey) &&
        it.attentionVersion != (report?.attentionVersion ?: view.alert?.attentionVersion) }
    val active = model.foreground && model.servers.any { it.enabled && it.id == view.server.id && it.endpoint == view.server.endpoint }
    var allowed by remember { mutableStateOf(false) }
    LaunchedEffect(active, view.refreshId) {
        if (!active) return@LaunchedEffect
        if (!allowed) allowNetwork({ allowed = true }, {
            view.failure = "Allow local network access to view this pane."
        })
    }
    LaunchedEffect(active, allowed, view.refreshId) {
        if (active && allowed && (view.loading || view.watching) && !view.takingControl) view.read()
    }
    SettingsDrawer("Read only", "Close output", model::closeInspection,
        subtitle = view.snapshot?.route?.location(view.server.label) ?: view.server.label,
        headerActions = {
            ChromeButton(if (view.watching) ChromeIcon.PAUSE else ChromeIcon.PLAY,
                if (view.watching) "Pause live updates" else "Watch output",
                enabled = !view.takingControl && view.snapshot != null) { view.watch(!view.watching) }
            ChromeButton(ChromeIcon.REFRESH, "Refresh output",
                enabled = !view.takingControl && (!view.loading || view.failure.isNotBlank())) { view.refresh() }
        }) {
        val focused = LocalWindowInfo.current.isWindowFocused
        LaunchedEffect(focused, active, report) {
            if (active && focused && report != null) model.acknowledgeInspection(view, report)
        }
        InspectionContent(view, report, source?.connected == true, { model.takeInspected(view) },
            newer?.let { record -> { model.inspect(PaneInspection(view.server,record.session,record.block,record)) } })
    }
}

@Composable internal fun InspectionContent(
    view: PaneInspection, report: ActivityRecord?, connected: Boolean, take: () -> Unit,
    newer: (() -> Unit)? = null,
) {
    val output = view.snapshot
    val colors = MaterialTheme.colorScheme
    var choose by remember { mutableStateOf(false) }
    var expanded by remember(report) { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selection by remember(output) { mutableStateOf<LineSelection?>(null) }
    var wrap by remember { mutableStateOf(true) }
    val context = LocalContext.current
    var message by remember { mutableStateOf("") }
    var export by remember(output) { mutableStateOf<Boolean?>(null) }
    fun performExport(share: Boolean) {
        val text = output?.export(selection) ?: return
        message = runCatching {
            if (share) TextClipProvider.share(context, text) else TextClipProvider.publish(context, "Terminal output", text)
            if (share) "" else "Copied output"
        }.getOrElse { if (share) "Couldn’t share this capture." else "Couldn’t copy this capture." }
    }
    LaunchedEffect(message) { if (message.isNotBlank()) { delay(2400); message = "" } }
    BackHandler(enabled = selection != null && !searching) { selection = null }
    Column(Modifier.fillMaxSize().imePadding()) {
        if (!searching) {
            val headerHeight = (LocalConfiguration.current.screenHeightDp.dp - 250.dp).times(0.6f).coerceIn(50.dp,174.dp)
            Column(Modifier.fillMaxWidth().heightIn(max = headerHeight).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (output != null) {
                    val owner = when {
                        output.owner.isBlank() -> "No owner"
                        output.ownerLabel.isNotBlank() -> "${output.ownerLabel} has control"
                        else -> "Another client has control"
                    }
                    val size = if (output.columns > 0 && output.rows > 0) "${output.columns} × ${output.rows}" else ""
                    Text(listOf(owner, size, if (view.watching) "Watching" else "").filter { it.isNotEmpty() }.joinToString(" · "),
                        style = SettingsType.detail, color = colors.onSurfaceVariant)
                }
                if (report != null) {
                    Text("${report.stateLabel} · ${report.title.ifBlank { report.label }}",
                        style = SettingsType.paneTitle, color = if (report.state == ActivityState.ERROR) colors.error else colors.onSurface)
                    if (report.message.isNotBlank()) Text(report.message,
                        Modifier.clickable(onClickLabel = if (expanded) "Collapse report" else "Expand report") { expanded = !expanded },
                        maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis, style = SettingsType.body)
                }
                if (newer != null) TextButton(newer) { Text("View newer update") }
                if (output != null) Text(output.context, style = SettingsType.detail, color = colors.onSurfaceVariant)
            }
        }
        if (view.loading && view.failure.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (view.failure.isNotBlank() || view.controlError.isNotBlank()) Text(
            listOfNotNull(view.failure.takeIf(String::isNotBlank), view.controlError.takeIf(String::isNotBlank),
                "Showing the previous capture.".takeIf { view.failure.isNotBlank() && output != null }).joinToString(" "),
            Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = SettingsType.detail, color = colors.error)
        if (output == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (view.failure.isNotBlank()) OutlinedButton({ view.refresh() }) { Text("Try again") }
                else Text("Reading output…", style = SettingsType.detail)
            }
            return@Column
        }
        val text = output.text
        val list = rememberLazyListState()
        val horizontal = rememberScrollState()
        var matches by remember(text) { mutableStateOf(TextMatches.Empty) }
        var match by remember(text) { mutableIntStateOf(0) }
        LaunchedEffect(text, query) {
            matches = TextMatches.Empty
            match = 0
            if (query.isNotEmpty()) {
                delay(110)
                matches = withContext(Dispatchers.Default) { TextMatches.find(text.source,query) }
            }
        }
        LaunchedEffect(output) {
            if (view.watching || output.options.scope == CaptureScope.RECENT)
                list.scrollToItem((text.index.visibleRows - 1).coerceAtLeast(0))
            else list.scrollToItem(0)
        }
        if (searching) {
            val count = when {
                query.isEmpty() -> ""
                matches.query != query -> "…"
                matches.size == 0 -> "No results"
                else -> "${match + 1} / ${matches.size}" + if (matches.more) "+" else ""
            }
            ViewerFind(query, { query = it }, count, { query = ""; searching = false }, matches.size > 0,
                { match = matches.next(match,it) }, "Find in output")
        } else Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ view.watch(false); choose = true }, Modifier.weight(1f), enabled = !view.takingControl) {
                val label = output.options.scope.title + if (output.options.format == CaptureFormat.TEXT) "" else " · ${output.options.format.name}"
                Text(label, maxLines = 2, style = SettingsType.row, overflow = TextOverflow.Ellipsis)
                ChromeSymbol(ChromeIcon.CHEVRON, Modifier.size(16.dp))
            }
            ChromeButton(ChromeIcon.WRAP, if (wrap) "Disable line wrap" else "Wrap lines") { wrap = !wrap }
            ChromeButton(ChromeIcon.SEARCH, "Find in output") { view.watch(false); selection = null; searching = true }
        }
        if (output.partial) Text("Partial capture · only the displayed text can be exported.",
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = colors.onSurfaceVariant, style = SettingsType.detail)
        HorizontalDivider(color = colors.outlineVariant)
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            if (text.source.isEmpty()) Text("No output", style = SettingsType.detail)
            else SourceRows(text, TextMode.LOG, list, horizontal, SettingsType.paneDetail.copy(
                fontFamily = MonoUi, fontSize = 14.sp, lineHeight = 20.sp, textDirection = TextDirection.Ltr),
                wrap, true, selection?.lines ?: IntRange.EMPTY, matches, matches.offsets.getOrNull(match),
                if (searching) null else { line ->
                    view.watch(false)
                    selection = selection?.select(line) ?: if (selection == null) LineSelection(line) else null
                })
        }
        if (message.isNotBlank()) Text(message,Modifier.padding(horizontal = 16.dp, vertical = 6.dp),style = SettingsType.detail)
        if (!searching) ViewerFooter {
            val enabled = text.source.isNotEmpty() && !view.loading && !view.takingControl
            ChromeButton(ChromeIcon.COPY, "Copy output", enabled) {
                view.watch(false)
                if (output.options.format == CaptureFormat.VT) export = false else performExport(false)
            }
            ChromeButton(ChromeIcon.SEND, "Share output", enabled) { view.watch(false); export = true }
            Spacer(Modifier.weight(1f))
            val selected = selection
            if (selected != null) {
                Text("Lines ${selected.lines.first}–${selected.lines.last}", style = SettingsType.detail)
                ChromeButton(ChromeIcon.CLOSE,"Clear selection") { selection = null }
            } else Button(take, enabled = !view.takingControl && !view.loading && view.failure.isEmpty()) {
                Text(if (view.takingControl) "Opening…" else if (connected) "Take control" else "Connect", style = SettingsType.row)
            }
        }
    }
    if (choose && output != null) CaptureDialog(output, { choose = false }) {
        choose = false
        selection = null
        view.refresh(it)
    }
    export?.let { share ->
        if (output == null) return@let
        val verb = if (share) "Share" else "Copy"
        val what = selection?.lines?.let { "lines ${it.first}–${it.last}" } ?: "this capture"
        AlertDialog(onDismissRequest = { export = null }, title = { Text("$verb $what?") },
            text = { Text("This output from ${view.server.label} may contain private information." +
                if (output.options.format == CaptureFormat.VT) " It includes the original terminal escape sequences." else "") },
            confirmButton = { TextButton({ export = null; performExport(share) }) { Text(verb) } },
            dismissButton = { TextButton({ export = null }) { Text("Cancel") } })
    }
}

@Composable private fun CaptureDialog(output: OutputSnapshot, close: () -> Unit, apply: (CaptureOptions) -> Unit) {
    var scope by remember { mutableStateOf(output.options.scope) }
    var format by remember { mutableStateOf(output.options.format) }
    var firstRow by remember { mutableStateOf(output.options.firstRow.toString()) }
    var lastRow by remember { mutableStateOf(output.options.lastRow.toString()) }
    var firstColumn by remember { mutableStateOf(output.options.firstColumn.toString()) }
    var lastColumn by remember { mutableStateOf(output.options.lastColumn.toString()) }
    val ranges = CaptureOptions(scope,format,firstRow.toIntOrNull() ?: 0,lastRow.toIntOrNull() ?: 0,
        firstColumn.toIntOrNull() ?: 0,lastColumn.toIntOrNull() ?: 0)
    val valid = ranges.valid(output.rows,output.columns)
    AlertDialog(onDismissRequest = close, title = { Text("Capture output", style = SettingsType.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val scopes = CaptureScope.entries.filter { !it.area || output.areas }
                LaunchSelector("Area",scope.wire,scopes.map { it.wire to it.title }) { value ->
                    scope = scopes.first { it.wire == value }
                }
                if (!output.areas) Text("This terminal only supports transcript capture.", style = SettingsType.detail)
                if (scope in listOf(CaptureScope.HISTORY,CaptureScope.RECTANGLE)) {
                    Text(if (scope == CaptureScope.HISTORY) "Row 1 is the oldest scrollback row."
                        else "Screen size is ${output.columns} columns by ${output.rows} rows. Start at 1.",
                        style = SettingsType.detail)
                    CaptureRange("row",firstRow,lastRow,{ firstRow = it },{ lastRow = it })
                    if (scope == CaptureScope.RECTANGLE)
                        CaptureRange("column",firstColumn,lastColumn,{ firstColumn = it },{ lastColumn = it })
                    if (!valid) Text("Check the range.",color = MaterialTheme.colorScheme.error,style = SettingsType.detail)
                }
                LaunchSelector("Format",format.wire,CaptureFormat.entries.map { it.wire to it.title }) { value ->
                    format = CaptureFormat.entries.first { it.wire == value }
                }
                Text(if (scope == CaptureScope.RECENT) "Reads up to 48 KiB from the end of the transcript."
                    else "Each capture can show up to 1 MiB.", style = SettingsType.detail)
            }
        },
        confirmButton = { TextButton({ apply(ranges) },enabled = valid) { Text("Capture") } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}

@Composable private fun CaptureRange(
    unit: String, start: String, end: String, changeStart: (String) -> Unit, changeEnd: (String) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, value, update) in listOf(Triple("First",start,changeStart),Triple("Last",end,changeEnd))) {
            OutlinedTextField(value, { if (it.length <= 9 && it.all(Char::isDigit)) update(it) },
                Modifier.weight(1f), label = { Text("$label $unit") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
    }
}
