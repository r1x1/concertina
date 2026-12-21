package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

internal enum class ActivityFilter(val title: String) { ALL("All"), UNREAD("Unread") }

internal data class ActivityLine(
    val server: ServerProfile, val record: ActivityRecord, val unread: Boolean, val parent: String,
)
internal data class ActivityGroup(val state: ActivityState, val lines: List<ActivityLine>)

/** Reports from every server, most urgent first. A child task keeps its parent's title as context. */
internal fun activityGroups(sources: List<ActivitySource>, filter: ActivityFilter, query: String): List<ActivityGroup> {
    val terms = query.trim().split(Regex("\\s+")).filter(String::isNotBlank)
    val order = compareByDescending<ActivityLine> { it.unread }.thenByDescending { it.record.timestamp }
    return sources.flatMap { source ->
        source.items.distinctBy { it.key }.groupBy { it.session to it.block }.values.flatMap { reports ->
            val root = reports.firstOrNull { it.id.isEmpty() }
            reports.mapNotNull line@{ report ->
                val unread = report.notifiable && report.key !in source.seen
                if (filter == ActivityFilter.UNREAD && !unread) return@line null
                val parent = if (report.id.isBlank()) "" else root?.title?.ifBlank { root.label }.orEmpty()
                if (terms.isNotEmpty()) {
                    val words = listOf(source.server.label,report.title,report.label,report.context,report.id,
                        report.blockLabel,report.message,report.stateLabel,report.state.label,report.program.label,parent)
                    if (terms.any { term -> words.none { word -> word.contains(term,ignoreCase = true) } })
                        return@line null
                }
                ActivityLine(source.server,report,unread,parent)
            }
        }
    }.groupBy { it.record.state }.map { (state, lines) -> ActivityGroup(state,lines.sortedWith(order)) }
        .sortedBy { it.state.priority }
}

internal fun activityProblem(source: ActivitySource): String? = when {
    !source.connected -> "Connection interrupted. Updates may be out of date."
    source.error.isNotBlank() -> "Couldn’t refresh activity. Showing the last update."
    source.partial -> "Some tasks may be missing."
    else -> null
}

@Composable internal fun WorkspaceTabs(activity: Boolean, unread: Int, modifier: Modifier = Modifier, select: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
        .clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainer).padding(3.dp).selectableGroup()) {
        for (isActivity in listOf(false,true)) {
            val active = activity == isActivity
            val title = if (isActivity) "Activity" else "Sessions"
            Row(Modifier.weight(1f).heightIn(min = 42.dp).clip(RoundedCornerShape(10.dp))
                .then(if (active) Modifier.background(colors.surfaceContainerHighest) else Modifier)
                .selectable(active, role = Role.Tab) { select(isActivity) }
                .semantics { if (isActivity && unread > 0) stateDescription = "$unread unread" }
                .padding(horizontal = 4.dp,vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                Text(title,style = SettingsType.row.forWorkspaceSidebar(),
                    color = if (active) colors.onSurface else colors.onSurfaceVariant,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                if (isActivity && unread > 0) {
                    Spacer(Modifier.width(6.dp))
                    Badge(containerColor = colors.primary) { Text(if (unread > 99) "99+" else unread.toString()) }
                }
            }
        }
    }
}

private fun age(timestamp: Long, now: Long): String {
    if (timestamp <= 0L) return ""
    val minutes = (now - timestamp).coerceAtLeast(0) / 60_000
    return when {
        minutes == 0L -> "Now"
        minutes < 60 -> "${minutes}m ago"
        minutes < 1440 -> "${minutes / 60}h ago"
        else -> DateTimeFormatter.ofPattern("MMM d").format(Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()))
    }
}

@Composable internal fun ActivityList(
    sources: List<ActivitySource>, query: String, onServers: () -> Unit,
    compact: Boolean = false, inbox: RequestInbox? = null, onOpen: (ServerProfile,ActivityRecord) -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf(ActivityFilter.ALL) }
    val groups = remember(sources,filter,query) { activityGroups(sources,filter,query) }
    val problems = remember(sources) { sources.mapNotNull { source -> activityProblem(source)?.let { source.server to it } } }
    val list = rememberLazyListState()
    val colors = MaterialTheme.colorScheme
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { delay(60_000); now = System.currentTimeMillis() }
    }
    LaunchedEffect(filter,query) { list.scrollToItem(0) }
    if (!compact) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (item in ActivityFilter.entries) FilterChip(selected = filter == item, onClick = { filter = item },
            label = { Text(item.title,style = SettingsType.detail.forWorkspaceSidebar()) })
    }
    if (sources.any { it.loading }) LinearProgressIndicator(Modifier.fillMaxWidth())
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        val requests = inbox?.available.orEmpty()
        if (inbox != null && requests.isNotEmpty()) {
            item(key = "requests") {
                Text("Live requests", Modifier.padding(horizontal = 16.dp,vertical = 8.dp).semantics { heading() },
                    style = SettingsType.section.forWorkspaceSidebar(),color = colors.onSurfaceVariant)
            }
            items(requests,key = { "request:${it.server.id}:${it.epoch}:${it.call.id}" }) { item ->
                RequestRow(item) { inbox.review(item) }
            }
            item(key = "end-requests") { HorizontalDivider() }
        }
        items(problems, key = { (server) -> "problem:${server.id}" }) { (server, problem) ->
            Column(Modifier.padding(horizontal = 16.dp,vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ServerGlyph(server.icon, Modifier.size(18.dp))
                    Text(server.label, style = SettingsType.section.forWorkspaceSidebar(), color = colors.onSurfaceVariant)
                }
                Text(problem, style = SettingsType.detail.forWorkspaceSidebar(), color = colors.error)
            }
        }
        for (group in groups) {
            item(key = "state:${group.state}") { ActivityGroupHeader(group.state) }
            items(group.lines, key = { "task:${it.server.id}:${it.record.key}" }) { line ->
                ActivityEntry(line, now, showServer = sources.size > 1) { onOpen(line.server,line.record) }
            }
        }
        if (requests.isEmpty() && groups.isEmpty() && problems.isEmpty() && sources.none { it.loading }) item(key = "empty") {
            val empty = sources.none { it.items.isNotEmpty() }
            Column(Modifier.fillMaxWidth().padding(24.dp),horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(when {
                    sources.isEmpty() -> "Connect a server to see activity"
                    filter == ActivityFilter.UNREAD && query.isBlank() -> "No unread updates"
                    !empty -> "No matching tasks"
                    else -> "No task reports yet"
                },style = SettingsType.paneTitle)
                if (sources.isEmpty()) OutlinedButton(onServers) { Text("Servers") }
                else if (empty) Text("Programs that report their status to Rex appear here.", style = SettingsType.detail)
            }
        }
    }
}

@Composable private fun ActivityGroupHeader(state: ActivityState) {
    val tint = workspaceStatusColor(state)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Centered over the program icons below.
        Box(Modifier.width(20.dp), contentAlignment = Alignment.Center) { CalmStatusDot(tint,state == ActivityState.WORKING) }
        Text(state.label, Modifier.semantics { heading() },
            style = SettingsType.section.forWorkspaceSidebar(), color = tint)
    }
}

@Composable private fun ActivityEntry(line: ActivityLine, now: Long, showServer: Boolean, open: () -> Unit) {
    val report = line.record
    val colors = MaterialTheme.colorScheme
    val title = report.title.ifBlank { report.label }
    val detail = SettingsType.detail.forWorkspaceSidebar()
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open terminal", onClick = open)
        .semantics { stateDescription = if (line.unread) "${report.stateLabel}, unread" else report.stateLabel }
        .padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ProgramIcon(report.program, Modifier.padding(top = 1.dp).size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, Modifier.weight(1f).alignByBaseline(), style = SettingsType.paneTitle.forWorkspaceSidebar(), maxLines = 2,
                    overflow = TextOverflow.Ellipsis, fontWeight = if (line.unread) FontWeight.Bold else FontWeight.Medium)
                val time = report.progress?.let { "$it%" } ?: age(report.timestamp,now)
                if (time.isNotBlank()) Text(time, Modifier.alignByBaseline(), style = detail, color = colors.onSurfaceVariant)
                if (line.unread) Box(Modifier.padding(top = 7.dp).size(8.dp).background(colors.primary,CircleShape))
            }
            if (report.message.isNotBlank() && report.message != title)
                Text(report.message, style = detail, maxLines = 3, overflow = TextOverflow.Ellipsis)
            val context = listOf(report.stateLabel.takeIf { it != report.state.label }.orEmpty(),
                line.server.label.takeIf { showServer }.orEmpty(), report.context, line.parent)
                .filter { it.isNotBlank() }.joinToString(" · ")
            if (context.isNotBlank()) Text(context, style = detail, color = colors.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
