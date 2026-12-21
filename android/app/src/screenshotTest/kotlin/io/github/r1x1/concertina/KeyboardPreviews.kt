package io.github.r1x1.concertina

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.*
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "symbols", widthDp = 390, heightDp = 400)
@Preview(name = "large-text", widthDp = 320, heightDp = 560, fontScale = 1.5f)
@Composable
fun ToolbarSymbols() = ToolbarPalettePreview(ToolbarPalette.SYMBOLS)

@PreviewTest
@Preview(name = "keys", widthDp = 390, heightDp = 480)
@Composable
fun ToolbarKeys() = ToolbarPalettePreview(ToolbarPalette.KEYS)

@PreviewTest
@Preview(name = "phone", widthDp = 392)
@Preview(name = "narrow", widthDp = 360, uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "large-text", widthDp = 360, fontScale = 1.5f)
@Composable
fun ToolbarRows() {
    PreviewTheme {
        Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (keys in listOf(ToolbarLayout.defaults, ToolbarLayout.defaults - ToolbarLayout.actions.toSet(), ToolbarLayout.actions)) {
                ToolbarRail(keys, Modifier.toolbarRow()) { _, item, width ->
                    DockKey(item.keyCap, true, modifier = width, icon = item.icon.takeIf { item.showsIcon }) {}
                }
            }
        }
    }
}

@Composable
private fun ToolbarPalettePreview(palette: ToolbarPalette) {
    PreviewTheme {
        Column {
            ToolbarPaletteHeader(
                heading = "Add a button", color = MaterialTheme.colorScheme.onSurface, palette = palette,
                removeEnabled = false, removeDescription = "Remove button", onRemoveButton = {}, onPalette = {},
            )
            ToolbarButtonPalette(
                available = ToolbarKey.entries.filter(palette::includes), palette = palette,
                state = rememberLazyGridState(), dragged = null, replacing = null,
                onPositioned = {}, onButtonPositioned = { _, _ -> }, onButtonDisposed = {}, onChoose = {},
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@PreviewTest
@Preview(name = "direction-pad", widthDp = 240)
@Composable
fun ArrowPopupDismissal() {
    PreviewTheme {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            for (opacity in listOf(1f, .6f)) {
                val positioner = rememberSpeechBubblePositioner()
                with(LocalDensity.current) {
                    positioner.calculatePosition(IntRect(90, 900, 120, 960), IntSize(720, 1080),
                        LayoutDirection.Ltr, IntSize(212.dp.roundToPx(), 128.dp.roundToPx()))
                }
                SpeechBubble(positioner, Modifier.width(212.dp), remember { mutableFloatStateOf(opacity) },
                    leaving = opacity < 1f) {
                    ArrowPopupContent(true, {}, true, "preview", null)
                }
            }
        }
    }
}
