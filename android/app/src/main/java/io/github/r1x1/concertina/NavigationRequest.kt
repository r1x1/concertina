package io.github.r1x1.concertina

/** Keep the last user intent visible until that terminal is actually ready. */
data class NavigationRequest(val session: String? = null, val block: String? = null, val id: Long = 0) {
    val pending: Boolean get() = session != null || block != null
    fun acknowledge(next: AppState): NavigationRequest {
        if (next.phase == "disconnected" || next.phase == "error") return NavigationRequest()
        if (next.navigationId != id) return this
        if (next.error.isNotBlank()) return NavigationRequest()
        // The pane can close before its first frame. Only the matching live
        // destination can confirm that the requested pane is gone.
        if (block != null && next.connected && next.selectedSession.isNotBlank() &&
            (session == null || session == next.selectedSession) && next.selectedBlock != block &&
            next.windows.none { window -> window.blocks.any { it.id == block } }
        ) return NavigationRequest()
        return copy(
            session = session?.takeUnless { next.selectedSession == it },
            block = block?.takeUnless { requested ->
                (session == null || session == next.selectedSession) && (
                    (next.selectedBlock == requested && next.screen != null) ||
                        next.windows.any {window->window.layout.any {it.id==requested && it.minimized}}
                    )
            },
        )
    }
}
