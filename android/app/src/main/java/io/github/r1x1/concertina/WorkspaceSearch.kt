package io.github.r1x1.concertina

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable internal fun WorkspaceSearch(
    query: String,
    onQuery: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    placeholder: String = "Search workspace",
) {
    val colors = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val textStyle = SettingsType.row.copy(fontSize = 15.sp, lineHeight = 20.sp).forWorkspaceSidebar()
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(14.dp)
    val containerColor by animateColorAsState(
        targetValue = if (focused) colors.surfaceContainerHigh else colors.surfaceContainer,
        animationSpec = tween(150),
        label = "SearchBackground",
    )
    val borderColor by animateColorAsState(
        targetValue = if (focused) colors.primary.copy(alpha = 0.7f) else colors.outline.copy(alpha = 0.52f),
        animationSpec = tween(150),
        label = "SearchBorder",
    )
    val iconTint by animateColorAsState(
        targetValue = if (focused || query.isNotEmpty()) colors.primary else colors.onSurfaceVariant,
        animationSpec = tween(150),
        label = "SearchIconTint",
    )
    Row(
        modifier
            .heightIn(min = 46.dp)
            .clip(shape)
            .background(containerColor)
            .border(1.dp, borderColor, shape)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            enabled = enabled,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 46.dp)
                .onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = placeholder },
            textStyle = textStyle.copy(color = colors.onSurface),
            singleLine = true,
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            decorationBox = { field ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChromeSymbol(ChromeIcon.SEARCH, Modifier.size(18.dp), iconTint)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                placeholder,
                                style = textStyle,
                                color = colors.onSurfaceVariant.copy(alpha = 0.82f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        field()
                    }
                }
            },
        )
        AnimatedVisibility(
            visible = enabled && query.isNotEmpty(),
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(120)),
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button) { onQuery("") }
                    .semantics { contentDescription = "Clear search" },
                contentAlignment = Alignment.Center,
            ) {
                ChromeSymbol(ChromeIcon.CLOSE, Modifier.size(17.dp), colors.onSurfaceVariant)
            }
        }
    }
}
