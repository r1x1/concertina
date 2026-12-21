package io.github.r1x1.concertina

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Unread reports outside the pane on screen, with the state that matters most among them. */
internal data class OtherTasks(val count: Int = 0, val state: ActivityState? = null) {
    val description: String get() = if (count == 1) "1 unread update" else "$count unread updates"
}

internal fun otherTasks(sources: List<ActivitySource>, onScreen: WatchedPanes?): OtherTasks {
    val unread = sources.filter { it.connected }.flatMap { source ->
        source.items.distinctBy { it.key }.filter {
            it.notifiable && it.key !in source.seen && onScreen?.contains(source.server, it) != true
        }
    }
    return OtherTasks(unread.size, unread.minByOrNull { it.state.priority }?.state)
}

/** A report that is waiting on you in a terminal that isn't on screen. */
internal data class WaitingTask(val server: ServerProfile, val record: ActivityRecord) {
    private val program = record.program.label.takeUnless { it.isBlank() || it == ProgramIdentity.Terminal.label }
    private val task = TaskAlertSpec.cleanTaskLabel(record)
    val title: String get() {
        val name = program ?: task
        return when {
            record.state == ActivityState.ERROR -> "$name failed"
            record.kind == "question" -> "$name has a question"
            record.kind == "permission" -> "$name needs approval"
            record.kind == "auth" -> "$name needs you to sign in"
            else -> "$name needs you"
        }
    }
    val detail: String get() = listOfNotNull(task.takeIf { program != null && it != program }, server.label)
        .filter { it.isNotBlank() }.joinToString(" · ")
}

/**
 * Announces each request or failure once. Anything already waiting when a server first
 * reports only adds to the unread count, so opening the app never starts with a backlog.
 */
internal class TaskNotices {
    private val announced = hashMapOf<Pair<String, String>, Set<String>>()
    var waiting by mutableStateOf<List<WaitingTask>>(emptyList())
        private set

    /** [scanned] holds the servers whose activity has loaded. [quiet] is true while Activity itself is open. */
    fun update(sources: List<ActivitySource>, scanned: Set<String>, onScreen: WatchedPanes?, quiet: Boolean) {
        val servers = sources.map { it.server.id to it.server.endpoint }.toSet()
        announced.keys.retainAll(servers)
        val open = mutableMapOf<String, WaitingTask>()
        val fresh = mutableListOf<String>()
        for (source in sources) {
            if (!source.connected || source.server.id !in scanned) continue
            val server = source.server.id to source.server.endpoint
            val reports = source.items.distinctBy { it.key }.filter { it.notifiable && it.state != ActivityState.DONE }
            val versions = reports.associateBy { "${it.key}:${it.attentionVersion}" }
            val known = announced[server]
            for ((version, report) in versions) {
                if (report.key in source.seen || onScreen?.contains(source.server, report) == true) continue
                val id = "${source.server.id}:$version"
                open[id] = WaitingTask(source.server, report)
                if (known != null && version !in known && !quiet) fresh += id
            }
            // A partial scan can miss a report briefly. Don't announce it again when it returns.
            announced[server] = if (source.partial) known.orEmpty() + versions.keys else versions.keys.toSet()
        }
        val kept = if (quiet) emptyList() else waiting.mapNotNull { task ->
            open["${task.server.id}:${task.record.key}:${task.record.attentionVersion}"]
        }
        val next = (fresh.mapNotNull(open::get) + kept).distinct().sortedBy { it.record.state.priority }
        if (next != waiting) waiting = next
    }

    fun clear() { waiting = emptyList() }
}

@Composable internal fun WaitingTaskNotice(
    tasks: List<WaitingTask>, active: Boolean, onDismiss: () -> Unit, onOpen: (WaitingTask) -> Unit, onShowAll: () -> Unit,
) {
    val first = tasks.firstOrNull()
    val identity = first?.let { tasks.map { Triple(it.server.id, it.record.key, it.record.attentionVersion) } }
    FloatingNotice(identity, timeout = 10_000, onDismiss = onDismiss, active = active) {
        if (first != null) WaitingTaskLine(first, tasks.size, { onDismiss(); onOpen(first) }, { onDismiss(); onShowAll() })
    }
}

@Composable internal fun WaitingTaskLine(first: WaitingTask, count: Int, onOpen: () -> Unit, onShowAll: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    NoticeLayout(
        accent = workspaceStatusColor(first.record.state),
        icon = { ProgramIcon(first.record.program, Modifier.size(18.dp)) },
        actions = {
            if (count == 1) NoticeAction("Open", primary = true, description = "Open ${first.detail}", onClick = onOpen)
            else NoticeAction("Show", primary = true, description = "Show all in Activity", onClick = onShowAll)
        },
    ) {
        Text(if (count == 1) first.title else "$count tasks need you", style = NoticeType.title, color = colors.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(if (count == 1) first.detail else first.title, style = NoticeType.detail,
            color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
