package io.github.r1x1.concertina

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

/** Keys for answering a menu. Each sends exactly what it shows and never guesses what a program is asking. */
internal enum class ComposerKey(val label: String, val description: String, val icon: ChromeIcon? = null, val terminal: String = "") {
    ESCAPE("Esc", "Escape", terminal = "esc"),
    ONE("1", "1"), TWO("2", "2"), THREE("3", "3"),
    UP("Up", "Up", ChromeIcon.UP, "up"), DOWN("Down", "Down", ChromeIcon.DOWN, "down"),
    ENTER("Enter", "Enter", ChromeIcon.ENTER, "enter");

    val input: String get() = if (terminal.isEmpty()) label else TerminalInput.key(terminal)
}

@Composable internal fun PromptComposer(
    draft: ComposerDraft,
    program: ProgramIdentity,
    enabled: Boolean,
    canAttach: Boolean,
    onKey: (ComposerKey) -> Unit,
    onAttachImage: () -> Unit,
    onAttachFile: () -> Unit,
    onKeyboard: () -> Unit,
    onDeliver: (submit: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val canDeliver = enabled && !draft.sending && !draft.isEmpty
    LaunchedEffect(draft, draft.wantsFocus, enabled) {
        if (draft.wantsFocus && enabled) {
            draft.wantsFocus = false
            focus.requestFocus()
            keyboard?.show()
        }
    }
    Column(modifier.fillMaxWidth().background(colors.surfaceContainer)) {
        HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.45f))
        Column(Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth().height(40.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val density = LocalDensity.current
                // Seven keys share the row, so their labels stop growing before they are cut off.
                CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) {
                    for (key in ComposerKey.entries) DockKey(key.label, enabled, description = key.description,
                        modifier = Modifier.weight(if (key == ComposerKey.ESCAPE) 1.3f else 1f).fillMaxHeight(), icon = key.icon) { onKey(key) }
                }
            }
            ComposerField(draft, "Write to ${program.promptName}", focus) { if (canDeliver) onDeliver(true) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (canAttach) Box {
                    var menu by remember { mutableStateOf(false) }
                    ChromeButton(ChromeIcon.ADD, "Attach", enabled = !draft.sending) { menu = true }
                    ContextActionMenu(menu, { menu = false }, focusable = false) {
                        MenuAction("Attach image", ChromeIcon.IMAGE) { menu = false; onAttachImage() }
                        MenuAction("Attach file", ChromeIcon.FILE) { menu = false; onAttachFile() }
                    }
                }
                ChromeButton(ChromeIcon.KEYBOARD, "Type in the terminal", onClick = onKeyboard)
                Spacer(Modifier.weight(1f))
                TextButton({ onDeliver(false) }, enabled = canDeliver) { Text("Insert") }
                Spacer(Modifier.width(4.dp))
                Button({ onDeliver(true) }, enabled = canDeliver, shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp)) {
                    if (draft.sending) OperationSpinner(size = 16.dp, color = LocalContentColor.current, indeterminateSemantics = true)
                    else {
                        Text("Send")
                        Spacer(Modifier.width(8.dp))
                        ChromeSymbol(ChromeIcon.SEND, Modifier.size(17.dp), LocalContentColor.current)
                    }
                }
            }
        }
    }
}

@Composable private fun ComposerField(draft: ComposerDraft, placeholder: String, focus: FocusRequester, onSubmit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var focused by remember { mutableStateOf(false) }
    val border by animateColorAsState(if (focused) colors.primary.copy(alpha = .8f) else colors.outline.copy(alpha = .6f),
        tween(FeedbackMillis), label = "Composer border")
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(colors.surfaceContainerLowest).border(1.dp, border, shape)) {
        if (draft.files.isNotEmpty()) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (file in draft.files) key(file.uri) {
                Row(Modifier.clip(RoundedCornerShape(8.dp)).background(colors.surfaceContainerHigh).padding(start = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    ChromeSymbol(ChromeIcon.FILE, Modifier.size(15.dp), colors.onSurfaceVariant)
                    Text(file.name, Modifier.padding(start = 6.dp).widthIn(max = 180.dp), style = SettingsType.detail,
                        maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Box(Modifier.size(36.dp).clickable(enabled = !draft.sending, role = Role.Button) { draft.files.remove(file) }
                        .semantics { contentDescription = "Remove ${file.name}" }, contentAlignment = Alignment.Center) {
                        ChromeSymbol(ChromeIcon.CLOSE, Modifier.size(14.dp), colors.onSurfaceVariant)
                    }
                }
            }
        }
        BasicTextField(
            value = draft.field,
            onValueChange = { draft.field = it },
            readOnly = draft.sending,
            modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    val submit = event.key == Key.Enter && event.isCtrlPressed
                    if (submit && event.type == KeyEventType.KeyDown) onSubmit()
                    submit
                }
                .semantics { contentDescription = placeholder },
            textStyle = SettingsType.body.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            minLines = 2,
            maxLines = 6,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = true),
            decorationBox = { field ->
                Box(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    if (draft.field.text.isEmpty()) Text(placeholder, style = SettingsType.body, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
            },
        )
    }
}
