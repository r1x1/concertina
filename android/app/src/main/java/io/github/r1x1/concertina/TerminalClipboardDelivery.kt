package io.github.r1x1.concertina

/** Consumes each remote write once, including writes discarded while not viewing its pane. */
internal class TerminalClipboardDelivery(private val share: (String)->Unit={},private val write: (String)->Unit) {
    private var serial=0L
    fun deliver(state: AppState,active: Boolean,allowRemote: Boolean=false): Long? {
        val request=state.clipboardWrite ?: return null
        if(request.serial<=serial) return null
        serial=request.serial
        if(active && (request.local || (allowRemote && state.connected)) && request.block==state.selectedBlock &&
            request.connection==state.connectionEpoch && request.navigation==state.navigationId &&
            request.text.toByteArray(Charsets.UTF_8).size<=(if(request.local) 1024*1024 else 256*1024)) {
            runCatching {if(request.local && request.share) share(request.text) else write(request.text)}
        }
        return request.serial
    }
}
