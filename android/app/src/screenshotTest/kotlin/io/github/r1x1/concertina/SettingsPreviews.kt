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

@PreviewTest
@Preview(name = "development", widthDp = 320, heightDp = 600, fontScale = 1.5f)
@Composable
fun DevelopmentAbout() {
    PreviewTheme {
        AboutContent(AppBuildInfo("2026.12.21-development", 12, "release", "1234567890", false), {}, {}, {})
    }
}

@PreviewTest
@Preview(name = "stable", widthDp = 360, heightDp = 600, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun StableAbout() {
    PreviewTheme {
        AboutContent(AppBuildInfo("2026.12.21-stable", 12, "stable", "1234567890", false), {}, {}, {})
    }
}
