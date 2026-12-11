package io.github.r1x1.concertina

import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.content.edit

private const val OutlinePreference = "workspace_outline:"

internal class WorkspaceOutlineKeys(profile: ServerProfile, preview: Boolean = false) {
    // Frame both IDs so forgetting one endpoint cannot match another endpoint with the same prefix.
    val scope = OutlinePreference + sessionKey(profile.id, sessionKey(profile.endpoint, ""))
    val server = scope + if (preview) "preview/" else "server/"
    fun session(id: String) = server + "session/" + id
    fun tab(sessionId: String, tabId: String) = server + "tab/" + sessionKey(sessionId, tabId)
    fun pane(sessionId: String, tabId: String, paneId: String) = server + "pane/" + sessionKey(sessionId, sessionKey(tabId, paneId))
}

internal class SavedWorkspaceOutline(private val preferences: SharedPreferences) {
    private val choices = mutableStateMapOf<String, Boolean>().apply {
        for ((key, value) in preferences.all) {
            if (key.startsWith(OutlinePreference) && value is Boolean) put(key, value)
        }
    }

    fun expanded(key: String, default: Boolean) = choices[key] ?: default

    fun setExpanded(key: String, expanded: Boolean) {
        choices[key] = expanded
        preferences.edit { putBoolean(key, expanded) }
    }

    fun forget(profile: ServerProfile) {
        val scope = WorkspaceOutlineKeys(profile).scope
        val keys = choices.keys.filter { it.startsWith(scope) }
        preferences.edit {
            for (key in keys) {
                choices.remove(key)
                remove(key)
            }
        }
    }
}
