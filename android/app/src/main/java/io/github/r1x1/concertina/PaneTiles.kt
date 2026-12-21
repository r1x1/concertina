package io.github.r1x1.concertina

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

/** From this window width, in dp, Workspace can stay open beside the terminal. */
internal const val WideWorkspaceWidth = 840f
internal const val PinnedWorkspaceWidth = 320f
private const val MinTileWidth = 240f
private const val MinTileHeight = 180f
private const val MaxTiles = 6

/** The current tab's split, when every pane in it is still useful at its share of the screen. */
internal fun WindowItem.paneTiles(selected: String, width: Float, height: Float): List<PanePlacement>? {
    if (zoomed.isNotBlank()) return null
    val tiles = layout.filter { pane -> !pane.floating && !pane.minimized && blocks.any { it.id == pane.id } }
    return tiles.takeIf { it.size in 2..MaxTiles && it.any { pane -> pane.id == selected } &&
        it.all { pane -> pane.width * width >= MinTileWidth && pane.height * height >= MinTileHeight } }
}

/**
 * Shows [tiles] side by side. The selected pane is [live]. The others stream their own output,
 * and a tap moves the keyboard to them.
 */
@Composable internal fun PaneTiles(
    client: RexConnection, state: AppState, window: WindowItem?, tiles: List<PanePlacement>?, selected: String,
    siblings: List<PaneSibling>, fontSize: Float, streaming: Boolean, onSelect: (String) -> Unit, live: @Composable () -> Unit,
) {
    val sizes = remember(client, window?.id) { mutableStateMapOf<String, Pair<Int, Int>>() }
    if (window != null && tiles != null) {
        val wanted = if (streaming) tiles.filter { it.id != selected }.mapNotNull { pane -> sizes[pane.id]?.let { pane.id to it } } else emptyList()
        LaunchedEffect(client, state.selectedSession, window.id, wanted, state.connectionEpoch) {
            // The keyboard and a changed selection both move several panes at once.
            delay(200)
            client.mirror(state.selectedSession, window.id, wanted)
        }
        DisposableEffect(client, state.selectedSession, window.id) {
            onDispose { client.mirror(state.selectedSession, window.id, emptyList()) }
        }
    }
    PaneTileLayout(tiles, selected, siblings, onSelect, live) { id ->
        val frame = client.paneFrames[id]
        val palette = LocalTerminalPalette.current
        Box(Modifier.fillMaxSize()) {
            AndroidView(
                factory = { TerminalView(it).apply { interactive = false; isFocusable = false } },
                modifier = Modifier.fillMaxSize(),
                update = { view ->
                    view.setFocusedAppearance(fontSize, palette)
                    view.onFocusTap = { onSelect(id) }
                    view.onDimensions = { columns, rows -> sizes[id] = columns to rows }
                    view.onScroll = { lines -> if (window != null) client.scrollMirror(window.id, id, lines) }
                    view.screen = frame
                },
            )
            if (frame == null) PanePreviewPlaceholder(state.programs[id] ?: ProgramIdentity.Terminal, minimized = false)
        }
    }
}

@Composable internal fun PaneTileLayout(
    tiles: List<PanePlacement>?, selected: String, siblings: List<PaneSibling>, onSelect: (String) -> Unit,
    live: @Composable () -> Unit, sibling: @Composable (String) -> Unit,
) {
    val divider = MaterialTheme.colorScheme.outlineVariant
    BoxWithConstraints(Modifier.fillMaxSize().then(if (tiles == null) Modifier else Modifier.background(divider))) {
        fun Modifier.tile(pane: PanePlacement) = offset(maxWidth * pane.x, maxHeight * pane.y)
            .size(maxWidth * pane.width, maxHeight * pane.height)
            .padding(end = if (pane.x + pane.width < .999f) 1.dp else 0.dp, bottom = if (pane.y + pane.height < .999f) 1.dp else 0.dp)
        for (pane in tiles.orEmpty()) if (pane.id != selected) key(pane.id) {
            Column(Modifier.tile(pane)) {
                siblings.firstOrNull { it.id == pane.id }?.let { TileHeader(it, false) { onSelect(pane.id) } }
                Box(Modifier.fillMaxWidth().weight(1f)) { sibling(pane.id) }
            }
        }
        // The live terminal keeps one place in the composition while its bounds change.
        val bounds = tiles?.firstOrNull { it.id == selected }
        Column(if (bounds == null) Modifier.fillMaxSize() else Modifier.tile(bounds)) {
            if (bounds != null) siblings.firstOrNull { it.id == selected }?.let { TileHeader(it, true) {} }
            Box(Modifier.fillMaxWidth().weight(1f)) { live() }
        }
    }
}

@Composable private fun TileHeader(pane: PaneSibling, focused: Boolean, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (focused) colors.surfaceContainerHighest else colors.surfaceContainerLow, tween(FeedbackMillis),
        label = "Tile header")
    val ink = if (focused) colors.onSurface else colors.onSurfaceVariant
    val status = pane.status?.label.orEmpty()
    Row(Modifier.fillMaxWidth().background(fill).clickable(enabled = !focused, role = Role.Tab, onClick = onSelect)
        .semantics { selected = focused; if (status.isNotBlank()) stateDescription = status }
        .drawBehind { if (focused) drawRect(colors.primary, size = size.copy(height = 2.dp.toPx())) }
        .heightIn(min = 48.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ProgramIcon(pane.program, Modifier.size(17.dp))
        Text(pane.title, Modifier.weight(1f), color = ink, style = SettingsType.detail, maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Normal)
        if (status.isNotBlank()) Text(status, style = SettingsType.detail.copy(fontSize = SettingsType.section.fontSize),
            color = colors.onSurfaceVariant, maxLines = 1)
    }
}
