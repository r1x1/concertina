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
            ToolbarKey.PASTE -> paste()
            ToolbarKey.ATTACH_FILE -> onAttachFile()
            ToolbarKey.ATTACH_IMAGE -> onAttachImage()
            ToolbarKey.COPY_VIEWPORT -> onCopyViewport()
            ToolbarKey.ENTER -> {
                // The foreground program or layout may have changed since the key was drawn.
                if (action == enterAction(client.state.value)) client.toolbarEnter(action, target)
            }
            ToolbarKey.NEWLINE -> client.toolbarEnter(ToolbarEnterAction.NEWLINE, target)
            ToolbarKey.ARROWS -> Unit // Each surface opens its own directional pad.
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
        val topRows = rows.dropLast(1)
        // Agents always get this key. Placing it in the toolbar or Fn menu replaces the fixed one.
        val showWrite = state.programs[state.selectedBlock]?.takesPrompts == true &&
            model.toolbarRows.none { ToolbarKey.WRITE.id in it.buttons } && model.fnMenu.none { ToolbarKey.WRITE.id in it.buttons }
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
                                        keyboard, action, activate,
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
                                keyboard, action, activate,
                                Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (showWrite) DockKey(
                        label = ToolbarKey.WRITE.label,
                        enabled = controlled,
                        description = if (hasDraft) "Continue writing" else "Write a prompt",
                        modifier = Modifier.width(48.dp).fillMaxHeight(),
                        icon = ToolbarKey.WRITE.icon,
                        readable = visualControlled,
                        accented = hasDraft,
                        inputKey = target,
                        onClick = { activate(ToolbarKey.WRITE) },
                    )
                    ExtraKeysButton(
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
    onActivate: (ToolbarButton) -> Unit,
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
                        ToolbarKey.COPY_VIEWPORT -> DockKey(
                            label = item.keyCap,
                            enabled = ready || client.hasScreen,
                            description = item.label,
                            modifier = itemModifier,
                            icon = item.icon,
                            readable = visualReady || client.hasScreen,
                            onClick = { onActivate(item) },
                        )
                        ToolbarKey.ENTER -> DockKey(
                            label = enterAction.label,
                            enabled = controlled,
                            description = enterAction.label,
                            modifier = itemModifier,
                            icon = enterAction.icon,
                            readable = visualControlled,
                            accented = enterAction == ToolbarEnterAction.SEND,
                            onClick = { onActivate(item) },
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
                            onClick = { onActivate(item) },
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
