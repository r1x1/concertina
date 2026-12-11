package io.github.r1x1.concertina

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.unit.sp

private val RepeatToolbarKeys = setOf(
    ToolbarKey.BACKSPACE,
    ToolbarKey.DELETE,
    ToolbarKey.UP,
    ToolbarKey.DOWN,
    ToolbarKey.LEFT,
    ToolbarKey.RIGHT,
)

private data class FnSection(val title: String, val columns: Int, val keys: List<ToolbarKey>)

private val FnSections = listOf(
    FnSection("Navigation", 3, listOf(
        ToolbarKey.HOME, ToolbarKey.END, ToolbarKey.DELETE, ToolbarKey.PAGE_UP, ToolbarKey.PAGE_DOWN, ToolbarKey.INSERT,
    )),
    FnSection("Function keys", 4, ToolbarKey.entries.filter { it in ToolbarKey.F1..ToolbarKey.F12 }),
)

@Composable internal fun PaneInputRow(
    model: RexModel,
    client: RexConnection,
    state: AppState,
    controlled: Boolean,
    ready: Boolean,
    keyboard: Boolean,
    onKeyboard: () -> Unit,
    paste: () -> Boolean,
    onAttachFile: () -> Unit = {},
    onAttachImage: () -> Unit = {},
    onCopyViewport: () -> Unit = {},
    onKeyboardSettings: (KeyboardSettingsDestination) -> Unit,
) {
    val target = client.keyTarget()
    val keepSteady = state.connected || state.phase == "preview"
    val visualControlled = rememberSteadyFlag(controlled, keepSteady)
    val visualReady = rememberSteadyFlag(ready, keepSteady)
    val action = ToolbarEnterAction.resolve(
        model.separateSendAndNewline && !client.controlModifier && !client.altModifier && !client.shiftModifier,
        model.enterSubmits,
        state.programs[state.selectedBlock].takeUnless { state.selectedBlock in state.cachedPrograms },
    )
    KeyboardToolbarTheme(model.toolbarSystemColors) {
        val colors = MaterialTheme.colorScheme
        val catalog = model.toolbarButtons
        val rows = remember(model.toolbarRows, catalog) {
            model.toolbarRows.map { row -> row.id to row.buttons.mapNotNull(catalog::get) }
                .filter { (_, buttons) -> buttons.isNotEmpty() }
        }
        val topRows = rows.dropLast(1)
        BoxWithConstraints(Modifier.fillMaxWidth().background(colors.surfaceContainer)) {
            val fixedHeight = ToolbarRowHeight + ToolbarVerticalPadding * 2 + ToolbarRowGap
            val extraHeight = maxOf(ToolbarRowHeight, maxHeight * .45f - fixedHeight)
            Column(Modifier.padding(bottom = ToolbarVerticalPadding)) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.45f))
                Spacer(Modifier.height(ToolbarVerticalPadding))
                if (topRows.isNotEmpty()) {
                    Column(
                        Modifier.heightIn(max = extraHeight).verticalScroll(rememberScrollState(), reverseScrolling = true),
                        verticalArrangement = Arrangement.spacedBy(ToolbarRowGap),
                    ) {
                        topRows.forEach { (id, buttons) ->
                            key(id) {
                                Row(Modifier.toolbarRow()) {
                                    ShortcutKeyRail(
                                        buttons, model, client, target, controlled, ready, visualControlled, visualReady,
                                        keyboard, action, paste, onAttachFile, onAttachImage, onCopyViewport,
                                        Modifier.weight(1f).fillMaxHeight(),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(ToolbarRowGap))
                }
                Row(
                    Modifier.toolbarRow(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(ToolbarActionGap),
                ) {
                    val lastRow = rows.lastOrNull()
                    if (lastRow != null) {
                        key(lastRow.first) {
                            ShortcutKeyRail(
                                lastRow.second, model, client, target, controlled, ready, visualControlled, visualReady,
                                keyboard, action, paste, onAttachFile, onAttachImage, onCopyViewport,
                                Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    ExtraKeysButton(
                        controlled = controlled,
                        enterAction = action.takeUnless { rows.any { (_, buttons) -> ToolbarKey.ENTER in buttons } },
                        target = target,
                        hiddenKeys = model.hiddenFnKeys,
                        onToggleKey = model::toggleFnKey,
                        onKey = { client.keyForTarget(it, target) },
                        onEnter = { client.toolbarEnter(action, target) },
                        macros = model.fnMacros,
                        onMacro = { client.macroForTarget(it, target) },
                    )
                    TerminalKeyboardButton(
                        controlled = controlled,
                        enabled = ready,
                        keyboardVisible = keyboard,
                        readable = visualReady,
                        inputKey = target,
                        onSettings = onKeyboardSettings,
                        onClick = onKeyboard,
                    )
                }
            }
        }
    }
}

@Composable private fun ShortcutKeyRail(
    keys: List<ToolbarButton>,
    model: RexModel,
    client: RexConnection,
    target: String,
    controlled: Boolean,
    ready: Boolean,
    visualControlled: Boolean,
    visualReady: Boolean,
    keyboard: Boolean,
    enterAction: ToolbarEnterAction,
    paste: () -> Boolean,
    onAttachFile: () -> Unit,
    onAttachImage: () -> Unit,
    onCopyViewport: () -> Unit,
    modifier: Modifier,
) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier) {
        val plan = remember(keys, maxWidth, fontScale) {
            ToolbarRailLayout.plan(keys, maxWidth.value, fontScale)
        }
        val scroll = rememberScrollState()
        val rowModifier = if (plan.scrollable) {
            Modifier.fillMaxSize().horizontalScroll(scroll)
        } else {
            Modifier.fillMaxSize()
        }
        Row(
            rowModifier,
            horizontalArrangement = Arrangement.spacedBy(plan.gapDp.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (item in keys) {
                key(item.id) {
                    val itemModifier = if (plan.scrollable) {
                        Modifier.width(ToolbarRailLayout.scrollKeyWidthDp(item, fontScale).dp).fillMaxHeight()
                    } else {
                        Modifier.weight(1f).fillMaxHeight()
                    }
                    when (item) {
                        ToolbarKey.CONTROL -> ControlDockKey(
                            enabled = controlled,
                            active = client.controlModifier,
                            readable = visualReady,
                            modifier = itemModifier,
                            onToggle = client::toggleControl,
                            onShortcut = { client.controlShortcut(it, target) },
                            gesture = model.shortcutGesture,
                            shortcuts = model.controlItems,
                            inputKey = target,
                        )
                        ToolbarKey.SHIFT -> ShiftDockKey(
                            enabled = controlled,
                            active = client.shiftModifier,
                            modifier = itemModifier,
                            onToggle = client::toggleShift,
                            onPress = client::pressShift,
                            onRelease = client::releaseShift,
                            readable = visualControlled,
                            inputKey = target,
                        )
                        ToolbarKey.ALT -> DockKey(
                            label = item.keyCap,
                            enabled = controlled,
                            active = client.altModifier,
                            description = item.label,
                            modifier = itemModifier,
                            readable = visualControlled,
                            onClick = client::toggleAlt,
                        )
                        ToolbarKey.ARROWS -> ArrowJoystickDockKey(
                            enabled = controlled,
                            modifier = itemModifier,
                            onKey = { client.keyForTarget(it, target) },
                            readable = visualReady,
                            inputKey = target,
                            keyboardVisible = keyboard,
                            useJoystick = model.arrowJoystickEnabled,
                            onPrompt = client::scrollPrompt.takeIf { client.hasSemanticPrompts },
                        )
                        ToolbarKey.PASTE -> DockKey(
                            label = item.keyCap,
                            enabled = controlled,
                            description = item.label,
                            modifier = itemModifier,
                            icon = item.icon,
                            readable = visualControlled,
                            onClick = { paste() },
                        )
                        ToolbarKey.ATTACH_FILE -> DockKey(
                            label = item.keyCap,
                            enabled = controlled,
                            description = item.label,
                            modifier = itemModifier,
                            icon = item.icon,
                            readable = visualControlled,
                            onClick = onAttachFile,
                        )
                        ToolbarKey.ATTACH_IMAGE -> DockKey(
                            label = item.keyCap,
                            enabled = controlled,
                            description = item.label,
                            modifier = itemModifier,
                            icon = item.icon,
                            readable = visualControlled,
                            onClick = onAttachImage,
                        )
                        ToolbarKey.COPY_VIEWPORT -> DockKey(
                            label = item.keyCap,
                            enabled = ready || client.hasScreen,
                            description = item.label,
                            modifier = itemModifier,
                            icon = item.icon,
                            readable = visualReady || client.hasScreen,
                            onClick = onCopyViewport,
                        )
                        ToolbarKey.ENTER -> DockKey(
                            label = enterAction.label,
                            enabled = controlled,
                            description = enterAction.label,
                            modifier = itemModifier,
                            icon = enterAction.icon,
                            readable = visualControlled,
                            accented = enterAction == ToolbarEnterAction.SEND,
                            onClick = { client.toolbarEnter(enterAction, target) },
                        )
                        else -> DockKey(
                            label = item.keyCap,
                            enabled = controlled,
                            description = item.label,
                            modifier = itemModifier,
                            icon = item.icon.takeIf { item.showsIcon },
                            readable = visualControlled,
                            inputKey = target,
                            repeat = item in RepeatToolbarKeys,
                            onClick = {
                                when (item) {
                                    is ToolbarButton.Shortcut -> client.controlShortcut(item.shortcut.keys, target)
                                    is ToolbarButton.Macro -> client.macroForTarget(item.macro, target)
                                    is ToolbarKey -> {
                                        if (item.controlLetter.isNotBlank()) client.controlShortcut(item.controlLetter, target)
                                        else client.keyForTarget(item.terminal, target)
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
        if (plan.scrollable) ToolbarRailFades(scroll)
    }
}

@Composable internal fun BoxScope.ToolbarRailFades(scroll: ScrollState) {
    val surface = MaterialTheme.colorScheme.surfaceContainer
    val leftToRight = LocalLayoutDirection.current == LayoutDirection.Ltr
    val startFade = listOf(surface, Color.Transparent)
    val endFade = startFade.reversed()
    if (scroll.canScrollBackward) {
        Box(
            Modifier.align(Alignment.CenterStart).width(6.dp).fillMaxHeight()
                .background(Brush.horizontalGradient(if (leftToRight) startFade else endFade)),
        )
    }
    if (scroll.canScrollForward) {
        Box(
            Modifier.align(Alignment.CenterEnd).width(6.dp).fillMaxHeight()
                .background(Brush.horizontalGradient(if (leftToRight) endFade else startFade)),
        )
    }
}

private enum class ExtraKeysMenu { CLOSED, TAPPED, HELD, EDITING }

@Composable internal fun ExtraKeysButton(
    controlled: Boolean,
    enterAction: ToolbarEnterAction?,
    target: String,
    onKey: (String) -> Unit,
    onEnter: () -> Unit,
    hiddenKeys: Set<String>,
    onToggleKey: (ToolbarKey) -> Unit,
    macros: List<FnMacro>,
    onMacro: (FnMacro) -> Unit,
) {
    var menu by remember(target) { mutableStateOf(ExtraKeysMenu.CLOSED) }
    var highlighted by remember(target) { mutableStateOf<String?>(null) }
    val expanded = menu != ExtraKeysMenu.CLOSED
    var trigger by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var screenAnchor by remember { mutableStateOf(Rect.Zero) }
    val cells = remember { mutableMapOf<String, LayoutCoordinates>() }
    val haptics = LocalHapticFeedback.current
    val sendKey by rememberUpdatedState(onKey)
    val sendEnter by rememberUpdatedState(onEnter)
    val sendMacro by rememberUpdatedState(onMacro)
    val macroCells = remember(macros) { macros.filter { it.enabled }.associateBy { "macro:${it.id}" } }
    val heldMacros by rememberUpdatedState(macroCells)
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
                                    highlighted?.let { code ->
                                        val macro = heldMacros[code]
                                        when {
                                            macro != null -> sendMacro(macro)
                                            code == ToolbarKey.ENTER.terminal -> sendEnter()
                                            else -> sendKey(code)
                                        }
                                    }
                                    break
                                }
                            }
                        } finally {
                            menu = ExtraKeysMenu.CLOSED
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
            val editing = menu == ExtraKeysMenu.EDITING
            val showMacros = !editing && macroCells.isNotEmpty()
            val trayPalette = remember(colors) { fnMacroTrayPalette(colors) }
            ContextMenuPopup(
                onDismissRequest = { menu = ExtraKeysMenu.CLOSED },
                modifier = Modifier.width(276.dp).semantics { contentDescription = "Fn menu" },
                triggerBounds = screenAnchor,
                fitAvailableHeight = true,
                bottomTailColor = if (showMacros) trayPalette.tray else null,
            ) {
                DisposableEffect(cells) { onDispose { cells.clear() } }
                val sections = if (editing) FnSections else FnSections.map { section ->
                    section.copy(keys = section.keys.filter { it.id !in hiddenKeys })
                }.filter { it.keys.isNotEmpty() }
                Column(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val title = if (editing) "Choose visible keys" else sections.firstOrNull()?.title ?: "Fn menu"
                            Text(
                                title,
                                Modifier.weight(1f).semantics { heading() },
                                style = SettingsType.section,
                                color = colors.onSurfaceVariant,
                            )
                            Box(
                                Modifier.size(width = 44.dp, height = 32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(role = Role.Button) {
                                        menu = if (editing) ExtraKeysMenu.TAPPED else ExtraKeysMenu.EDITING
                                    }
                                    .semantics { contentDescription = if (editing) "Done editing Fn menu" else "Edit Fn menu" }
                                    .padding(end = 8.dp),
                                contentAlignment = Alignment.CenterEnd,
                            ) {
                                ChromeSymbol(
                                    if (editing) ChromeIcon.CHECK else ChromeIcon.EDIT,
                                    Modifier.size(16.dp),
                                    if (editing) colors.primary else colors.onSurfaceVariant,
                                )
                            }
                        }
                        for ((index, section) in sections.withIndex()) {
                            if (editing || index > 0) {
                                Text(
                                    section.title,
                                    Modifier.semantics { heading() },
                                    style = SettingsType.section,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            for (row in section.keys.chunked(section.columns)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    for (item in row) {
                                        ExtraKeyCap(
                                            label = item.keyCap,
                                            description = item.label,
                                            enabled = controlled || editing,
                                            highlighted = highlighted == item.terminal,
                                            visibleInMenu = if (editing) item.id !in hiddenKeys else null,
                                            modifier = Modifier.weight(1f).onGloballyPositioned { cells[item.terminal] = it },
                                            onClick = { if (editing) onToggleKey(item) else onKey(item.terminal) },
                                        )
                                    }
                                    repeat(section.columns - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                        if (enterAction != null && !editing) {
                            HorizontalDivider(color = colors.outline.copy(alpha = 0.35f))
                            val current = highlighted == ToolbarKey.ENTER.terminal
                            Box(Modifier.onGloballyPositioned { cells[ToolbarKey.ENTER.terminal] = it }
                                .background(if (current) colors.primaryContainer else Color.Transparent)
                                .semantics(mergeDescendants = true) { selected = current }) {
                                MenuAction(enterAction.label, enterAction.icon, enabled = controlled) {
                                    menu = ExtraKeysMenu.CLOSED
                                    onEnter()
                                }
                            }
                        }
                    }
                    if (showMacros) {
                        FnMacroTray(
                            macros = macroCells,
                            controlled = controlled,
                            highlighted = highlighted,
                            palette = trayPalette,
                            onCellPositioned = { code, coords -> cells[code] = coords },
                            onCellDisposed = { code -> cells.remove(code) },
                            onMacro = { macro ->
                                menu = ExtraKeysMenu.CLOSED
                                onMacro(macro)
                            },
                        )
                    }
                }
            }
        }
    }
}

private data class FnMacroTrayPalette(
    val tray: Color,
    val seam: Color,
    val button: Color,
    val buttonBorder: Color,
)

private fun fnMacroTrayPalette(colors: ColorScheme): FnMacroTrayPalette {
    val dark = colors.surfaceContainerHigh.luminance() < 0.5f
    return if (dark) {
        FnMacroTrayPalette(
            tray = lerp(colors.surfaceContainerHigh, colors.surfaceContainerLowest, 0.38f),
            seam = colors.outlineVariant.copy(alpha = 0.72f),
            button = colors.surfaceContainerHigh,
            buttonBorder = colors.outlineVariant.copy(alpha = 0.88f),
        )
    } else {
        FnMacroTrayPalette(
            tray = lerp(colors.surfaceContainerHigh, colors.outlineVariant, 0.28f),
            seam = colors.outlineVariant.copy(alpha = 0.8f),
            button = colors.surfaceContainer,
            buttonBorder = colors.outlineVariant.copy(alpha = 0.9f),
        )
    }
}

@Composable private fun FnMacroTray(
    macros: Map<String, FnMacro>,
    controlled: Boolean,
    highlighted: String?,
    palette: FnMacroTrayPalette,
    onCellPositioned: (String, LayoutCoordinates) -> Unit,
    onCellDisposed: (String) -> Unit,
    onMacro: (FnMacro) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val previewMacro = highlighted?.let { macros[it] }
    HorizontalDivider(thickness = 1.dp, color = palette.seam)
    Column(
        Modifier
            .fillMaxWidth()
            .background(palette.tray)
            .padding(start = 8.dp, end = 8.dp, top = 7.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "Macros",
                Modifier.semantics { heading() },
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurfaceVariant,
            )
            if (previewMacro != null) {
                Text(
                    previewMacro.sequence,
                    Modifier.weight(1f).clearAndSetSemantics { },
                    fontFamily = MonoUi,
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                    color = colors.onSurfaceVariant.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                )
            }
        }
        FlowRow(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 148.dp)
                .verticalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            for ((code, macro) in macros) {
                key(code) {
                    DisposableEffect(code) { onDispose { onCellDisposed(code) } }
                    FnMacroButton(
                        label = macro.label,
                        enabled = controlled,
                        highlighted = highlighted == code,
                        palette = palette,
                        modifier = Modifier.onGloballyPositioned { onCellPositioned(code, it) },
                        onClick = { onMacro(macro) },
                    )
                }
            }
        }
    }
}

@Composable private fun FnMacroButton(
    label: String,
    enabled: Boolean,
    highlighted: Boolean,
    palette: FnMacroTrayPalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(6.dp)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val active = highlighted || pressed
    val fill = when {
        active -> colors.primary
        enabled -> palette.button
        else -> palette.button.copy(alpha = 0.45f)
    }
    val borderColor = when {
        active -> colors.primary
        enabled -> palette.buttonBorder
        else -> palette.buttonBorder.copy(alpha = 0.35f)
    }
    val textColor = when {
        active -> colors.onPrimary
        enabled -> colors.onSurface.copy(alpha = 0.94f)
        else -> colors.onSurface.copy(alpha = 0.36f)
    }
    Box(
        modifier
            .widthIn(min = 40.dp)
            .heightIn(min = 32.dp)
            .clip(shape)
            .background(fill)
            .border(1.dp, borderColor, shape)
            .clickable(
                interactionSource = interaction,
                indication = ripple(),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics(mergeDescendants = true) { selected = highlighted }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable private fun ExtraKeyCap(
    label: String,
    enabled: Boolean,
    highlighted: Boolean,
    visibleInMenu: Boolean?,
    modifier: Modifier = Modifier,
    description: String = label,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(9.dp)
    val active = highlighted || visibleInMenu == true
    val action = if (visibleInMenu == null) {
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { selected = highlighted }
    } else {
        Modifier.toggleable(value = visibleInMenu, role = Role.Checkbox) { onClick() }
    }
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (active) colors.primary else colors.surfaceVariant.copy(alpha = if (enabled) 0.9f else 0.45f))
            .border(1.dp, colors.outline.copy(alpha = if (enabled) 0.48f else 0.25f), shape)
            .then(action).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (visibleInMenu == true) {
            ChromeSymbol(ChromeIcon.CHECK, Modifier.align(Alignment.TopEnd).padding(4.dp).size(12.dp), colors.onPrimary)
        }
        Text(
            label,
            Modifier.clearAndSetSemantics { },
            fontFamily = MonoUi,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            color = if (active) colors.onPrimary else colors.onSurface.copy(alpha = if (enabled) 0.94f else 0.36f),
            maxLines = 1,
        )
    }
}
