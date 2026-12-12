package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

private class SettingsWindowState {
    val motion = NavigationMotion()
    var dismiss: () -> Unit = {}
}

private data class SettingsRoute(val window: SettingsWindowState, val depth: Int, val backDescription: String?)

private val LocalSettingsRoute = staticCompositionLocalOf<SettingsRoute?> { null }

/** Keep one full-screen window as the settings stack changes. */
@Composable internal fun SettingsWindow(
    depth: Int = 0,
    backDescription: String? = null,
    content: @Composable () -> Unit,
) {
    val window = remember { SettingsWindowState() }
    Dialog(onDismissRequest = { window.dismiss() }, properties = DialogProperties(
        dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
    )) {
        FloatingNoticeLayer {
            CompositionLocalProvider(LocalSettingsRoute provides SettingsRoute(window, depth, backDescription), content = content)
        }
    }
}

/** Shared full-screen settings chrome. Scrolling stays in the content. */
@Composable internal fun SettingsDrawer(title: String,closeDescription: String,onClose: ()->Unit,
    onBack: (() -> Unit)?=null,backDescription: String?=null,
    subtitle: String?=null,surfaceColor: Color=Color.Transparent,dismissEnabled: Boolean=true,
    depth: Int=0,headerActions: @Composable RowScope.()->Unit={},titleMaxLines: Int=Int.MAX_VALUE,content: @Composable ColumnScope.()->Unit) {
    val navigateBack=onBack ?: onClose
    val route = LocalSettingsRoute.current
    if (route == null) {
        SettingsWindow {
            SettingsDrawer(title, closeDescription, onClose, onBack, backDescription, subtitle,
                surfaceColor, dismissEnabled, depth, headerActions, titleMaxLines, content)
        }
        return
    }
    val nested = onBack != null || depth > 0
    val description = if (nested) backDescription ?: closeDescription else route.backDescription ?: closeDescription
    SideEffect {
        route.window.dismiss = { if (dismissEnabled) navigateBack() }
    }
    val immersive = LocalImmersiveStatusBar.current
    val window=(LocalView.current.parent as? DialogWindowProvider)?.window
    val background=if(surfaceColor==Color.Transparent) MaterialTheme.colorScheme.surface else surfaceColor
    val light=background.luminance()>.5f
    LaunchedEffect(window,immersive,light) {
        window?.let {
            it.applyImmersiveStatusBar(immersive)
            it.setDimAmount(0f)
            WindowCompat.getInsetsController(it,it.decorView).apply {
                isAppearanceLightStatusBars=light
                isAppearanceLightNavigationBars=light
            }
        }
    }
    Surface(Modifier.fillMaxSize(),color=background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
            Layout(
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 8.dp),
                content = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ChromeButton(if (nested || route.backDescription != null) ChromeIcon.LEFT else ChromeIcon.CLOSE,
                            description, enabled = dismissEnabled, onClick = navigateBack)
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp), verticalArrangement = Arrangement.Center) {
                            Text(title, style = SettingsType.title.copy(fontWeight = FontWeight.Medium),
                                maxLines=titleMaxLines,overflow=TextOverflow.Ellipsis)
                            subtitle?.let { Text(it, style = SettingsType.detail, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                    Row(content = headerActions)
                },
            ) { (heading, actions), constraints ->
                val loose = constraints.copy(minWidth = 0, minHeight = 0)
                val buttons = actions.measure(loose)
                val beside = constraints.maxWidth - buttons.width
                // Keep complete words beside the action. Give the title a full row if they cannot fit.
                val stacked = buttons.width > 0 && heading.minIntrinsicWidth(Constraints.Infinity) > beside
                val titleRow = heading.measure(loose.copy(maxWidth = if (stacked) constraints.maxWidth else beside))
                val bottomPadding = if (stacked) 4.dp.roundToPx() else 0
                val height = constraints.constrainHeight(if (stacked) titleRow.height + buttons.height + bottomPadding
                    else maxOf(titleRow.height, buttons.height))
                layout(constraints.maxWidth, height) {
                    titleRow.placeRelative(0, if (stacked) 0 else (height - titleRow.height) / 2)
                    buttons.placeRelative(constraints.maxWidth - buttons.width,
                        if (stacked) height - buttons.height - bottomPadding else (height - buttons.height) / 2)
                }
            }
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val noticeLimit = maxHeight * .4f
                Column(Modifier.fillMaxSize().navigateSurface(route.depth + depth, route.window.motion), content = content)
                ContentNoticeHost(Modifier.align(Alignment.BottomCenter).heightIn(max = noticeLimit))
            }
        }
    }
}
