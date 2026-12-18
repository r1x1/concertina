package io.github.r1x1.concertina

/** Null means the existing interactive or read-only terminal owns the screen. */
internal enum class RecoveryKind { RESTORING, RECONNECTING, WAITING, SERVER_OFFLINE, OFFLINE, COLD, NEW_SESSION, ENDED, ERROR }

internal fun canRetryServer(phase: String, retryAtMs: Long, now: Long = System.currentTimeMillis()) =
    phase == "error" || phase == "offline" || retryAtMs > now

internal fun recoveryKind(
    state: AppState,
    requested: Boolean,
    network: Boolean?,
    hasFrame: Boolean,
    openingSession: Boolean,
    ended: Boolean,
    restoringPane: Boolean,
): RecoveryKind? = when {
    state.phase == "preview" -> null
    !state.connected && !requested -> null
    (!state.connected || state.restoringStream) && network == false -> RecoveryKind.OFFLINE
    state.phase == "error" -> RecoveryKind.ERROR
    state.phase == "offline" -> RecoveryKind.SERVER_OFFLINE
    !state.connected && state.retryAtMs > 0 -> RecoveryKind.WAITING
    !state.connected && state.uncertainInput != null -> RecoveryKind.RECONNECTING
    !state.connected -> if (hasFrame) RecoveryKind.RESTORING else RecoveryKind.COLD
    openingSession -> RecoveryKind.NEW_SESSION
    ended && state.selectedSession.isBlank() -> RecoveryKind.ENDED
    state.restoringStream -> RecoveryKind.RESTORING
    restoringPane && !hasFrame -> RecoveryKind.COLD
    else -> null
}

/** Maximum time to cover a reconnect or a transient desktop grid with the phone's last frame. */
internal fun restorePreviewMillis(
    recovery: RecoveryKind?, frame: TerminalScreen?, ready: Boolean,
    controlled: Boolean, layout: TerminalDisplayLayout,
): Long = when {
    frame == null -> 0
    recovery == RecoveryKind.RESTORING -> 1_200
    recovery != null || !ready -> 0
    controlled && layout.hasScreen && layout.columns == frame.columns && layout.rows == frame.rows -> 0
    else -> 350
}

internal fun retrySeconds(deadline: Long, now: Long): Int =
    ((deadline - now).coerceIn(0L, 60_000L) + 999L).div(1000L).toInt()

internal data class RecoveryPane(
    val kind: RecoveryKind,
    val server: String,
    val session: String,
    val title: String,
    val directory: String,
    val lastUpdate: Long,
    val retryAt: Long,
    val uncertain: Boolean,
    val error: String,
) {
    val blank get() = kind == RecoveryKind.NEW_SESSION || kind == RecoveryKind.COLD || kind == RecoveryKind.ENDED
    val heading get() = when (kind) {
        RecoveryKind.OFFLINE -> "Waiting for network"
        RecoveryKind.WAITING -> "Can’t reach $server"
        RecoveryKind.SERVER_OFFLINE -> "Server offline"
        RecoveryKind.COLD -> "Connecting to $server"
        RecoveryKind.NEW_SESSION -> "Starting a session"
        RecoveryKind.ENDED -> "Session ended"
        RecoveryKind.ERROR -> "Connection error"
        else -> "Reconnecting to $server"
    }
    fun description(seconds: Int): String = when (kind) {
        RecoveryKind.OFFLINE -> "Your phone needs a network connection to reach $server."
        RecoveryKind.SERVER_OFFLINE -> "Couldn’t reach $server after 5 retries. You can try again now or reopen the app later."
        RecoveryKind.COLD -> if (session.isBlank()) "Opening your last session." else "Opening your last session, $session."
        RecoveryKind.NEW_SESSION -> "Opening a new shell on $server."
        RecoveryKind.ENDED -> "${session.ifBlank { "Your session" }} closed on $server. Choose another session or start a new one."
        RecoveryKind.ERROR -> error.ifBlank { "Couldn’t open this terminal." }
        else -> if (seconds > 0) {
            val whenText = "$seconds ${if (seconds == 1) "second" else "seconds"}"
            if (uncertain) "Next connection attempt in $whenText." else "Trying again in $whenText."
        } else "Trying to reach the server now…"
    }
}
