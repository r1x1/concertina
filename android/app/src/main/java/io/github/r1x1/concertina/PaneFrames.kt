package io.github.r1x1.concertina

// Rex block IDs are unqualified within a connection. Off-session thumbnails use
// the same framed preview channel with a separate key, scoped to their session.
internal fun catalogThumbnailKey(session: String,block: String): String="\u0000$session\u0000$block"

/** Keep preview insertion/eviction order, without copying on ordinary live updates. */
internal fun updatePaneFrames(current: Map<String,TerminalScreen>,old: AppState,next: AppState): Map<String,TerminalScreen> {
    val leaving=old.screen?.takeIf {old.selectedBlock!=next.selectedBlock && old.selectedBlock.isNotBlank()}
        ?.let {old.selectedBlock to it}
    val frames = updatePaneFrames(current,next.previewFrames,leaving)
    if (frames.isEmpty() || next.windows === old.windows && next.paneCatalog === old.paneCatalog) return frames
    val unavailable = buildSet {
        for (window in next.windows) for (block in window.blocks) if (!block.details.renderable) {
            add(block.id)
            add(catalogThumbnailKey(next.selectedSession, block.id))
        }
        for (pane in next.paneCatalog?.items.orEmpty()) if (!pane.details.renderable)
            add(catalogThumbnailKey(pane.session, pane.block))
    }
    return if (unavailable.isEmpty()) frames else frames - unavailable
}

internal fun updatePaneFrames(current: Map<String,TerminalScreen>,previews: Map<String,TerminalScreen>,
    leaving: Pair<String,TerminalScreen>?=null): Map<String,TerminalScreen> {
    if(previews.isEmpty() && leaving==null) return current
    val frames=current.toMutableMap()
    frames.putAll(previews)
    leaving?.let {(block,screen)->frames[block]=screen}
    while(frames.size>16) frames.remove(frames.keys.first())
    return frames
}
