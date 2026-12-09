package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

private class SettingsNavigation {
    var dismiss: () -> Unit = {}
    private val visited = mutableListOf<Pair<Long, String>>()

    fun returning(route: Pair<Long, String>) = route in visited && visited.lastOrNull() != route

    fun show(route: Pair<Long, String>) {
        val index = visited.indexOf(route)
        if (index < 0) visited.add(route)
        else visited.subList(index + 1, visited.size).clear()
    }
}

private val LocalSettingsNavigation = staticCompositionLocalOf<SettingsNavigation?> { null }

/** Keep one full-screen window as the settings stack changes. */
@Composable internal fun SettingsWindow(content: @Composable () -> Unit) {
    val navigation = remember { SettingsNavigation() }
    Dialog(onDismissRequest = { navigation.dismiss() }, properties = DialogProperties(
        dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
    )) {
        FloatingNoticeLayer { CompositionLocalProvider(LocalSettingsNavigation provides navigation, content = content) }
    }
}

/** Shared full-screen settings chrome. Scrolling stays in the content. */
@Composable internal fun SettingsDrawer(title: String,closeDescription: String,onClose: ()->Unit,
    onBack: (() -> Unit)?=null,backDescription: String="Back to appearance",
    subtitle: String?=null,surfaceColor: Color=Color.Transparent,dismissEnabled: Boolean=true,headerActions: @Composable RowScope.()->Unit={},content: @Composable ColumnScope.()->Unit) {
    val navigateBack=onBack ?: onClose
    val navigation = LocalSettingsNavigation.current
    if (navigation == null) {
        SettingsWindow {
            SettingsDrawer(title, closeDescription, onClose, onBack, backDescription, subtitle,
                surfaceColor, dismissEnabled, headerActions, content)
        }
        return
    }
    val route = currentCompositeKeyHashCode.toLong() to title
    val returning = remember(route) { navigation.returning(route) }
    SideEffect {
        navigation.show(route)
        navigation.dismiss = { if (dismissEnabled) navigateBack() }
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
            Row(Modifier.fillMaxWidth().heightIn(min=64.dp).padding(horizontal=8.dp),
                verticalAlignment=Alignment.CenterVertically) {
                ChromeButton(ChromeIcon.LEFT,
                    if(onBack==null) closeDescription else backDescription,enabled=dismissEnabled,onClick=navigateBack)
                Column(Modifier.weight(1f).padding(horizontal=8.dp),verticalArrangement=Arrangement.Center) {
                    Text(title,style=SettingsType.title.copy(fontWeight=FontWeight.Medium),maxLines=1,
                        overflow=TextOverflow.Ellipsis)
                    subtitle?.let {Text(it,style=SettingsType.detail,color=MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines=1,overflow=TextOverflow.Ellipsis)}
                }
                headerActions()
            }
            HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
            Column(Modifier.fillMaxWidth().weight(1f).enterSurface(route, if (returning) (-12).dp else 12.dp, NavigationMillis),content=content)
        }
    }
}
