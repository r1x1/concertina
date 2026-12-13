package io.github.r1x1.concertina

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "light", widthDp = 360)
@Preview(name = "dark", widthDp = 360, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun SettingsRows() {
    PreviewTheme {
        Column {
            SettingsRow("Appearance", "Theme and colors", SettingsGlyph.APPEARANCE, onClick = {})
            SettingsDivider(indented = false)
            SettingsToggleRow("Immersive mode", "Hide the Android status bar", checked = true) {}
        }
    }
}
