package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.launch

private enum class ExtraKeysMenu { CLOSED, TAPPED, HELD, ARROWS, INDEX }

@Composable internal fun ExtraKeysButton(
    controlled: Boolean,
    target: String,
    sections: List<FnMenuSection>,
    catalog: Map<String, ToolbarButton>,
    enterAction: ToolbarEnterAction,
    canCopy: Boolean,
    isActive: (ToolbarButton) -> Boolean,
    onActivate: (ToolbarButton) -> Unit,
    onEdit: () -> Unit,
    onPrompt: ((Int) -> Unit)? = null,
) {
    var menu by remember(target) { mutableStateOf(ExtraKeysMenu.CLOSED) }
    var highlighted by remember(target) { mutableStateOf<String?>(null) }
    val expanded = menu != ExtraKeysMenu.CLOSED
    var trigger by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var screenAnchor by remember { mutableStateOf(Rect.Zero) }
    val cells = remember { mutableMapOf<String, LayoutCoordinates>() }
    val haptics = LocalHapticFeedback.current
    val activate by rememberUpdatedState(onActivate)
    val buttons by rememberUpdatedState(catalog)
    fun choose(item: ToolbarButton, held: Boolean) {
        if (item == ToolbarKey.ARROWS) {
            menu = ExtraKeysMenu.ARROWS
            return
        }
        if (held || item is ToolbarButton.Macro || item == ToolbarKey.ENTER ||
            item is ToolbarKey && item.isFunction) menu = ExtraKeysMenu.CLOSED
        activate(item)
    }
    val colors = MaterialTheme.colorScheme
    val activePalette = rememberDockKeyPalette(active = expanded, readable = true)
    val keyPalette = if (expanded) activePalette else colors.idleToolbarActionPalette()
    Box {
        Box(
            Modifier
                .toolbarActionKey(keyPalette)
                .onGloballyPositioned {
                    trigger = it
                    screenAnchor = Rect(it.localToScreen(Offset.Zero), it.size.toSize())
                }
                .pointerInput(target, controlled, enterAction) {
                    if (!controlled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (menu != ExtraKeysMenu.CLOSED) return@awaitEachGesture
                        val hold = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                        hold.consume()
                        menu = ExtraKeysMenu.HELD
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.singleOrNull() ?: break
                                if (change.id != down.id || change.isConsumed || menu != ExtraKeysMenu.HELD) break
                                change.consume()
                                val position = trigger?.localToScreen(change.position) ?: break
                                // The menu has its own window. Use its visible cell bounds even
                                // when it animates, scrolls, or opens on the other side of Fn.
                                highlighted = cells.entries.firstOrNull { (_, cell) ->
                                    cell.isAttached && cell.boundsInWindow().contains(
                                        cell.localToWindow(cell.screenToLocal(position)),
                                    )
                                }?.key
                                if (!change.pressed) {
                                    highlighted?.let { buttons[it] }?.let { choose(it, held = true) }
                                    break
                                }
                            }
                        } finally {
                            if (menu == ExtraKeysMenu.HELD) menu = ExtraKeysMenu.CLOSED
                            highlighted = null
                        }
                    }
                }
                .clickable(role = Role.Button) { menu = if (expanded) ExtraKeysMenu.CLOSED else ExtraKeysMenu.TAPPED }
                .semantics {
                    contentDescription = "More terminal keys"
                    selected = expanded
                },
            contentAlignment = Alignment.Center,
        ) {
            DockKeyLabel("Fn", keyPalette.content, emphasized = expanded)
        }
        if (expanded) {
            val groups = remember(sections, catalog) {
                sections.mapNotNull { section ->
                    val items = section.buttons.mapNotNull(catalog::get)
                    if (items.isEmpty()) null else section to items
                }
            }
            val grid = rememberLazyGridState()
            val showIndex = groups.size > 1
            val indexing = menu == ExtraKeysMenu.INDEX
            val arrows = menu == ExtraKeysMenu.ARROWS
            ContextMenuPopup(
                onDismissRequest = { menu = ExtraKeysMenu.CLOSED },
                modifier = Modifier.width(292.dp).semantics { contentDescription = "Fn menu" },
                triggerBounds = screenAnchor,
                fitAvailableHeight = true,
            ) {
                Column(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (arrows || indexing) {
                            ChromeButton(ChromeIcon.LEFT, "Back to Fn buttons") { menu = ExtraKeysMenu.TAPPED }
                        }
                        val jump = showIndex && !arrows && !indexing
                        Row(Modifier.weight(1f).then(if (jump) Modifier.clickable(role = Role.Button) {
                            menu = ExtraKeysMenu.INDEX
                        } else Modifier).heightIn(min = 44.dp).padding(start = if (arrows || indexing) 0.dp else 14.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            val title = when {
                                arrows -> "Arrow keys"
                                indexing -> "Sections"
                                jump -> "Jump to section"
                                else -> groups.firstOrNull()?.first?.title ?: "Fn menu"
                            }
                            Text(title, Modifier.weight(1f, fill = false).semantics { heading() },
                                style = SettingsType.section, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                color = if (jump) colors.primary else colors.onSurfaceVariant)
                            if (jump) ChromeSymbol(ChromeIcon.CHEVRON, Modifier.padding(start = 6.dp).size(16.dp), colors.primary)
                        }
                        if (!arrows && !indexing) FnPageButton(grid)
                        ChromeButton(ChromeIcon.EDIT, "Edit Fn menu") {
                            menu = ExtraKeysMenu.CLOSED
                            onEdit()
                        }
                    }
                    when {
                        arrows -> Column(Modifier.verticalScroll(rememberScrollState())) {
                            ArrowPopupContent(controlled, { code ->
                                activate(ToolbarKey.entries.first { it.terminal == code })
                            }, controlled, target, onPrompt)
                        }
                        indexing -> LazyColumn {
                            items(groups, key = { it.first.id }) { (section, _) ->
                                MenuAction(section.title, ChromeIcon.GRID) {
                                    val index = groups.takeWhile { it.first != section }.sumOf { 1 + it.second.size }
                                    grid.requestScrollToItem(index)
                                    menu = ExtraKeysMenu.TAPPED
                                }
                            }
                        }
                        groups.isEmpty() -> Text("Use the pencil to add buttons.",
                            Modifier.padding(start = 14.dp, end = 14.dp, bottom = 16.dp), style = SettingsType.detail)
                        else -> FnGrid(groups, grid, Modifier.weight(1f, fill = false)) { item ->
                            val enabled = when (item) {
                                ToolbarKey.COPY_VIEWPORT -> canCopy
                                ToolbarKey.ARROWS -> controlled || onPrompt != null
                                else -> controlled
                            }
                            DisposableEffect(item.id) { onDispose { cells.remove(item.id) } }
                            FnButton(item, enterAction, enabled, highlighted == item.id || isActive(item),
                                target, Modifier.onGloballyPositioned {
                                    if (enabled) cells[item.id] = it else cells.remove(item.id)
                                }) { choose(item, held = false) }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun FnPageButton(grid: LazyGridState) {
    val scope = rememberCoroutineScope()
    if (grid.canScrollForward) {
        ChromeButton(ChromeIcon.CHEVRONS_DOWN, "More Fn buttons") {
            scope.launch {
                val viewport = grid.layoutInfo.viewportSize.height
                grid.animateScrollBy(viewport * .85f)
            }
        }
    } else if (grid.canScrollBackward) {
        ChromeButton(ChromeIcon.UP, "Back to first Fn button") { grid.requestScrollToItem(0) }
    }
}

@Composable private fun FnGrid(
    groups: List<Pair<FnMenuSection, List<ToolbarButton>>>,
    grid: LazyGridState,
    modifier: Modifier,
    button: @Composable (ToolbarButton) -> Unit,
) {
    val largeText = LocalDensity.current.fontScale > 1.3f
    // Twelve tracks fit four short keys, three navigation keys, or two named actions.
    LazyVerticalGrid(
        columns = GridCells.Fixed(12), state = grid, modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        groups.forEach { (section, choices) ->
            if (groups.size > 1) item(key = "title:${section.id}", span = { GridItemSpan(12) }) {
                Text(section.title, Modifier.padding(start = 6.dp, top = 6.dp).semantics { heading() },
                    style = SettingsType.section, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val narrowSpan = when {
                largeText -> 6
                choices.any { it is ToolbarKey && !it.showsIcon && it.keyCap.length >= 4 } -> 4
                else -> 3
            }
            items(choices, key = { it.id }, span = { item ->
                GridItemSpan(when {
                    item == ToolbarKey.ENTER || item.keyCap.length > 13 -> 12
                    item !is ToolbarKey || item.isFunction -> if (largeText) 12 else 6
                    else -> narrowSpan
                })
            }) { button(it) }
        }
    }
}

@Composable private fun FnButton(
    item: ToolbarButton,
    enterAction: ToolbarEnterAction,
    enabled: Boolean,
    active: Boolean,
    target: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val label = if (item == ToolbarKey.ENTER) enterAction.label else item.label
    val icon = if (item == ToolbarKey.ENTER) enterAction.icon else item.icon.takeIf { item.showsIcon }
    val named = item !is ToolbarKey || item.isFunction || item == ToolbarKey.ENTER
    val palette = rememberDockKeyPalette(active, enabled, accented = item is ToolbarButton.Macro)
    Row(modifier.heightIn(min = 48.dp).clip(DockKeyShape).background(palette.container)
        .border(1.dp, palette.border, DockKeyShape)
        .semantics(mergeDescendants = true) {
            contentDescription = label
            selected = active
        }
        .then(if (item in RepeatToolbarKeys) Modifier.repeatKey(enabled, target, onKey = onClick)
            else Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick))
        .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) ChromeSymbol(icon, Modifier.size(18.dp), palette.content)
        if (named) Text(label, style = SettingsType.detail, color = palette.content,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        else if (icon == null) Text(item.keyCap, style = DockKeyLabelStyle, color = palette.content)
    }
}
