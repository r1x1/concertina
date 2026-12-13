package io.github.r1x1.concertina

import android.content.SharedPreferences
import androidx.core.content.edit

/** Each connection owns its history; identical IDs on different servers never mix. */
internal class SavedWorkspace(private val preferences: SharedPreferences,endpoint: String) {
    private val key="workspace_navigation:$endpoint"
    private val sessionKey="current_session:$endpoint"
    private val labelKey="current_session_label:$endpoint"
    private val focusedKey="show_terminal:$endpoint"
    var label = preferences.getString(labelKey, "").orEmpty()
        private set
    var focused = preferences.getBoolean(focusedKey, false)
        set(value) {
            if (field == value) return
            field = value
            preferences.edit { putBoolean(focusedKey, value) }
        }
    fun rememberLabel(value: String) {
        if (value == label) return
        label = value
        preferences.edit { putString(labelKey, value) }
    }
    val navigation=WorkspaceNavigation.decode(preferences.getString(key,null))
    var session=preferences.getString(sessionKey,"").orEmpty()
        private set

    fun selectSession(id: String) {
        if(id.isBlank() || session==id) return
        session=id;label="";preferences.edit {putString(sessionKey,id);remove(labelKey)}
    }
    fun remember(session: String,windows: List<WindowItem>,block: String) {
        if(navigation.remember(session,windows,block)) preferences.edit {putString(key,navigation.encode())}
        selectSession(session)
    }
    fun request(session: String,block: String) {
        if(navigation.request(session,block)) preferences.edit {putString(key,navigation.encode())}
        selectSession(session)
    }
    fun forgetSession(id: String) {
        val removed=navigation.forget(id)
        val current=session==id
        if(current) {session="";label=""}
        if(removed || current) preferences.edit {
            if(removed) putString(key,navigation.encode())
            if(current) {remove(sessionKey);remove(labelKey)}
        }
    }
    fun target(state: AppState)=navigation.target(state,session)
}
