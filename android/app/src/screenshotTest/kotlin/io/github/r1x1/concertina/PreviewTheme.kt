package io.github.r1x1.concertina

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable

@Composable
internal fun PreviewTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    ConcertinaTheme(dark, ThemeCatalog.defaults.first { it.dark == dark }) {
        Surface(content = content)
    }
}
