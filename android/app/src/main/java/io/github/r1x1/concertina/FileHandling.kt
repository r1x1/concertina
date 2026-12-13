package io.github.r1x1.concertina

import android.content.SharedPreferences
import androidx.compose.runtime.compositionLocalOf
import androidx.core.content.edit

internal val LocalFileHandling=compositionLocalOf {FileHandling()}

/** App-wide starting values. Adjustments made inside a preview stay with that file. */
internal data class FileHandling(
    val javaScript: Boolean=true,
) {
    fun scriptsFor(mode: TextMode)=mode==TextMode.HTML && javaScript

    fun save(preferences: SharedPreferences) {
        preferences.edit {
            putBoolean("file_html_javascript",javaScript)
        }
    }

    companion object {
        fun load(preferences: SharedPreferences): FileHandling {
            val defaults=FileHandling()
            return FileHandling(
                javaScript=preferences.getBoolean("file_html_javascript",defaults.javaScript),
            )
        }
    }
}
