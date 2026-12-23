package io.github.r1x1.concertina

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
        Column(Modifier.padding(8.dp).fillMaxWidth().clip(shape).background(colors.surfaceContainerHigh).border(1.dp, border, shape)) {
            if (draft.files.isNotEmpty()) ComposerFiles(draft)
            ComposerField(draft, program,
                Modifier.focusRequester(focus).onFocusChanged { focused = it.isFocused }) { if (canDeliver) onDeliver(true) }
            // Icons keep their size at large text, so the actions always share one line.
            Row(Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                ComposerAction(ChromeIcon.CHEVRON, "Close prompt editor", onClick = onClose)
                if (canAttach) {
                    VerticalDivider(Modifier.padding(horizontal = 4.dp).height(20.dp), color = colors.onSurface.copy(alpha = .18f))
                    ComposerAction(ChromeIcon.ATTACH, "Attach file", enabled = !draft.sending, onClick = onAttachFile)
                    ComposerAction(ChromeIcon.IMAGE, "Attach image", enabled = !draft.sending, onClick = onAttachImage)
                }
                Spacer(Modifier.weight(1f))
                AnimatedVisibility(!draft.isEmpty, enter = fadeIn(tween(FeedbackMillis)), exit = fadeOut(tween(FeedbackMillis))) {
                    ComposerAction(ChromeIcon.INSERT, "Insert without Enter", enabled = canDeliver) { onDeliver(false) }
                }
                Spacer(Modifier.width(4.dp))
                ComposerSend(canDeliver, draft.sending) { onDeliver(true) }
            }
        }
    }
}

/** Long-press names the button, since the editor has no room for labels. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ComposerTip(label: String, content: @Composable () -> Unit) = TooltipBox(
    positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
    tooltip = { PlainTooltip { Text(label, style = SettingsType.detail) } },
    state = rememberTooltipState(),
    focusable = false, // The keyboard stays up.
    content = content,
)

@Composable private fun ComposerAction(icon: ChromeIcon, label: String, enabled: Boolean = true, onClick: () -> Unit) =
    ComposerTip(label) { ChromeButton(icon, label, enabled, onClick = onClick) }

@Composable private fun ComposerSend(enabled: Boolean, sending: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val container by animateColorAsState(if (enabled) colors.primary else colors.onSurface.copy(alpha = .08f),
        tween(FeedbackMillis), label = "Send container")
    val content by animateColorAsState(if (enabled) colors.onPrimary else colors.onSurface.copy(alpha = .38f),
        tween(FeedbackMillis), label = "Send content")
    ComposerTip("Send") {
        Box(Modifier.size(width = 52.dp, height = 48.dp).padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(container)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (sending) "Sending" else "Send" }, contentAlignment = Alignment.Center) {
            if (sending) OperationSpinner(size = 18.dp, color = colors.onSurface, indeterminateSemantics = true)
            else ChromeSymbol(ChromeIcon.SEND, Modifier.size(20.dp), content)
        }
    }
}

@Composable private fun ComposerFiles(draft: ComposerDraft) {
    val context = LocalContext.current
    val side = with(LocalDensity.current) { ThumbnailSize.roundToPx() }
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(start = 8.dp, end = 8.dp, top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (file in draft.files) key(file.uri) {
                val thumbnail by produceState<ImageBitmap?>(null, file, side) {
                    if (file.image) value = withContext(Dispatchers.IO) { draftThumbnail(context, file.uri, side) }?.asImageBitmap()
                }
                ComposerFile(file, thumbnail, enabled = !draft.sending) { draft.files.remove(file) }
            }
        }
        RailFades(scroll, MaterialTheme.colorScheme.surfaceContainerHigh, 20.dp)
    }
}

@Composable internal fun ComposerFile(file: DraftFile, thumbnail: ImageBitmap?, enabled: Boolean, onRemove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainer).padding(start = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(ThumbnailSize).clip(RoundedCornerShape(7.dp)).background(colors.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            if (thumbnail != null) Image(thumbnail, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else ChromeSymbol(if (file.image) ChromeIcon.IMAGE else ChromeIcon.FILE, Modifier.size(20.dp), colors.onSurfaceVariant)
        }
        Text(file.name, Modifier.padding(start = 10.dp).widthIn(max = 148.dp), style = SettingsType.detail, color = colors.onSurface,
            maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
        Box(Modifier.size(width = 44.dp, height = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onRemove)
            .semantics { contentDescription = "Remove ${file.name}" }, contentAlignment = Alignment.Center) {
            ChromeSymbol(ChromeIcon.CLOSE, Modifier.size(16.dp), colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else .38f))
        }
    }
}

private val ThumbnailSize = 40.dp

@Composable private fun ComposerField(draft: ComposerDraft, program: ProgramIdentity, modifier: Modifier, onSubmit: () -> Unit) {
    val placeholder = "Write to ${program.promptName}"
    val colors = MaterialTheme.colorScheme
    val previousDeliveryId = draft.lastDeliveryId
    BasicTextField(
        value = draft.field,
        onValueChange = { draft.updateField(previousDeliveryId, it) },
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
            Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
                if (draft.field.text.isEmpty()) Row(Modifier.clearAndSetSemantics {}, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    ProgramIcon(program, Modifier.size(18.dp))
                    Text(placeholder, style = SettingsType.body, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                field()
            }
        },
    )
}
