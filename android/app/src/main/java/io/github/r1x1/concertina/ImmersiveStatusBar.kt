package io.github.r1x1.concertina

import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal val LocalImmersiveStatusBar=staticCompositionLocalOf {false}

@Composable internal fun ApplySheetStatusBar() {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    val immersive = LocalImmersiveStatusBar.current
    LaunchedEffect(window, immersive) {
        window?.applyImmersiveStatusBar(immersive)
    }
}

internal fun Window.applyImmersiveStatusBar(immersive: Boolean) {
    val statusBar=WindowInsetsCompat.Type.statusBars()
    val controller=WindowCompat.getInsetsController(this,decorView)
    if(immersive) {
        controller.systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(statusBar)
    } else {
        controller.systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        controller.show(statusBar)
    }
}
