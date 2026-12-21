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

internal enum class ActivityFilter(val title: String, val state: ActivityState? = null) {
    ALL("All"), UNREAD("Unread"), NEEDS("Needs you", ActivityState.BLOCKED),
    FAILED("Failed", ActivityState.ERROR), WORKING("Working", ActivityState.WORKING),
    DONE("Finished", ActivityState.DONE),
}

internal data class ActivityLine(val record: ActivityRecord, val unread: Boolean, val parent: String)
internal data class ActivitySection(val source: ActivitySource, val lines: List<ActivityLine>)

internal fun activitySections(
    sources: List<ActivitySource>, filter: ActivityFilter, query: String,
): List<ActivitySection> {
    val terms = query.trim().split(Regex("\\s+")).filter(String::isNotBlank)
    val priority = compareBy<ActivityLine> { it.record.state.priority }
        .thenByDescending { it.unread }.thenByDescending { it.record.timestamp }
    return sources.mapNotNull { source ->
        val panes = source.items.distinctBy { it.key }.groupBy { it.session to it.block }
        val groups = panes.values.mapNotNull { reports ->
            val root = reports.firstOrNull { it.id.isEmpty() }
            val lines = reports.mapNotNull line@{ report ->
                val unread = report.notifiable && report.key !in source.seen
                if (filter == ActivityFilter.UNREAD && !unread || filter.state != null && filter.state != report.state)
                    return@line null
                val parent = if (report.id.isBlank()) "" else root?.title?.ifBlank { root.label }.orEmpty()
                if (terms.isNotEmpty()) {
                    val words = listOf(source.server.label,report.title,report.label,report.context,report.id,
                        report.blockLabel,report.message,report.stateLabel,report.program.label,parent)
                    if (terms.any { term -> words.none { word -> word.contains(term,ignoreCase = true) } })
                        return@line null
                }
                ActivityLine(report,unread,parent)
            }.sortedWith(priority)
            lines.takeIf { it.isNotEmpty() }
        }.sortedWith { a,b -> priority.compare(a.first(),b.first()) }
        if (groups.isEmpty() && !source.partial && source.error.isBlank() && !source.loading && source.connected) null
        else ActivitySection(source, groups.flatten())
    }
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
    compact: Boolean = false, inbox: RequestInbox? = null, onInspect: (ServerProfile,ActivityRecord) -> Unit,
) {
    var filter by rememberSaveable { mutableStateOf(ActivityFilter.ALL) }
    val sections = remember(sources,filter,query) { activitySections(sources,filter,query) }
    val list = rememberLazyListState()
    val colors = MaterialTheme.colorScheme
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) { delay(60_000); now = System.currentTimeMillis() }
    }
    LaunchedEffect(filter,query) { list.scrollToItem(0) }
    if (!compact) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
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
        for ((source, lines) in sections) {
            val server = source.server
            item(key = "server:${server.id}") {
                Column(Modifier.padding(horizontal = 16.dp,vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ServerGlyph(server.icon, Modifier.size(18.dp))
                        Text(server.label, style = SettingsType.section.forWorkspaceSidebar(),
                            color = colors.onSurfaceVariant, modifier = Modifier.semantics { heading() })
                    }
                    val problem = when {
                        !source.connected -> "Connection interrupted. Updates may be out of date."
                        source.error.isNotBlank() -> "Couldn’t refresh activity. Showing the last update."
                        source.partial -> "Some tasks may be missing."
                        else -> null
                    }
                    if (problem != null) Text(problem, style = SettingsType.detail, color = colors.error)
                }
            }
            items(lines, key = { "task:${server.id}:${it.record.key}" }) { line ->
                ActivityEntry(line, now) { onInspect(server,line.record) }
            }
        }
        if (requests.isEmpty() && sections.all { it.lines.isEmpty() } && sources.none { it.loading }) item(key = "empty") {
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

@Composable private fun ActivityEntry(line: ActivityLine, now: Long, open: () -> Unit) {
    val report = line.record
    val colors = MaterialTheme.colorScheme
    val status = workspaceStatusColor(report.state,report.terminalProgress)
    val title = report.title.ifBlank { report.label }
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "View output read only", onClick = open)
        .semantics { if (line.unread) stateDescription = "Unread" }
        .padding(start = if (line.parent.isBlank()) 16.dp else 32.dp, end = 16.dp, top = 9.dp, bottom = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CalmStatusDot(status,report.state == ActivityState.WORKING)
            Text(report.stateLabel + (report.progress?.let { " · $it%" } ?: ""),
                style = SettingsType.section.forWorkspaceSidebar(),color = status,modifier = Modifier.weight(1f))
            Text(age(report.timestamp,now),style = SettingsType.detail.forWorkspaceSidebar(),color = colors.onSurfaceVariant)
            if (line.unread) Spacer(Modifier.size(8.dp).background(colors.primary,CircleShape))
        }
        Text(title,style = SettingsType.paneTitle.forWorkspaceSidebar(),maxLines = 2,overflow = TextOverflow.Ellipsis,
            fontWeight = if (line.unread) FontWeight.Bold else FontWeight.Medium)
        if (report.message.isNotBlank() && report.message != title)
            Text(report.message,style = SettingsType.row.forWorkspaceSidebar(),maxLines = 3,overflow = TextOverflow.Ellipsis)
        val context = listOf(report.context,line.parent).filter { it.isNotBlank() }.joinToString(" · ")
        if (context.isNotBlank()) Text(context,style = SettingsType.detail.forWorkspaceSidebar(),
            color = colors.onSurfaceVariant,maxLines = 2,overflow = TextOverflow.Ellipsis)
    }
    HorizontalDivider(Modifier.padding(start = 16.dp),color = colors.outlineVariant.copy(alpha = .6f))
}
