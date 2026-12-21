package io.github.r1x1.concertina

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class ChromeIcon(@field:androidx.annotation.DrawableRes val resource: Int) {
    INFO(R.drawable.lucide_circle_info),
    GRID(R.drawable.lucide_layout_grid),
    SPLIT(R.drawable.lucide_columns_2),
    SPLIT_RIGHT(R.drawable.lucide_panel_right_open),
    SPLIT_BELOW(R.drawable.lucide_panel_bottom_open),
    SEARCH(R.drawable.lucide_search),
    WRAP(R.drawable.lucide_wrap_text),
    CODE(R.drawable.lucide_code_xml),
    READ(R.drawable.lucide_book_open),
    CHEVRON(R.drawable.lucide_chevron_down),
    CHEVRONS_DOWN(R.drawable.lucide_chevrons_down),
    COPY(R.drawable.lucide_copy),
    MORE(R.drawable.lucide_ellipsis_vertical),
    ADD(R.drawable.lucide_plus),
    MINUS(R.drawable.lucide_minus),
    ROTATE(R.drawable.lucide_rotate_cw),
    KEYBOARD(R.drawable.lucide_keyboard),
    HIDE_KEYBOARD(R.drawable.lucide_chevron_down),
    LEFT(R.drawable.lucide_chevron_left),
    RIGHT(R.drawable.lucide_chevron_right),
    UP(R.drawable.lucide_arrow_up),
    DOWN(R.drawable.lucide_arrow_down),
    TAB(R.drawable.lucide_panels_top_left),
    TAB_KEY(R.drawable.lucide_arrow_right_to_line),
    CLOSE(R.drawable.lucide_x),
    ESCAPE(R.drawable.lucide_corner_up_left),
    CONTROL(R.drawable.lucide_chevron_up),
    ALT(R.drawable.lucide_option),
    SHIFT(R.drawable.lucide_arrow_big_up),
    POINTER(R.drawable.lucide_mouse_pointer_2),
    BACKSPACE(R.drawable.lucide_delete),
    ARROWS(R.drawable.lucide_move),
    ENTER(R.drawable.lucide_corner_down_left),
    SEND(R.drawable.lucide_send_horizontal),
    SETTINGS(R.drawable.lucide_settings),
    PASTE(R.drawable.lucide_clipboard_paste),
    IMAGE(R.drawable.lucide_image),
    FILE(R.drawable.lucide_file),
    ATTACH(R.drawable.lucide_paperclip),
    FOLDER(R.drawable.lucide_folder),
    UPLOAD(R.drawable.lucide_upload),
    DOWNLOAD(R.drawable.lucide_download),
    SERVER(R.drawable.lucide_server),
    FORWARD(R.drawable.lucide_globe),
    REFRESH(R.drawable.lucide_refresh_cw),
    SUN(R.drawable.lucide_sun),
    MOON(R.drawable.lucide_moon),
    EDIT(R.drawable.lucide_pencil),
    UNPLUG(R.drawable.lucide_unplug),
    DELETE(R.drawable.lucide_trash_2),
    MINIMIZE(R.drawable.lucide_minimize_2),
    RESIZE(R.drawable.lucide_scaling),
    CHECK(R.drawable.lucide_check),
    PLAY(R.drawable.lucide_play),
    PAUSE(R.drawable.lucide_pause),
    CAPTIONS(R.drawable.lucide_captions),
    VOLUME(R.drawable.lucide_volume_2),
    MUTED(R.drawable.lucide_volume_x),
    MUSIC(R.drawable.lucide_music_2),
    STOP(R.drawable.lucide_square),
    ZOOM(R.drawable.lucide_maximize),
    UNZOOM(R.drawable.lucide_minimize),
    MOVE(R.drawable.lucide_grip_vertical),
    KEY(R.drawable.lucide_key_round),
}

@Composable internal fun ChromeSymbol(icon: ChromeIcon, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    androidx.compose.material3.Icon(androidx.compose.ui.res.painterResource(icon.resource), contentDescription = null, modifier.size(22.dp), tint = color)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun ChromeButton(icon: ChromeIcon, description: String, enabled: Boolean = true,
    modifier: Modifier = Modifier, readable: Boolean = enabled, onLongClick: (() -> Unit)?=null, onClick: () -> Unit) {
    Box(modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
        .combinedClickable(enabled=enabled,role=Role.Button,onLongClickLabel=if(onLongClick!=null) "Paste clipboard" else null,onLongClick=onLongClick,onClick=onClick)
        .semantics { contentDescription=description }, contentAlignment=Alignment.Center) {
        ChromeSymbol(icon, color=MaterialTheme.colorScheme.onSurface.copy(alpha=if(readable) .85f else .3f))
    }
}

internal val MonoUi = FontFamily(Font(R.font.jetbrains_mono_regular),Font(R.font.jetbrains_mono_bold,FontWeight.Bold))
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal val PaneSans = FontFamily(
    Font(R.font.source_sans_3, FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.source_sans_3, FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(630))),
)
internal val PaneMono = FontFamily(Font(R.font.fira_mono))
internal val PaneStatusBarMinHeight = 48.dp
internal val ToolbarActionGap = 5.dp
internal val ToolbarRowGap = ToolbarRailLayout.FIT_GAP_DP.dp
internal val ToolbarVerticalPadding = 5.dp
internal val ToolbarRowHeight = 48.dp
internal fun Modifier.toolbarRow() =
    fillMaxWidth().height(ToolbarRowHeight).padding(horizontal = 7.dp)
internal val DockKeyShape = RoundedCornerShape(10.dp)
internal val DockKeyLabelStyle = TextStyle(
    fontFamily = MonoUi, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp,
)

internal data class DockKeyPalette(val container: Color, val border: Color, val content: Color)

internal fun Modifier.toolbarActionKey(palette: DockKeyPalette) =
    width(48.dp)
        .fillMaxHeight()
        .clip(DockKeyShape)
        .background(palette.container)
        .border(1.dp, palette.border, DockKeyShape)

internal fun ColorScheme.idleToolbarActionPalette() = DockKeyPalette(
    container = surfaceContainerHigh.copy(alpha = 0.72f),
    border = outline.copy(alpha = 0.48f),
    content = onSurfaceVariant,
)

@Composable internal fun rememberDockKeyPalette(
    active: Boolean,
    readable: Boolean,
    accented: Boolean = false,
    pressed: Boolean = false,
): DockKeyPalette {
    val colors = MaterialTheme.colorScheme
    val targetContainer = when {
        active -> colors.primary
        accented -> colors.primaryContainer
        pressed -> colors.surfaceContainerHigh
        else -> colors.surfaceVariant
    }
    val targetBorder = when {
        active -> colors.primary
        accented -> colors.primary.copy(alpha = 0.48f)
        pressed -> colors.outline.copy(alpha = 0.78f)
        else -> colors.outline.copy(alpha = 0.55f)
    }
    val targetContent = when {
        active -> colors.onPrimary
        accented -> colors.onPrimaryContainer
        else -> colors.onSurface
    }.copy(alpha = if (readable) 0.94f else 0.36f)
    val container by animateColorAsState(targetContainer, tween(FeedbackMillis), label = "DockKeyContainer")
    val border by animateColorAsState(targetBorder, tween(FeedbackMillis), label = "DockKeyBorder")
    val content by animateColorAsState(targetContent, tween(FeedbackMillis), label = "DockKeyContent")
    return DockKeyPalette(container, border, content)
}

@Composable internal fun BoxScope.DockKeyHintDot(active: Boolean, color: Color) {
    Box(
        Modifier
            .align(Alignment.TopEnd)
            .padding(top = 4.dp, end = 4.dp)
            .size(3.5.dp)
            .clip(CircleShape)
            .background(color.copy(alpha = if (active) 0.65f else 0.36f)),
    )
}

@Composable internal fun DockKeyLabel(label: String, color: Color, emphasized: Boolean = false) {
    Text(
        label,
        Modifier.padding(horizontal = 3.dp),
        fontSize = if (label.length >= 4) 11.5.sp else DockKeyLabelStyle.fontSize,
        fontWeight = if (emphasized) FontWeight.Bold else FontWeight.SemiBold,
        color = color,
        letterSpacing = if (label.length >= 4) (-0.25).sp else 0.sp,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        style = LocalTextStyle.current.merge(DockKeyLabelStyle),
    )
}

@Composable internal fun rememberSteadyFlag(
    active: Boolean,
    connected: Boolean,
    graceMillis: Long = 450L,
): Boolean {
    var steady by remember { mutableStateOf(active) }
    LaunchedEffect(active, connected) {
        if (active || !connected) {
            steady = active
        } else if (steady) {
            kotlinx.coroutines.delay(graceMillis)
            steady = false
        }
    }
    return if (active) true else if (!connected) false else steady
}

internal enum class KeyboardSettingsDestination(val label: String, val icon: ChromeIcon) {
    TOOLBAR("Edit toolbar", ChromeIcon.EDIT),
    FN_MENU("Fn menu", ChromeIcon.GRID),
    CTRL_SHORTCUTS("Ctrl shortcuts", ChromeIcon.CONTROL),
    FN_MACROS("Macros", ChromeIcon.KEYBOARD),
}

@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun TerminalKeyboardButton(
    controlled: Boolean,
    enabled: Boolean,
    keyboardVisible: Boolean,
    readable: Boolean = enabled,
    inputKey: String = "",
    modifier: Modifier = Modifier,
    onSettings: (KeyboardSettingsDestination) -> Unit,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val idle = colors.idleToolbarActionPalette()
    val targetBorder = if (keyboardVisible) colors.outline.copy(alpha = 0.55f) else idle.border
    val targetIconColor = if (keyboardVisible) colors.onSurface.copy(alpha = 0.92f) else idle.content
    val container by animateColorAsState(idle.container, tween(FeedbackMillis), label = "KeyboardToggleBg")
    val border by animateColorAsState(targetBorder, tween(FeedbackMillis), label = "KeyboardToggleBorder")
    val iconColor by animateColorAsState(
        if (readable) targetIconColor else targetIconColor.copy(alpha = 0.36f),
        tween(FeedbackMillis), label = "KeyboardToggleIcon",
    )
    val description = when {
        !controlled -> "Take control and show keyboard"
        keyboardVisible -> "Hide keyboard"
        else -> "Show keyboard"
    }
    Box(
        modifier.toolbarActionKey(DockKeyPalette(container, border, iconColor)),
        contentAlignment = Alignment.Center,
    ) {
        key(inputKey, enabled) {
            var settingsOpen by remember { mutableStateOf(false) }
            Box(
                Modifier
                    .fillMaxSize()
                    .combinedClickable(
                        enabled = enabled,
                        role = Role.Button,
                        onLongClickLabel = "Keyboard settings",
                        onLongClick = { settingsOpen = true },
                        onClick = onClick,
                    )
                    .semantics { contentDescription = description },
                contentAlignment = Alignment.Center,
            ) {
                ChromeSymbol(
                    if (keyboardVisible) ChromeIcon.HIDE_KEYBOARD else ChromeIcon.KEYBOARD,
                    Modifier.size(20.dp),
                    iconColor,
                )
            }
            // Keep the terminal's IME focus until the user chooses a settings screen.
            ContextActionMenu(settingsOpen, { settingsOpen = false }, focusable = false) {
                for (destination in KeyboardSettingsDestination.entries) {
                    MenuAction(destination.label, destination.icon) {
                        settingsOpen = false
                        onSettings(destination)
                    }
                }
            }
        }
    }
}

@Composable internal fun DockKey(
    label: String,
    enabled: Boolean,
    active: Boolean = false,
    description: String = label,
    modifier: Modifier = Modifier.width(if (label == "ctrl") 47.dp else 40.dp),
    icon: ChromeIcon? = null,
    readable: Boolean = enabled,
    repeat: Boolean = false,
    inputKey: String = "",
    accented: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val palette = rememberDockKeyPalette(active = active, readable = readable, accented = accented, pressed = pressed)
    Box(
        modifier
            .fillMaxHeight()
            .clip(DockKeyShape)
            .background(palette.container)
            .border(1.dp, palette.border, DockKeyShape)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                selected = active
            }
            .then(
                if (repeat) Modifier.repeatKey(enabled, inputKey, onKey = onClick)
                else Modifier.clickable(
                    interactionSource = interaction,
                    indication = androidx.compose.material3.ripple(),
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) ChromeSymbol(icon, Modifier.size(19.dp), palette.content)
        else DockKeyLabel(label, palette.content, emphasized = active)
    }
}


@Composable internal fun ModifierDockKey(
    key: ToolbarKey,
    enabled: Boolean,
    active: Boolean,
    modifier: Modifier,
    onToggle: () -> Unit,
    onPress: () -> Unit,
    onRelease: (Boolean) -> Unit,
    readable: Boolean = enabled,
    inputKey: String = "",
) {
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    var pressed by remember { mutableStateOf(false) }
    val palette = rememberDockKeyPalette(active = active || pressed, readable = readable)
    Box(
        modifier
            .fillMaxHeight()
            .clip(DockKeyShape)
            .background(palette.container)
            .border(1.dp, palette.border, DockKeyShape)
            .semantics {
                contentDescription = key.label
                selected = active
                role = Role.Button
                stateDescription = if (active) "On" else "Off"
                if (enabled) onClick { onToggle(); true } else disabled()
            }
            .pointerInput(enabled, inputKey) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pressed = true
                    press()
                    var cancelled = true
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                            if (!change.pressed) {
                                cancelled = change.position.x !in 0f..size.width.toFloat() ||
                                    change.position.y !in 0f..size.height.toFloat()
                                change.consume()
                                break
                            }
                        }
                    } finally {
                        pressed = false
                        release(cancelled)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (key.showsIcon) ChromeSymbol(requireNotNull(key.icon), Modifier.size(19.dp), palette.content)
        else DockKeyLabel(key.keyCap, palette.content, emphasized = active)
    }
}
