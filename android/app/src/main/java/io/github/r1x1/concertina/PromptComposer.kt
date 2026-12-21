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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Replaces the key toolbar while you write. Closing it keeps the draft and brings the keys back. */
@Composable internal fun PromptComposer(
    draft: ComposerDraft,
    program: ProgramIdentity,
    enabled: Boolean,
    canAttach: Boolean,
    onAttachImage: () -> Unit,
    onAttachFile: () -> Unit,
    onClose: () -> Unit,
    onDeliver: (submit: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val canDeliver = enabled && !draft.sending && !draft.isEmpty
    var focused by remember { mutableStateOf(false) }
    val border by animateColorAsState(if (focused) colors.primary.copy(alpha = .8f) else colors.outline.copy(alpha = .6f),
        tween(FeedbackMillis), label = "Composer border")
    val shape = RoundedCornerShape(16.dp)
    LaunchedEffect(draft, draft.wantsFocus, enabled) {
        if (draft.wantsFocus && enabled) {
            draft.wantsFocus = false
            focus.requestFocus()
            keyboard?.show()
        }
    }
    Column(modifier.fillMaxWidth().background(colors.surfaceContainer)) {
        HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.45f))
        Column(Modifier.padding(8.dp).fillMaxWidth().clip(shape).background(colors.surfaceContainerLowest).border(1.dp, border, shape)) {
            if (draft.files.isNotEmpty()) ComposerFiles(draft)
            ComposerField(draft, "Write to ${program.promptName}",
                Modifier.focusRequester(focus).onFocusChanged { focused = it.isFocused }) { if (canDeliver) onDeliver(true) }
            // Large text moves the delivery buttons to their own line instead of clipping them.
            FlowRow(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, bottom = 4.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (canAttach) Box {
                        var menu by remember { mutableStateOf(false) }
                        ChromeButton(ChromeIcon.ATTACH, "Attach", enabled = !draft.sending) { menu = true }
                        ContextActionMenu(menu, { menu = false }, focusable = false) {
                            MenuAction("Attach image", ChromeIcon.IMAGE) { menu = false; onAttachImage() }
                            MenuAction("Attach file", ChromeIcon.FILE) { menu = false; onAttachFile() }
                        }
                    }
                    TextButton(onClose, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Close") }
                }
                Row(Modifier.weight(1f), Arrangement.End, Alignment.CenterVertically) {
                    if (!draft.isEmpty) TextButton({ onDeliver(false) }, enabled = canDeliver,
                        contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Insert") }
                    Spacer(Modifier.width(4.dp))
                    Button({ onDeliver(true) }, enabled = canDeliver, shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp)) {
                        if (draft.sending) OperationSpinner(size = 16.dp, color = LocalContentColor.current, indeterminateSemantics = true)
                        else Text("Send")
                    }
                }
            }
        }
    }
}

@Composable private fun ComposerFiles(draft: ComposerDraft) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, top = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (file in draft.files) key(file.uri) {
            Row(Modifier.clip(RoundedCornerShape(8.dp)).background(colors.surfaceContainerHigh).padding(start = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                ChromeSymbol(ChromeIcon.FILE, Modifier.size(15.dp), colors.onSurfaceVariant)
                Text(file.name, Modifier.padding(start = 6.dp).widthIn(max = 180.dp), style = SettingsType.detail,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Box(Modifier.size(40.dp).clickable(enabled = !draft.sending, role = Role.Button) { draft.files.remove(file) }
                    .semantics { contentDescription = "Remove ${file.name}" }, contentAlignment = Alignment.Center) {
                    ChromeSymbol(ChromeIcon.CLOSE, Modifier.size(14.dp), colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable private fun ComposerField(draft: ComposerDraft, placeholder: String, modifier: Modifier, onSubmit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    BasicTextField(
        value = draft.field,
        onValueChange = { draft.field = it },
        readOnly = draft.sending,
        modifier = modifier.fillMaxWidth()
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
            Box(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp)) {
                if (draft.field.text.isEmpty()) Text(placeholder, style = SettingsType.body, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                field()
            }
        },
    )
}
