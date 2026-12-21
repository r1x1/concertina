package io.github.r1x1.concertina

import java.net.URI
import java.util.Locale

/** The visible pane order is shared with the header switcher and swipe navigation. */
internal class PaneOverview(
    val tab: SwipeTab,
    val pane: SwipePane,
    val session: String,
    state: AppState,
    server: ServerProfile,
    val status: PaneTileStatus,
    activity: ActivityRecord?,
    val ready: Boolean,
    controlled: Boolean,
) {
    val block = state.activeBlock?.details
    val index = tab.panes.indexOf(pane) + 1
    val directory = state.directories[pane.id].orEmpty()
    val terminalTitle = state.titles[pane.id].orEmpty()
    val cached = pane.id in state.cachedPrograms
    val preview = state.phase == "preview"
    val input = when {
        preview -> "Preview"
        block?.renderable == false -> block.status
        !ready || state.selectedBlock != pane.id -> "Paused"
        controlled -> "This device"
        state.otherOwner -> "Another device"
        else -> "Read-only"
    }

    // A newer terminal progress report can supersede a finished activity.
    private val current = activity?.takeIf {
        it.block == pane.id && it.session == state.selectedSession && it.state == status.state
    }
    val activityLabel = status.terminalProgress?.label ?: current?.stateLabel ?: status.state?.label ?: "Idle"
    val message = current?.let { it.message.ifBlank { it.title } }.orEmpty()
        .takeUnless { it == pane.title || it == activityLabel }.orEmpty()
    val updated = current?.timestamp ?: 0L

    // Show the host and port only. SSH endpoints can contain a username and a remote path.
    private val uri = if (preview) null else runCatching { URI(server.endpoint) }.getOrNull()
    val serverName = if (preview) "Preview" else server.label
    val host = uri?.host?.let { if (uri.port > 0) "$it:${uri.port}" else it }.orEmpty()
    val transport = uri?.scheme?.uppercase(Locale.ROOT).orEmpty()
    val serverInfo = if (preview) RexServerInfo() else state.serverInfo
}

internal fun WindowItem.overviewMap(): WindowItem {
    val visible = visiblePanes()
    val placements = layout.filterNot { it.minimized }
    // Older servers can omit geometry. Present those panes in switcher order.
    val tiles = if (visible.all { block -> placements.any { it.id == block.id } }) placements
        else visible.mapIndexed { index, pane ->
            PanePlacement(pane.id, index.toFloat() / visible.size, 0f, 1f / visible.size, 1f)
        }
    return copy(blocks = visible, layout = tiles)
}
