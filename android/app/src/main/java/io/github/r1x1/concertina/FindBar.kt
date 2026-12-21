package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal class FindText {
    var query by mutableStateOf("")
    var wantsFocus by mutableStateOf(true)
}

internal fun TerminalFind.summary(): String = when {
    total == 0L && complete -> "No matches"
    !complete -> "Searching"
    position > 0L -> "%,d of %,d".format(position, total)
    else -> "%,d found".format(total)
}

/** Replaces the key toolbar, so searching never covers the terminal. */
@Composable internal fun FindBar(text: FindText, found: TerminalFind?, onStep: (older: Boolean) -> Unit, onClose: () -> Unit,
    modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val current = found?.takeIf { it.query == text.query }
    val canStep = (current?.total ?: 0L) > 0L
    // Large text leaves no room for the count beside the query.
    val stacked = LocalDensity.current.fontScale > 1.2f
    val summary = @Composable {
        if (current != null) Text(current.summary(), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = SettingsType.detail, color = colors.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
    LaunchedEffect(text, text.wantsFocus) {
        if (text.wantsFocus) {
            text.wantsFocus = false
            focus.requestFocus()
            keyboard?.show()
        }
    }
    Column(modifier.fillMaxWidth().background(colors.surfaceContainer)) {
        HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.45f))
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            ChromeSymbol(ChromeIcon.SEARCH, Modifier.size(18.dp), colors.onSurfaceVariant)
            Column(Modifier.weight(1f).padding(start = 10.dp, top = 4.dp, bottom = 4.dp)) {
                BasicTextField(
                    value = text.query,
                    onValueChange = { text.query = it.take(256) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus)
                        .semantics { contentDescription = "Find in terminal" },
                    textStyle = SettingsType.body.copy(color = colors.onSurface),
                    singleLine = true,
                    cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { if (canStep) onStep(true) }),
                    decorationBox = { field ->
                        if (text.query.isEmpty()) Text("Find in terminal", style = SettingsType.body, color = colors.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        field()
                    },
                )
                if (stacked) summary()
            }
            if (!stacked) summary()
            ChromeButton(ChromeIcon.UP, "Previous match", enabled = canStep) { onStep(true) }
            ChromeButton(ChromeIcon.DOWN, "Next match", enabled = canStep) { onStep(false) }
            ChromeButton(ChromeIcon.CLOSE, "Close find", onClick = onClose)
        }
    }
}
