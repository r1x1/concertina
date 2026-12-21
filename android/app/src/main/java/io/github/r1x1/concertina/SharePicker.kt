package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal data class ShareGroup(val title: String, val panes: List<PaneCatalogTarget>)

/** Agents with the latest reports come first, then every other terminal under its server. */
internal fun shareGroups(
    sources: List<PaneCatalogSource>, activity: List<ActivitySource>, files: Boolean, query: String,
): List<ShareGroup> {
    val terms = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
    val panes = sources.flatMap { it.panes }.filter { target ->
        val fields = listOf(target.title, target.pane.label, target.pane.directory, target.pane.program.label,
            target.session.label, target.server.label)
        // Rex uploads files only to its own shells.
        (if (files) target.pane.details.shell else target.pane.details.renderable) &&
            terms.all { term -> fields.any { it.contains(term, ignoreCase = true) } }
    }
    val reported = activity.flatMap { source ->
        source.items.map { Triple(source.server.id, it.session, it.block) to it.timestamp }
    }.groupBy({ it.first }, { it.second }).mapValues { it.value.max() }
    fun lastReport(target: PaneCatalogTarget) = reported[Triple(target.server.id, target.session.id, target.pane.block)]
    val recent = panes.filter { it.pane.program.takesPrompts && lastReport(it) != null }
        .sortedByDescending(::lastReport).take(MaxRecent)
    val shown = recent.mapTo(hashSetOf()) { it.key }
    return listOf(ShareGroup("Recent", recent)).filter { it.panes.isNotEmpty() } +
        panes.filter { it.key !in shown }.groupBy { it.server.id }.values.map { ShareGroup(it.first().server.label, it) }
}

private const val MaxRecent = 4

@Composable internal fun SharePicker(model: RexModel, shared: SharedItems, onClose: () -> Unit) {
    DisposableEffect(model) {
        model.showPaneCatalog(true)
        onDispose { model.showPaneCatalog(false) }
    }
    val waiting = model.hasRequestedConnections && model.paneCatalogSources.isEmpty() || model.paneCatalogSources.any { it.loading }
    SettingsDrawer("Send to a terminal", "Cancel sharing", onClose, subtitle = shared.title) {
        SharePickerContent(shared, model.paneCatalogSources, model.activitySources, waiting, model.servers.size > 1, model::shareTo)
    }
}

@Composable internal fun ColumnScope.SharePickerContent(
    shared: SharedItems, sources: List<PaneCatalogSource>, activity: List<ActivitySource>, waiting: Boolean, showServer: Boolean,
    onOpen: (PaneCatalogTarget) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var query by rememberSaveable { mutableStateOf("") }
    val groups = remember(sources, activity, shared, query) { shareGroups(sources, activity, shared.files.isNotEmpty(), query) }
    WorkspaceSearch(query, { query = it }, Modifier.padding(horizontal = 16.dp, vertical = 6.dp), placeholder = "Search terminals")
    LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
        for ((index, group) in groups.withIndex()) {
            item("$index:${group.title}") {
                Text(group.title, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp).semantics { heading() },
                    style = SettingsType.section, color = colors.onSurfaceVariant)
            }
            items(group.panes, key = { it.key }) { target ->
                val place = target.pane.details.subtitle(target.pane.directory)
                WorkspacePaneRow(target.title, target.pane.program,
                    PaneTileStatus(target.activity, target.activity?.label.orEmpty(), null, target.activity == ActivityState.WORKING, 0, null),
                    listOf(target.server.label.takeIf { showServer && index == 0 && group.title == "Recent" }.orEmpty(),
                        target.session.label, place).filter { it.isNotBlank() }.joinToString(" · "),
                    false, null, true, { onOpen(target) }, Modifier.padding(horizontal = 8.dp))
            }
        }
        if (groups.isEmpty() || waiting) item("status") {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (waiting) OperationSpinner(size = 18.dp, color = colors.onSurfaceVariant)
                Text(when {
                    waiting -> "Loading terminals"
                    query.isNotBlank() -> "No matching terminals"
                    sources.isEmpty() -> "Connect to a server, then share again."
                    shared.files.isNotEmpty() -> "No open shell can receive files."
                    else -> "No open terminals"
                }, style = SettingsType.body, color = colors.onSurfaceVariant)
            }
        }
    }
}
