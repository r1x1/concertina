package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import java.util.UUID
import kotlin.math.abs

private enum class ToolbarPalette(val label: String) {
    KEYS("Keys"), SHORTCUTS("Ctrl shortcuts"), MACROS("Macros");

    fun includes(button: ToolbarButton): Boolean = when (button) {
        is ToolbarKey -> this == if (button.controlLetter.isEmpty()) KEYS else SHORTCUTS
        is ToolbarButton.Shortcut -> this == SHORTCUTS
        is ToolbarButton.Macro -> this == MACROS
    }
}

private data class ToolbarButtonDrag(val id: String, val sourceRow: String?)

@Composable internal fun KeyboardToolbarSheet(
    rows: List<ToolbarRow>,
    buttons: Map<String, ToolbarButton>,
    onSave: (List<ToolbarRow>) -> Unit,
    onClose: () -> Unit,
) {
    var encoded by rememberSaveable {
        mutableStateOf(ToolbarLayout.encode(rows.map { row -> row.copy(buttons = row.buttons.filter { it in buttons }) }))
    }
    val draft = remember(encoded) { ToolbarLayout.decode(encoded) }
    val latestDraft by rememberUpdatedState(draft)
    var selectedRow by rememberSaveable { mutableStateOf(draft.first().id) }
    var selectedSlot by rememberSaveable { mutableIntStateOf(0) }
    var palette by rememberSaveable { mutableStateOf(ToolbarPalette.KEYS) }
    val selected = draft.first { it.id == selectedRow }
    val selectedButton = buttons[selected.buttons.getOrNull(selectedSlot)]
    val full = selected.buttons.size == ToolbarLayout.MAX_KEYS
    val available = remember(palette, buttons, selected.buttons) {
        buttons.values.filter { it.id !in selected.buttons && palette.includes(it) }
    }
    val latestAvailable by rememberUpdatedState(available)

    val rowList = rememberLazyListState()
    val rowDrag = remember(rowList) { ReorderDrag(rowList) }
    val rowIds = remember(draft) { draft.map { it.id } }
    val paletteList = rememberLazyGridState()
    val density = LocalDensity.current
    val rtl by rememberUpdatedState(LocalLayoutDirection.current == LayoutDirection.Rtl)
    val rowBounds = remember { mutableMapOf<String, Rect>() }
    val slotBounds = remember { mutableMapOf<Pair<String, String>, Rect>() }
    val availableBounds = remember { mutableMapOf<String, Rect>() }
    var paletteBounds by remember { mutableStateOf(Rect.Zero) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var dragged by remember { mutableStateOf<ToolbarButtonDrag?>(null) }

    fun select(row: ToolbarRow, slot: Int) {
        selectedRow = row.id
        selectedSlot = slot.coerceIn(0, row.buttons.lastIndex.coerceAtLeast(0))
    }

    fun updateRow(row: ToolbarRow, newButtons: List<String>, slot: Int = selectedSlot) {
        val updated = row.copy(buttons = newButtons)
        encoded = ToolbarLayout.encode(latestDraft.map { if (it.id == row.id) updated else it })
        select(updated, slot)
    }

    fun removeRow(row: ToolbarRow) {
        val current = latestDraft
        val remaining = current - row
        if (remaining.isEmpty()) return
        encoded = ToolbarLayout.encode(remaining)
        if (selectedRow == row.id) select(remaining[current.indexOf(row).coerceAtMost(remaining.lastIndex)], 0)
    }

    fun dropRow(): ToolbarRow? =
        latestDraft.firstOrNull { rowBounds[it.id]?.contains(pointer) == true }

    fun targetIndex(row: ToolbarRow, item: String): Int {
        val slots = row.buttons.mapIndexedNotNull { index, id ->
            slotBounds[row.id to id]?.takeUnless { it.isEmpty }?.let { index to it }
        }
        val last = slots.lastOrNull()
        if (item !in row.buttons && row.buttons.size < ToolbarLayout.MAX_KEYS && last?.first == row.buttons.lastIndex &&
            (if (rtl) pointer.x < last.second.center.x else pointer.x > last.second.center.x)
        ) return row.buttons.size
        return slots.minByOrNull { (_, bounds) -> abs(pointer.x - bounds.center.x) }?.first ?: 0
    }

    val hoverRow = if (dragged == null) null else dropRow()
    val overPalette = dragged != null && paletteBounds.contains(pointer)
    SettingsDrawer("Keyboard toolbar", "Close keyboard toolbar", onClose) {
        BoxWithConstraints(
            Modifier.fillMaxSize().onGloballyPositioned { origin = it.boundsInRoot().topLeft }
                .pointerInput(Unit) {
                    detectTabDrag(
                        start = { position ->
                            val root = position + origin
                            val fromRow = latestDraft.firstOrNull { rowBounds[it.id]?.contains(root) == true }
                            val used = fromRow?.buttons?.firstOrNull { slotBounds[fromRow.id to it]?.contains(root) == true }
                            val availableItem = if (paletteBounds.contains(root)) {
                                latestAvailable.firstOrNull { availableBounds[it.id]?.contains(root) == true }
                            } else null
                            val id = used ?: availableItem?.id
                            if (id == null) false else {
                                dragged = ToolbarButtonDrag(id, fromRow?.id)
                                pointer = root
                                true
                            }
                        },
                        move = { pointer += it },
                        end = {
                            dragged?.let { drag ->
                                val current = latestDraft
                                val destination = dropRow()
                                val source = current.firstOrNull { it.id == drag.sourceRow }
                                if (destination != null) {
                                    val result = ToolbarLayout.drop(destination.buttons, drag.id, targetIndex(destination, drag.id))
                                    val updated = destination.copy(buttons = result)
                                    encoded = ToolbarLayout.encode(current.map { row ->
                                        when (row.id) {
                                            destination.id -> updated
                                            source?.id -> row.copy(buttons = row.buttons - drag.id)
                                            else -> row
                                        }
                                    })
                                    select(updated, result.indexOf(drag.id))
                                } else if (source != null && paletteBounds.contains(pointer)) {
                                    updateRow(source, source.buttons - drag.id)
                                }
                            }
                            dragged = null
                        },
                        cancel = { dragged = null },
                    )
                },
        ) {
            val compact = maxHeight < 380.dp
            val wide = maxWidth >= 520.dp
            val previewHeight = maxOf(
                ToolbarRowHeight + ToolbarVerticalPadding * 2,
                maxHeight * (if (compact) .30f else .38f),
            )
            val colors = MaterialTheme.colorScheme
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp).heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("PREVIEW", Modifier.weight(1f).semantics { heading() },
                        style = SettingsType.section, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    TextButton(
                        enabled = selectedButton != null && dragged == null,
                        onClick = { updateRow(selected, selected.buttons.filterIndexed { index, _ -> index != selectedSlot }) },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("Remove selected", style = SettingsType.detail) }
                    TextButton(
                        onClick = {
                            val row = ToolbarRow(UUID.randomUUID().toString())
                            encoded = ToolbarLayout.encode(listOf(row) + draft)
                            select(row, 0)
                            rowList.requestScrollToItem(0)
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("Add row", style = SettingsType.detail) }
                    if (draft.size > 1) {
                        IconButton(onClick = { removeRow(selected) }) {
                            ChromeSymbol(ChromeIcon.DELETE, Modifier.semantics { contentDescription = "Remove row" })
                        }
                    }
                }
                val fixedRow = draft.lastOrNull { it.buttons.isNotEmpty() } ?: draft.last()
                LazyColumn(
                    state = rowList,
                    contentPadding = PaddingValues(vertical = ToolbarVerticalPadding),
                    verticalArrangement = Arrangement.spacedBy(ToolbarRowGap),
                    modifier = Modifier.fillMaxWidth().heightIn(max = previewHeight)
                        .background(colors.surfaceContainer)
                        .reorderGestures(rowIds, rowDrag, handleOnly = true) { id, before ->
                            val row = latestDraft.first { it.id == id }
                            val order = (latestDraft - row).toMutableList()
                            val index = order.indexOfFirst { it.id == before }
                            order.add(if (index < 0) order.size else index, row)
                            encoded = ToolbarLayout.encode(order)
                        },
                ) {
                    itemsIndexed(rowDrag.displayOrder(rowIds), key = { _, id -> id }) { index, id ->
                        val row = draft.first { it.id == id }
                        val active = row.id == selectedRow
                        Row(
                            Modifier.fillMaxWidth().then(reorderItem(rowDrag, id))
                                .background(if (rowDrag.id == id) colors.surfaceContainerHigh else colors.surfaceContainer),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (rowIds.size > 1) {
                                ReorderHandle(
                                    id, if (active) colors.primary else colors.onSurfaceVariant,
                                    modifier = Modifier.semantics {
                                        contentDescription = "Reorder toolbar row ${index + 1}"
                                        customActions = buildList {
                                            if (index > 0) add(CustomAccessibilityAction("Move row up") {
                                                encoded = ToolbarLayout.encode(ToolbarLayout.move(draft, index, -1))
                                                true
                                            })
                                            if (index < rowIds.lastIndex) add(CustomAccessibilityAction("Move row down") {
                                                encoded = ToolbarLayout.encode(ToolbarLayout.move(draft, index, 1))
                                                true
                                            })
                                        }
                                    },
                                )
                            }
                            DisposableEffect(id) { onDispose { rowBounds.remove(id) } }
                            ToolbarPreviewRow(
                                items = row.buttons.mapNotNull(buttons::get),
                                rowIndex = index.takeIf { rowIds.size > 1 },
                                fixedControls = row == fixedRow,
                                selectedSlot = selectedSlot.takeIf { active },
                                highlightedSlot = dragged?.takeIf { hoverRow == row }?.let { targetIndex(row, it.id) },
                                dimmedButton = dragged?.id?.takeIf { dragged?.sourceRow == row.id },
                                onPositioned = { rowBounds[id] = it },
                                onSlotPositioned = { button, bounds -> slotBounds[id to button] = bounds },
                                onSlotDisposed = { slotBounds.remove(id to it) },
                                onSelect = { select(row, it) },
                                onMove = { slot, step -> updateRow(row, ToolbarLayout.move(row.buttons, slot, step), slot + step) },
                                onRemove = { updateRow(row, row.buttons - it) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = .55f))
                val choosingLabel = when {
                    dragged?.sourceRow != null -> "Drop here to remove"
                    full && selectedButton != null -> "Replace ${selectedButton.label}"
                    else -> "Add a key"
                }
                val heading = if (rowIds.size > 1 && dragged?.sourceRow == null) {
                    val number = rowIds.indexOf(selectedRow) + 1
                    "Row $number · $choosingLabel"
                } else choosingLabel
                ToolbarPaletteHeader(
                    heading, if (overPalette && dragged?.sourceRow != null) colors.error else colors.onSurface,
                    palette, sideBySide = wide,
                    onPalette = {
                        palette = it
                        paletteList.requestScrollToItem(0)
                    },
                )
                ToolbarButtonPalette(
                    available, paletteList, dragged?.id?.takeIf { dragged?.sourceRow == null },
                    selectedButton.takeIf { full },
                    onPositioned = { paletteBounds = it },
                    onButtonPositioned = { id, bounds -> availableBounds[id] = bounds },
                    onButtonDisposed = { availableBounds.remove(it) },
                    onChoose = { item ->
                        val result = if (full) ToolbarLayout.assign(selected.buttons, selectedSlot, item)
                        else selected.buttons + item
                        updateRow(selected, result, result.indexOf(item))
                    },
                    modifier = Modifier.weight(1f),
                )
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = .55f))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = if (compact) 4.dp else 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = {
                        encoded = ToolbarLayout.encode(ToolbarLayout.defaultRows)
                        select(ToolbarLayout.defaultRows.first(), 0)
                        rowList.requestScrollToItem(0)
                    }, enabled = draft.map { it.buttons } != ToolbarLayout.defaultRows.map { it.buttons }) {
                        Text("Reset defaults", style = SettingsType.detail)
                    }
                    Button(onClick = { onSave(draft); onClose() }) { Text("Save", style = SettingsType.row) }
                }
            }
            dragged?.let { drag ->
                buttons[drag.id]?.let { item ->
                    Box(
                        Modifier.size(44.dp).graphicsLayer {
                            translationX = pointer.x - origin.x - 22.dp.toPx()
                            translationY = pointer.y - origin.y - 22.dp.toPx()
                            shadowElevation = 6.dp.toPx()
                            shape = RoundedCornerShape(11.dp)
                            clip = true
                        }.zIndex(10f).background(colors.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) { ToolbarButtonFace(item, colors.onPrimaryContainer) }
                }
            }
        }
    }
}

@Composable private fun ToolbarPaletteHeader(
    heading: String,
    color: Color,
    palette: ToolbarPalette,
    sideBySide: Boolean,
    onPalette: (ToolbarPalette) -> Unit,
) {
    val label: @Composable (Modifier) -> Unit = { modifier ->
        Text(heading, modifier.padding(horizontal = 8.dp, vertical = 6.dp).semantics { heading() },
            style = SettingsType.row, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val filters: @Composable () -> Unit = {
        Row(Modifier.padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ToolbarPalette.entries.forEach { category ->
                FilterChip(
                    selected = palette == category, onClick = { onPalette(category) },
                    label = { Text(category.label, style = SettingsType.detail) },
                )
            }
        }
    }
    if (sideBySide) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            label(Modifier.weight(1f))
            filters()
        }
    } else {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            label(Modifier.fillMaxWidth())
            filters()
        }
    }
}

@Composable private fun ToolbarPreviewRow(
    items: List<ToolbarButton>,
    rowIndex: Int?,
    fixedControls: Boolean,
    selectedSlot: Int?,
    highlightedSlot: Int?,
    dimmedButton: String?,
    onPositioned: (Rect) -> Unit,
    onSlotPositioned: (String, Rect) -> Unit,
    onSlotDisposed: (String) -> Unit,
    onSelect: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val request = remember { BringIntoViewRequester() }
    val selected = selectedSlot?.let(items::getOrNull)
    LaunchedEffect(selected) { if (selected != null) request.bringIntoView() }
    Row(
        modifier.toolbarRow(),
        horizontalArrangement = Arrangement.spacedBy(ToolbarActionGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxHeight().onGloballyPositioned { onPositioned(it.boundsInRoot()) }
                .semantics { contentDescription = rowIndex?.let { "Toolbar row ${it + 1} drop area" } ?: "Your toolbar drop area" },
        ) {
            val plan = ToolbarRailLayout.plan(items, maxWidth.value, density.fontScale)
            val scroll = rememberScrollState()
            if (items.isEmpty()) {
                val outline = if (selectedSlot != null || highlightedSlot != null) colors.primary else colors.outline
                Box(
                    Modifier.fillMaxSize().clip(DockKeyShape).border(1.dp, outline, DockKeyShape)
                        .clickable(onClickLabel = "Select toolbar row") { onSelect(0) }
                        .semantics { this.selected = selectedSlot != null },
                    contentAlignment = Alignment.Center,
                ) { Text("Add a key below", style = SettingsType.detail, color = colors.onSurfaceVariant) }
            } else {
                Row(
                    Modifier.fillMaxSize().then(if (plan.scrollable) Modifier.horizontalScroll(scroll) else Modifier),
                    horizontalArrangement = Arrangement.spacedBy(plan.gapDp.dp),
                ) {
                    items.forEachIndexed { index, item ->
                        key(item.id) {
                            DisposableEffect(item.id) { onDispose { onSlotDisposed(item.id) } }
                            val active = index == (highlightedSlot ?: selectedSlot)
                            val palette = rememberDockKeyPalette(active = active, readable = true)
                            val width = if (plan.scrollable) {
                                Modifier.width(ToolbarRailLayout.scrollKeyWidthDp(item, density.fontScale).dp)
                            } else Modifier.weight(1f)
                            Box(
                                width.fillMaxHeight()
                                    .then(if (index == selectedSlot) Modifier.bringIntoViewRequester(request) else Modifier)
                                    .onGloballyPositioned { onSlotPositioned(item.id, it.boundsInRoot()) }
                                    .clip(DockKeyShape).background(palette.container).border(1.dp, palette.border, DockKeyShape)
                                    .graphicsLayer { alpha = if (dimmedButton == item.id) .3f else 1f }
                                    .clickable(role = Role.Tab) { onSelect(index) }
                                    .semantics {
                                        val row = rowIndex?.let { "Row ${it + 1}, " }.orEmpty()
                                        contentDescription = "${row}Toolbar slot ${index + 1}: ${item.label}"
                                        this.selected = index == selectedSlot
                                        customActions = buildList {
                                            if (index > 0) add(CustomAccessibilityAction("Move left") { onMove(index, -1); true })
                                            if (index < items.lastIndex) add(CustomAccessibilityAction("Move right") { onMove(index, 1); true })
                                            add(CustomAccessibilityAction("Remove from toolbar") { onRemove(item.id); true })
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                ToolbarButtonFace(item, palette.content)
                                if (item == ToolbarKey.CONTROL || item == ToolbarKey.ARROWS) DockKeyHintDot(false, palette.content)
                            }
                        }
                    }
                }
                if (plan.scrollable) ToolbarRailFades(scroll)
            }
        }
        if (fixedControls) {
            val fixed = colors.idleToolbarActionPalette()
            Box(
                Modifier.toolbarActionKey(fixed).clearAndSetSemantics { contentDescription = "Fn, fixed toolbar control" },
                contentAlignment = Alignment.Center,
            ) { DockKeyLabel("Fn", fixed.content) }
            Box(
                Modifier.toolbarActionKey(fixed).clearAndSetSemantics { contentDescription = "Keyboard, fixed toolbar control" },
                contentAlignment = Alignment.Center,
            ) { ChromeSymbol(ChromeIcon.KEYBOARD, Modifier.size(20.dp), fixed.content) }
        }
    }
}

@Composable private fun ToolbarButtonPalette(
    available: List<ToolbarButton>,
    state: LazyGridState,
    dragged: String?,
    replacing: ToolbarButton?,
    onPositioned: (Rect) -> Unit,
    onButtonPositioned: (String, Rect) -> Unit,
    onButtonDisposed: (String) -> Unit,
    onChoose: (String) -> Unit,
    modifier: Modifier,
) {
    val density = LocalDensity.current
    val minimumCellWidth = 86.dp * density.fontScale.coerceAtLeast(1f)
    val tileVerticalPadding = 4.dp
    val shape = RoundedCornerShape(9.dp)
    val colors = MaterialTheme.colorScheme
    val textMeasurer = rememberTextMeasurer()
    val keyStyle = LocalTextStyle.current.merge(DockKeyLabelStyle)
    val minimumCellHeight = remember(textMeasurer, density, keyStyle) {
        with(density) {
            val keyLine = textMeasurer.measure("Ag", style = keyStyle, maxLines = 1).size.height
            val detailLine = textMeasurer.measure("Ag", style = SettingsType.detail, maxLines = 1).size.height
            val keyHeight = maxOf(19.dp.roundToPx(), keyLine)
            maxOf(58.dp, (keyHeight + detailLine).toDp() + tileVerticalPadding * 2)
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minimumCellWidth), state = state,
        modifier = modifier.fillMaxWidth().onGloballyPositioned { onPositioned(it.boundsInRoot()) }
            .semantics { contentDescription = "Available toolbar buttons" },
        contentPadding = PaddingValues(8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(available, key = { it.id }) { item ->
            DisposableEffect(item.id) { onDispose { onButtonDisposed(item.id) } }
            Column(
                Modifier.heightIn(min = minimumCellHeight).onGloballyPositioned { onButtonPositioned(item.id, it.boundsInRoot()) }
                    .clip(shape).border(1.dp, colors.outline, shape)
                    .graphicsLayer { alpha = if (dragged == item.id) .3f else 1f }
                    .clickable(
                        role = Role.Button,
                        onClickLabel = replacing?.let { "Replace ${it.label} with ${item.label}" } ?: "Add ${item.label}",
                    ) { onChoose(item.id) }
                    .semantics { contentDescription = "Available button: ${item.label}" }
                    .padding(horizontal = 2.dp, vertical = tileVerticalPadding),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                val needsLabel = item.showsIcon || item.keyCap != item.label
                if (item is ToolbarKey) ToolbarButtonFace(item, if (item.showsIcon) colors.onSurfaceVariant else colors.onSurface)
                if (needsLabel || item !is ToolbarKey) {
                    Text(item.label, style = SettingsType.detail, color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable private fun ToolbarButtonFace(item: ToolbarButton, color: Color) {
    val icon = item.icon
    if (item.showsIcon && icon != null) ChromeSymbol(icon, Modifier.size(19.dp), color)
    else DockKeyLabel(item.keyCap, color)
}
