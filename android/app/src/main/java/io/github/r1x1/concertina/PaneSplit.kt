package io.github.r1x1.concertina

import android.content.SharedPreferences

/** Rex names the axis of the layout, rather than the orientation of the divider. */
internal enum class PaneSplit(val label: String, val direction: String) {
    RIGHT("Right", "horizontal"), BELOW("Below", "vertical");

    companion object {
        const val PREFERENCE = "new_pane_direction"

        fun preferred(preferences: SharedPreferences): PaneSplit {
            val saved = preferences.getString(PREFERENCE, null)
            return entries.firstOrNull { it.name == saved } ?: RIGHT
        }
    }
}
