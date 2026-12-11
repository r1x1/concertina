package io.github.r1x1.concertina

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties

private val RepeatToolbarKeys = setOf(
    ToolbarKey.BACKSPACE,
    ToolbarKey.DELETE,
    ToolbarKey.UP,
    ToolbarKey.DOWN,
    ToolbarKey.LEFT,
    ToolbarKey.RIGHT,
)

private val ExtraNavigationRows = listOf(
    listOf(ToolbarKey.HOME, ToolbarKey.END, ToolbarKey.DELETE),
    listOf(ToolbarKey.PAGE_UP, ToolbarKey.PAGE_DOWN, ToolbarKey.INSERT),
)

private val ExtraFunctionRows = (1..12).map { "F$it" to "f$it" }.chunked(4)

@Composable internal fun PaneInputRow(
    model: RexModel,
    client: RexConnection,
    state: AppState,
    controlled: Boolean,
    ready: Boolean,
    keyboard: Boolean,
    onKeyboard: () -> Unit,
    paste: () -> Boolean,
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
        Column(Modifier.fillMaxWidth().background(colors.surfaceContainer)) {
            HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.45f))
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(PaneToolbarHeight)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (model.toolbarKeys.isNotEmpty()) {
                    ShortcutKeyRail(
                        keys = model.toolbarKeys,
                        target = target,
                        controlled = controlled,
                        visualControlled = visualControlled,
                        visualReady = visualReady,
                        keyboard = keyboard,
                        enterAction = action,
                        controlActive = client.controlModifier,
                        altActive = client.altModifier,
                        shiftActive = client.shiftModifier,
                        shortcutGesture = model.shortcutGesture,
                        controlItems = model.controlItems,
                        arrowJoystickEnabled = model.arrowJoystickEnabled,
                        onToggleControl = client::toggleControl,
                        onControlShortcut = { client.controlShortcut(it, target) },
                        onToggleShift = client::toggleShift,
                        onPressShift = client::pressShift,
                        onReleaseShift = client::releaseShift,
                        onToggleAlt = client::toggleAlt,
                        onArrowKey = { client.keyForTarget(it, target) },
                        onPrompt = client::scrollPrompt.takeIf { client.hasSemanticPrompts },
                        onPaste = { paste() },
                        onEnter = { client.toolbarEnter(action, target) },
                        onKey = { item ->
                            if (item.controlLetter.isNotBlank()) client.controlShortcut(item.controlLetter, target)
                            else client.keyForTarget(item.terminal, target)
                        },
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                ExtraKeysButton(
                    controlled = controlled,
                    enterAction = action.takeUnless { ToolbarKey.ENTER in model.toolbarKeys },
                    target = target,
                    onKey = { client.keyForTarget(it, target) },
                    onEnter = { client.toolbarEnter(action, target) },
                )
                TerminalKeyboardButton(
                    controlled = controlled,
                    enabled = ready,
                    keyboardVisible = keyboard,
                    readable = visualReady,
                    inputKey = target,
                    onPaste = { paste() },
                    onClick = onKeyboard,
                )
            }
        }
    }
}

@Composable private fun ShortcutKeyRail(
    keys: List<ToolbarKey>,
    target: String,
    controlled: Boolean,
    visualControlled: Boolean,
    visualReady: Boolean,
    keyboard: Boolean,
    enterAction: ToolbarEnterAction,
    controlActive: Boolean,
    altActive: Boolean,
    shiftActive: Boolean,
    shortcutGesture: ControlShortcutGesture,
    controlItems: List<ControlShortcut>,
    arrowJoystickEnabled: Boolean,
    onToggleControl: () -> Unit,
    onControlShortcut: (String) -> Unit,
    onToggleShift: () -> Unit,
    onPressShift: () -> Unit,
    onReleaseShift: (Boolean) -> Unit,
    onToggleAlt: () -> Unit,
    onArrowKey: (String) -> Unit,
    onPrompt: ((Int) -> Unit)?,
    onPaste: () -> Unit,
    onEnter: () -> Unit,
    onKey: (ToolbarKey) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val fontScale = LocalDensity.current.fontScale
    val leftToRight = LocalLayoutDirection.current == LayoutDirection.Ltr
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
                            active = controlActive,
                            readable = visualReady,
                            modifier = itemModifier,
                            onToggle = onToggleControl,
                            onShortcut = onControlShortcut,
                            gesture = shortcutGesture,
                            shortcuts = controlItems,
                            inputKey = target,
                        )
                        ToolbarKey.SHIFT -> ShiftDockKey(
                            enabled = controlled,
                            active = shiftActive,
                            modifier = itemModifier,
                            onToggle = onToggleShift,
                            onPress = onPressShift,
                            onRelease = onReleaseShift,
                            readable = visualControlled,
                            inputKey = target,
                        )
                        ToolbarKey.ALT -> DockKey(
                            label = item.keyCap,
                            enabled = controlled,
                            active = altActive,
                            description = item.label,
                            modifier = itemModifier,
                            readable = visualControlled,
                            onClick = onToggleAlt,
                        )
                        ToolbarKey.ARROWS -> ArrowJoystickDockKey(
                            enabled = controlled,
                            modifier = itemModifier,
                            onKey = onArrowKey,
                            readable = visualReady,
                            inputKey = target,
                            keyboardVisible = keyboard,
                            useJoystick = arrowJoystickEnabled,
                            onPrompt = onPrompt,
                        )
                        ToolbarKey.PASTE -> DockKey(
                            label = item.keyCap,
                            enabled = controlled,
                            description = item.label,
                            modifier = itemModifier,
                            icon = item.icon,
                            readable = visualControlled,
                            onClick = onPaste,
                        )
                        ToolbarKey.ENTER -> DockKey(
                            label = enterAction.label,
                            enabled = controlled,
                            description = enterAction.label,
                            modifier = itemModifier,
                            icon = enterAction.icon,
                            readable = visualControlled,
                            accented = enterAction == ToolbarEnterAction.SEND,
                            onClick = onEnter,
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
                            onClick = { onKey(item) },
                        )
                    }
                }
            }
        }
        if (plan.scrollable && scroll.canScrollBackward) {
            val fade = listOf(colors.surfaceContainer, Color.Transparent)
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .width(6.dp)
                    .fillMaxHeight()
                    .background(Brush.horizontalGradient(if (leftToRight) fade else fade.reversed())),
            )
        }
        if (plan.scrollable && scroll.canScrollForward) {
            val fade = listOf(Color.Transparent, colors.surfaceContainer)
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(6.dp)
                    .fillMaxHeight()
                    .background(Brush.horizontalGradient(if (leftToRight) fade else fade.reversed())),
            )
        }
    }
}

private enum class ExtraKeysMenu { CLOSED, TAPPED, HELD }

@Composable internal fun ExtraKeysButton(
    controlled: Boolean,
    enterAction: ToolbarEnterAction?,
    target: String,
    onKey: (String) -> Unit,
    onEnter: () -> Unit,
) {
    var menu by remember(target) { mutableStateOf(ExtraKeysMenu.CLOSED) }
    var highlighted by remember(target) { mutableStateOf<String?>(null) }
    val expanded = menu != ExtraKeysMenu.CLOSED
    var trigger by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val cells = remember { mutableMapOf<String, LayoutCoordinates>() }
    val haptics = LocalHapticFeedback.current
    val sendKey by rememberUpdatedState(onKey)
    val sendEnter by rememberUpdatedState(onEnter)
    val colors = MaterialTheme.colorScheme
    val activePalette = rememberDockKeyPalette(active = expanded, readable = true)
    val keyPalette = if (expanded) activePalette else colors.idleToolbarActionPalette()
    Box {
        Box(
            Modifier
                .toolbarActionKey(keyPalette)
                .onGloballyPositioned { trigger = it }
                .pointerInput(target, controlled, enterAction) {
                    if (!controlled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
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
                                        if (code == ToolbarKey.ENTER.terminal) sendEnter() else sendKey(code)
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
                .clickable(role = Role.Button) { menu = ExtraKeysMenu.TAPPED }
                .semantics {
                    contentDescription = "More terminal keys"
                    selected = expanded
                },
            contentAlignment = Alignment.Center,
        ) {
            DockKeyLabel("Fn", keyPalette.content, emphasized = expanded)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { menu = ExtraKeysMenu.CLOSED },
            properties = PopupProperties(focusable = menu == ExtraKeysMenu.TAPPED),
            shape = RoundedCornerShape(16.dp),
            containerColor = colors.surfaceContainerHigh,
            border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.58f)),
        ) {
            DisposableEffect(cells) { onDispose { cells.clear() } }
            Column(
                Modifier
                    .width(276.dp)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    "Navigation",
                    Modifier.padding(start = 2.dp, bottom = 1.dp).semantics { heading() },
                    style = SettingsType.section,
                    color = colors.onSurfaceVariant,
                )
                for (row in ExtraNavigationRows) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        for (item in row) {
                            ExtraKeyCap(
                                label = item.keyCap,
                                description = item.label,
                                enabled = controlled,
                                highlighted = highlighted == item.terminal,
                                modifier = Modifier.weight(1f).onGloballyPositioned { cells[item.terminal] = it },
                                onClick = { onKey(item.terminal) },
                            )
                        }
                    }
                }
                Text(
                    "Function keys",
                    Modifier.padding(start = 2.dp, top = 5.dp, bottom = 1.dp).semantics { heading() },
                    style = SettingsType.section,
                    color = colors.onSurfaceVariant,
                )
                for (row in ExtraFunctionRows) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        for ((label, code) in row) {
                            ExtraKeyCap(
                                label = label,
                                enabled = controlled,
                                highlighted = highlighted == code,
                                modifier = Modifier.weight(1f).onGloballyPositioned { cells[code] = it },
                                onClick = { onKey(code) },
                            )
                        }
                    }
                }
            }
            if (enterAction != null) {
                HorizontalDivider(
                    Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    color = colors.outline.copy(alpha = 0.35f),
                )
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
    }
}

@Composable private fun ExtraKeyCap(
    label: String,
    enabled: Boolean,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    description: String = label,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (highlighted) colors.primary else colors.surfaceVariant.copy(alpha = if (enabled) 0.9f else 0.45f))
            .border(1.dp, colors.outline.copy(alpha = if (enabled) 0.48f else 0.25f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description; selected = highlighted },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            Modifier.clearAndSetSemantics { },
            fontFamily = MonoUi,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            color = if (highlighted) colors.onPrimary else colors.onSurface.copy(alpha = if (enabled) 0.94f else 0.36f),
            maxLines = 1,
        )
    }
}
