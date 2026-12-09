package io.github.r1x1.concertina

import android.content.SharedPreferences
import androidx.core.content.edit

/** Endpoint scope keeps similarly named sessions on different servers separate. */
internal class SavedWorkspacePresentation(private val preferences: SharedPreferences,endpoint: String) {
    private val key="workspace_presentation:$endpoint"
    private val cache=WorkspacePresentation.decode(preferences.getString(key,null))
    private var previous: AppState?=null
    private var presented=AppState()

    fun chrome(state: AppState): AppState {
        val chrome=state.copy(revision=0, screen=null, previewFrames=emptyMap())
        if(chrome!=previous) {
            if(cache.observe(chrome)) flush()
            presented=cache.present(chrome)
            previous=chrome
        }
        return presented
    }
    fun flush() {
        if(!cache.dirty) return
        preferences.edit {putString(key,cache.encode())}
        cache.markSaved()
    }
}
