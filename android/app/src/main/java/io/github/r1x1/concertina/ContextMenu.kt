package io.github.r1x1.concertina

import android.view.MotionEvent
import android.view.WindowManager.LayoutParams
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

private val defaultActionMenuWidth = 256.dp

@Composable internal fun ContextMenuPopup(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    positioner: SpeechBubblePositioner = rememberSpeechBubblePositioner(),
    focusable: Boolean = false,
    triggerBounds: Rect? = null,
    fitAvailableHeight: Boolean = false,
    visible: Boolean = true,
    opacity: State<Float> = checkNotNull(rememberPopupOpacity(true)),
    content: @Composable () -> Unit,
) {
    BackHandler(enabled = visible && !focusable, onBack = onDismissRequest)
    Popup(
        popupPositionProvider = positioner,
        onDismissRequest = onDismissRequest,
        properties = if (visible) PopupProperties(focusable = focusable) else PopupProperties(
            flags = LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE,
            dismissOnClickOutside = false, dismissOnBackPress = false, excludeFromSystemGesture = false,
        ),
    ) {
        if (triggerBounds != null) KeepPopupOpenOnTriggerPress(triggerBounds)
        val maxHeight = if (fitAvailableHeight) {
            with(LocalDensity.current) { positioner.availableHeight?.toDp() } ?: Dp.Infinity
        } else Dp.Infinity
        Box(if (visible) Modifier else Modifier.clearAndSetSemantics {}) {
            SpeechBubble(positioner, modifier.heightIn(max = maxHeight), opacity, leaving = !visible, content)
        }
    }
}

// ACTION_OUTSIDE arrives before the trigger receives DOWN. Let the trigger own its close gesture.
@Composable private fun KeepPopupOpenOnTriggerPress(screenBounds: Rect) {
    val popupView = LocalView.current.rootView
    val bounds by rememberUpdatedState(screenBounds)
    DisposableEffect(popupView) {
        popupView.setOnTouchListener { _, event ->
            event.actionMasked == MotionEvent.ACTION_OUTSIDE && bounds.contains(Offset(event.rawX, event.rawY))
        }
        onDispose { popupView.setOnTouchListener(null) }
    }
}

@Composable internal fun ContextActionMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    anchor: Offset? = null,
    focusable: Boolean = true,
    triggerBounds: Rect? = null,
    maxWidth: Dp = defaultActionMenuWidth,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val widthLimit = (windowWidth - bubbleGap * 2).coerceIn(0.dp, maxWidth)
    val menuWidth = if (widthLimit <= defaultActionMenuWidth) {
        Modifier.width(widthLimit)
    } else {
        Modifier.widthIn(min = defaultActionMenuWidth, max = widthLimit).width(IntrinsicSize.Max)
    }
    val popup: @Composable () -> Unit = {
        ContextMenuPopup(
            onDismissRequest,
            menuWidth,
            focusable = focusable,
            triggerBounds = triggerBounds,
            fitAvailableHeight = true,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 6.dp), content = content)
        }
    }
    if (anchor == null) {
        popup()
    } else {
        var offset by remember(anchor) { mutableStateOf<IntOffset?>(null) }
        // A zero-size layout anchors the bubble at the press instead of at the row's center.
        Box(Modifier.onGloballyPositioned { offset = it.screenToLocal(anchor).round() }) {
            offset?.let { point -> Box(Modifier.absoluteOffset { point }) { popup() } }
        }
    }
}

@Composable internal fun MenuAction(
    label: String,
    icon: ChromeIcon,
    enabled: Boolean = true,
    destructive: Boolean = false,
    detail: String? = null,
    selected: Boolean? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = destructive && enabled
    DropdownMenuItem(
        modifier = if (selected == null) Modifier else Modifier.semantics { this.selected = selected },
        text = {
            Column(Modifier.padding(vertical = if (detail == null) 0.dp else 6.dp)) {
                Text(label, style = SettingsType.row, color = if (accent) colors.error else Color.Unspecified)
                if (detail != null) Text(detail, style = SettingsType.detail, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.StartEllipsis)
            }
        },
        trailingIcon = if (selected == true) ({ ChromeSymbol(ChromeIcon.CHECK, color = colors.primary) }) else null,
        leadingIcon = {
            ChromeSymbol(icon, color = if (accent) colors.error else colors.onSurface.copy(alpha = if (enabled) 0.85f else 0.38f))
        },
        enabled = enabled,
        onClick = onClick,
    )
}
