package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class ConnectionRecoveryTest {
    private fun kind(state: AppState, frame: Boolean = true, network: Boolean? = true,
                     opening: Boolean = false, ended: Boolean = false, restoring: Boolean = false) =
        recoveryKind(state, true, network, frame, opening, ended, restoring)

    @Test fun separateRestoresOutagesAndWorkspaceOperations() {
        val lost = AppState(phase = "reconnecting")
        val connected = AppState(phase = "connected")
        assertEquals(RecoveryKind.RESTORING, kind(lost))
        assertEquals(RecoveryKind.RESTORING, kind(connected.copy(restoringStream = true)))
        assertEquals(RecoveryKind.RECONNECTING, kind(lost.copy(retryAtMs = 123)))
        assertEquals(RecoveryKind.OFFLINE, kind(lost.copy(retryAtMs = 123), network = false))
        assertEquals(RecoveryKind.COLD, kind(lost, frame = false))
        assertEquals(RecoveryKind.COLD, kind(connected, frame = false, restoring = true))
        assertEquals(RecoveryKind.NEW_SESSION, kind(connected, opening = true, ended = true))
        assertEquals(RecoveryKind.ENDED, kind(connected, ended = true))
        assertNull(kind(connected.copy(creating = true)))
        assertNull(kind(connected.copy(controlled = true), network = false))
        assertNull(kind(connected.copy(selectedSession = "elsewhere"), ended = true))
        assertNull(recoveryKind(lost, false, true, true, false, false, false))
    }

    @Test fun retryCopyTracksTheRealDeadlineAndNeverSuggestsAnInputReplay() {
        val panel = RecoveryPane(RecoveryKind.RECONNECTING, "Studio", "Atlas", "Shell", "", 0, 9000, false, "")
        assertEquals("Trying again in 8 seconds.", panel.description(8))
        assertEquals("Trying again in 1 second.", panel.description(1))
        assertEquals("Trying to reach the server now…", panel.description(0))
        assertEquals("Next connection attempt in 3 seconds.", panel.copy(uncertain = true).description(3))
        val failed = AppState(phase = "error")
        assertEquals(RecoveryKind.OFFLINE, kind(failed, network = false))
        assertEquals(RecoveryKind.ERROR, kind(failed))
        assertNull(kind(AppState(phase = "preview")))
    }

    @Test fun unconfirmedInputIsSeparateFromRetryAndSurvivesAHandshake() {
        val state = AppState.parse("""{"phase":"reconnecting","retryAtMs":9000,"uncertainInput":42}""")
        assertEquals(42L, state.uncertainInput)
        assertEquals(8, retrySeconds(state.retryAtMs, 1001))
        assertEquals(1, retrySeconds(state.retryAtMs, 8999))
        assertEquals(0, retrySeconds(state.retryAtMs, 9001))
        assertEquals(RecoveryKind.RECONNECTING, kind(state.copy(retryAtMs = 0)))
        assertNull(kind(state.copy(phase = "connected")))
        assertNull(AppState.parse("""{"uncertainInput":null}""").uncertainInput)
        assertNull(AppState.parse("{}").uncertainInput)
    }
}
