package io.github.r1x1.concertina

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

internal val RepeatToolbarKeys = setOf(
    ToolbarKey.BACKSPACE,
    ToolbarKey.DELETE,
    ToolbarKey.UP,
    ToolbarKey.DOWN,
    ToolbarKey.LEFT,
    ToolbarKey.RIGHT,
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
    restoring: Boolean = false,
    onAttachFile: () -> Unit = {},
    onAttachImage: () -> Unit = {},
    onCopyViewport: () -> Unit = {},
    onWrite: () -> Unit = {},
    hasDraft: Boolean = false,
    onKeyboardSettings: (KeyboardSettingsDestination) -> Unit,
) {
    val target = client.keyTarget()
    val keepSteady = state.connected || state.phase == "preview"
    val visualControlled = rememberSteadyFlag(controlled || restoring, keepSteady)
    val visualReady = rememberSteadyFlag(ready || restoring, keepSteady)
    fun enterAction(current: AppState) = ToolbarEnterAction.resolve(
        model.separateSendAndNewline && !client.controlModifier && !client.altModifier && !client.shiftModifier,
        model.enterSubmits,
        current.programs[current.selectedBlock].takeUnless { current.selectedBlock in current.cachedPrograms },
        model.toolbarRows,
        model.fnMenu,
    )
    val action = enterAction(state)
    // A local function reference compares equal across different captured targets.
    // Use a lambda so remembered clicks refresh when the pane or Enter action changes.
    val activate: (ToolbarButton) -> Unit = activate@{ item ->
        if (target != client.keyTarget()) return@activate
        when (item) {
            ToolbarKey.CONTROL -> client.toggleControl()
            ToolbarKey.SHIFT -> client.toggleShift()
            ToolbarKey.ALT -> client.toggleAlt()
            ToolbarKey.WRITE -> onWrite()
            ToolbarKey.KEYBOARD -> onKeyboard()
            ToolbarKey.PASTE -> paste()
            ToolbarKey.ATTACH_FILE -> onAttachFile()
            ToolbarKey.ATTACH_IMAGE -> onAttachImage()
            ToolbarKey.COPY_VIEWPORT -> onCopyViewport()
            ToolbarKey.ENTER -> {
                // The foreground program or layout may have changed since the key was drawn.
                if (action == enterAction(client.state.value)) client.toolbarEnter(action, target)
            }
            ToolbarKey.NEWLINE -> client.toolbarEnter(ToolbarEnterAction.NEWLINE, target)
            ToolbarKey.ARROWS, ToolbarKey.FN -> Unit // These open their own popups.
            is ToolbarButton.Shortcut -> client.controlShortcut(item.shortcut.keys, target)
            is ToolbarButton.Macro -> client.macroForTarget(item.macro, target)
            is ToolbarKey -> {
                if (item.controlLetter.isNotBlank()) client.controlShortcut(item.controlLetter, target)
                else if (item.symbol != null) client.type(item.symbol)
                else client.keyForTarget(item.terminal, target)
            }
        }
    }
    KeyboardToolbarTheme(model.toolbarSystemColors) {
        val colors = MaterialTheme.colorScheme
        val catalog = if (!state.serverInfo.paneHostsKnown || state.activeBlock?.details?.shell == false)
            model.toolbarButtons.filterValues { it != ToolbarKey.ATTACH_FILE && it != ToolbarKey.ATTACH_IMAGE }
        else model.toolbarButtons
        val rows = remember(model.toolbarRows, catalog) {
            model.toolbarRows.map { row -> row.id to row.buttons.mapNotNull(catalog::get) }
                .filter { (_, buttons) -> buttons.isNotEmpty() }
        }
        if (rows.isEmpty()) return@KeyboardToolbarTheme
        val rail: @Composable (List<ToolbarButton>) -> Unit = { buttons ->
            ToolbarRail(buttons, Modifier.toolbarRow()) { _, item, itemModifier ->
                when (item) {
                    ToolbarKey.CONTROL -> ControlDockKey(
                        enabled = controlled,
                        active = client.controlModifier,
                        readable = visualReady,
                        modifier = itemModifier,
                        onToggle = client::toggleControl,
                        onPress = client::pressCtrl,
                        onRelease = client::releaseCtrl,
                        used = client.controlUsed,
                        onShortcut = { client.controlShortcut(it, target) },
                        gesture = model.shortcutGesture,
                        shortcuts = model.controlItems,
                        inputKey = target,
                    )
                    ToolbarKey.SHIFT -> ModifierDockKey(
                        key = ToolbarKey.SHIFT,
                        enabled = controlled,
                        active = client.shiftModifier,
                        modifier = itemModifier,
                        onToggle = client::toggleShift,
                        onPress = client::pressShift,
                        onRelease = client::releaseShift,
                        readable = visualControlled,
                        inputKey = target,
                    )
                    ToolbarKey.ALT -> ModifierDockKey(
                        key = ToolbarKey.ALT,
                        enabled = controlled,
                        active = client.altModifier,
                        modifier = itemModifier,
                        readable = visualControlled,
                        inputKey = target,
                        onToggle = client::toggleAlt,
                        onPress = client::pressAlt,
                        onRelease = client::releaseAlt,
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
                    ToolbarKey.WRITE -> DockKey(
                        label = item.keyCap,
                        enabled = controlled,
                        description = if (hasDraft) "Continue prompt" else "Write a prompt",
                        modifier = itemModifier,
                        icon = item.icon,
                        readable = visualControlled,
                        accented = hasDraft,
                        inputKey = target,
                        onClick = { activate(item) },
                    )
                    ToolbarKey.FN -> ExtraKeysButton(
                        controlled = controlled,
                        target = target,
                        sections = model.fnMenu,
                        catalog = catalog,
                        enterAction = action,
                        canCopy = ready || client.hasScreen,
                        isActive = {
                            when (it) {
                                ToolbarKey.CONTROL -> client.controlModifier
                                ToolbarKey.SHIFT -> client.shiftModifier
                                ToolbarKey.ALT -> client.altModifier
                                else -> false
                            }
                        },
                        onActivate = activate,
                        onPrompt = client::scrollPrompt.takeIf { client.hasSemanticPrompts },
                        modifier = itemModifier,
                    )
                    ToolbarKey.KEYBOARD -> TerminalKeyboardButton(
                        controlled = controlled,
                        enabled = ready,
                        keyboardVisible = keyboard,
                        readable = visualReady,
                        inputKey = target,
                        modifier = itemModifier,
                        onSettings = onKeyboardSettings,
                        onClick = onKeyboard,
                    )
                    ToolbarKey.COPY_VIEWPORT -> DockKey(
                        label = item.keyCap,
                        enabled = ready || client.hasScreen,
                        description = item.label,
                        modifier = itemModifier,
                        icon = item.icon,
                        readable = visualReady || client.hasScreen,
                        onClick = { activate(item) },
                    )
                    ToolbarKey.ENTER -> DockKey(
                        label = action.label,
                        enabled = controlled,
                        description = action.label,
                        modifier = itemModifier,
                        icon = action.icon,
                        readable = visualControlled,
                        accented = action == ToolbarEnterAction.SEND,
                        onClick = { activate(item) },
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
                        onClick = { activate(item) },
                    )
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().background(colors.surfaceContainer)) {
            val lastRowHeight = ToolbarRowHeight + ToolbarVerticalPadding * 2 + ToolbarRowGap
            val extraHeight = maxOf(ToolbarRowHeight, maxHeight * .45f - lastRowHeight)
            Column(Modifier.padding(bottom = ToolbarVerticalPadding)) {
                HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.45f))
                Spacer(Modifier.height(ToolbarVerticalPadding))
                if (rows.size > 1) {
                    Column(
                        Modifier.heightIn(max = extraHeight).verticalScroll(rememberScrollState(), reverseScrolling = true),
                        verticalArrangement = Arrangement.spacedBy(ToolbarRowGap),
                    ) {
                        rows.dropLast(1).forEach { (id, buttons) -> key(id) { rail(buttons) } }
                    }
                    Spacer(Modifier.height(ToolbarRowGap))
                }
                rows.last().let { (id, buttons) -> key(id) { rail(buttons) } }
            }
        }
    }
}

/** One toolbar row, shared by the terminal and the toolbar editor. */
@Composable internal fun ToolbarRail(
    keys: List<ToolbarButton>,
    modifier: Modifier,
    button: @Composable (index: Int, item: ToolbarButton, modifier: Modifier) -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier) {
        val plan = remember(keys, maxWidth, fontScale) { ToolbarRailLayout.plan(keys, maxWidth.value, fontScale) }
        val gap = Arrangement.spacedBy(plan.gapDp.dp)
        @Composable fun Keys(range: IntRange, keyModifier: (ToolbarButton) -> Modifier) {
            for (index in range) {
                val item = keys[index]
                key(item.id) { button(index, item, keyModifier(item).fillMaxHeight()) }
            }
        }
        Row(Modifier.fillMaxSize(), horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
            if (plan.scrollable) {
                val fixedWidth = { item: ToolbarButton -> Modifier.width(ToolbarRailLayout.scrollKeyWidthDp(item, fontScale).dp) }
                val firstPinned = keys.size - plan.pinned
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    val scroll = rememberScrollState()
                    Row(Modifier.fillMaxSize().horizontalScroll(scroll), horizontalArrangement = gap,
                        verticalAlignment = Alignment.CenterVertically) { Keys(0 until firstPinned, fixedWidth) }
                    RailFades(scroll)
                }
                Keys(firstPinned until keys.size, fixedWidth)
            } else Keys(keys.indices) { Modifier.weight(1f) }
        }
    }
}

@Composable internal fun BoxScope.RailFades(scroll: ScrollState, surface: Color = MaterialTheme.colorScheme.surfaceContainer, width: Dp = 6.dp) {
    val leftToRight = LocalLayoutDirection.current == LayoutDirection.Ltr
    val startFade = listOf(surface, Color.Transparent)
    val endFade = startFade.reversed()
    if (scroll.canScrollBackward) {
        Box(
            Modifier.matchParentSize().wrapContentWidth(Alignment.Start).width(width)
                .background(Brush.horizontalGradient(if (leftToRight) startFade else endFade)),
        )
    }
    if (scroll.canScrollForward) {
        Box(
            Modifier.matchParentSize().wrapContentWidth(Alignment.End).width(width)
                .background(Brush.horizontalGradient(if (leftToRight) endFade else startFade)),
        )
    }
}
