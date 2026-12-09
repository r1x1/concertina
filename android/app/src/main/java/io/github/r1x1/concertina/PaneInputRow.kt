package io.github.r1x1.concertina

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val RepeatToolbarKeys = setOf(
    ToolbarKey.BACKSPACE,
    ToolbarKey.DELETE,
    ToolbarKey.UP,
    ToolbarKey.DOWN,
    ToolbarKey.LEFT,
    ToolbarKey.RIGHT,
)

private val ExtraNavigationRows = listOf(
    listOf("Home" to "home", "End" to "end", "Del" to "delete"),
    listOf("PgUp" to "pageup", "PgDn" to "pagedown", "Ins" to "insert"),
)

private val ExtraFunctionRows = (1..12).map { "F$it" to "f$it" }.chunked(4)

@Composable internal fun PaneInputRow(
    model: RexModel,
    client: RexConnection,
    state: AppState,
    @Suppress("UNUSED_PARAMETER") title: String,
    controlled: Boolean,
    ready: Boolean,
    keyboard: Boolean,
    @Suppress("UNUSED_PARAMETER") onBrowser: () -> Unit,
    onKeyboard: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onMenu: () -> Unit,
    paste: () -> Boolean,
    onCustomizeToolbar: (() -> Unit)? = null,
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
                    .padding(horizontal = 7.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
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
                    Box(
                        Modifier
                            .width(1.dp)
                            .height(22.dp)
                            .background(colors.outline.copy(alpha = 0.42f)),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                ExtraKeysButton(
                    controlled = controlled,
                    action = action,
                    target = target,
                    onKey = { client.keyForTarget(it, target) },
                    onEnter = { client.toolbarEnter(action, target) },
                    onCustomize = onCustomizeToolbar,
                )
                TerminalKeyboardButton(
                    controlled = controlled,
                    enabled = ready,
                    keyboardVisible = keyboard,
                    readable = visualReady,
                    visualControlled = visualControlled,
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
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .width(14.dp)
                    .fillMaxHeight()
                    .background(Brush.horizontalGradient(listOf(colors.surfaceContainer, Color.Transparent))),
            )
        }
        if (plan.scrollable && scroll.canScrollForward) {
            Box(
                Modifier
                    .align(Alignment.CenterEnd)
                    .width(14.dp)
                    .fillMaxHeight()
                    .background(Brush.horizontalGradient(listOf(Color.Transparent, colors.surfaceContainer))),
            )
        }
    }
}

@Composable private fun ExtraKeysButton(
    controlled: Boolean,
    action: ToolbarEnterAction,
    target: String,
    onKey: (String) -> Unit,
    onEnter: () -> Unit,
    onCustomize: (() -> Unit)?,
) {
    var expanded by remember(target) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val keyPalette = rememberDockKeyPalette(active = expanded, readable = true)
    Box {
        Box(
            Modifier
                .width(38.dp)
                .fillMaxHeight()
                .clip(DockKeyShape)
                .background(if (expanded) keyPalette.container else colors.surfaceContainerHigh.copy(alpha = 0.72f))
                .border(1.dp, if (expanded) keyPalette.border else colors.outline.copy(alpha = 0.48f), DockKeyShape)
                .clickable(role = Role.Button) { expanded = true }
                .semantics {
                    contentDescription = "More terminal keys"
                    selected = expanded
                },
            contentAlignment = Alignment.Center,
        ) {
            DockKeyLabel("Fn", if (expanded) keyPalette.content else colors.onSurfaceVariant, emphasized = expanded)
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(16.dp),
            containerColor = colors.surfaceContainerHigh,
            border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.58f)),
        ) {
            Column(
                Modifier
                    .width(276.dp)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    "NAVIGATION",
                    Modifier.padding(start = 2.dp, bottom = 1.dp),
                    style = SettingsType.section.copy(fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.6.sp),
                    color = colors.onSurfaceVariant,
                )
                for (row in ExtraNavigationRows) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        for ((label, code) in row) {
                            ExtraKeyCap(
                                label = label,
                                enabled = controlled,
                                modifier = Modifier.weight(1f).height(36.dp),
                                onClick = { onKey(code) },
                            )
                        }
                    }
                }
                Text(
                    "FUNCTION",
                    Modifier.padding(start = 2.dp, top = 5.dp, bottom = 1.dp),
                    style = SettingsType.section.copy(fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.6.sp),
                    color = colors.onSurfaceVariant,
                )
                for (row in ExtraFunctionRows) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        for ((label, code) in row) {
                            ExtraKeyCap(
                                label = label,
                                enabled = controlled,
                                modifier = Modifier.weight(1f).height(34.dp),
                                onClick = { onKey(code) },
                            )
                        }
                    }
                }
            }
            HorizontalDivider(
                Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                color = colors.outline.copy(alpha = 0.35f),
            )
            MenuAction(action.label, action.icon, enabled = controlled) {
                expanded = false
                onEnter()
            }
            if (onCustomize != null) {
                MenuAction("Customize toolbar", ChromeIcon.SETTINGS) {
                    expanded = false
                    onCustomize()
                }
            }
        }
    }
}

@Composable private fun ExtraKeyCap(
    label: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(9.dp)
    Box(
        modifier
            .clip(shape)
            .background(colors.surfaceVariant.copy(alpha = if (enabled) 0.9f else 0.45f))
            .border(1.dp, colors.outline.copy(alpha = if (enabled) 0.48f else 0.25f), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontFamily = MonoUi,
            fontSize = 12.sp,
            lineHeight = 15.sp,
            fontWeight = FontWeight.Medium,
            color = colors.onSurface.copy(alpha = if (enabled) 0.94f else 0.36f),
            maxLines = 1,
        )
    }
}
