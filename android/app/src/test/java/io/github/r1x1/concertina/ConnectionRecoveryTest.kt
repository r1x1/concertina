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
        assertEquals(RecoveryKind.WAITING, kind(lost.copy(retryAtMs = 123)))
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

    @Test fun onlyABriefRestoreWithACachedFrameCanDeferTheRecoveryPanel() {
        val frame = TerminalScreen(40, 24, null, null, -1, 0, emptyList())
        val layout = TerminalDisplayLayout()
        assertEquals(1_200L, restorePreviewMillis(RecoveryKind.RESTORING, frame, false, false, layout))
        assertEquals(0L, restorePreviewMillis(RecoveryKind.RESTORING, null, false, false, layout))
        for (kind in RecoveryKind.entries - RecoveryKind.RESTORING) {
            assertEquals(kind.name, 0L, restorePreviewMillis(kind, frame, false, false, layout))
        }
    }

    @Test fun previewCoversTheTemporaryDesktopGridAndReleasesAsSoonAsThePhoneGridIsLive() {
        val frame = TerminalScreen(40, 24, null, null, -1, 0, emptyList())
        val phone = TerminalDisplayLayout(hasScreen = true, columns = 40, rows = 24)
        assertEquals(350L, restorePreviewMillis(null, frame, true, false, phone))
        assertEquals(350L, restorePreviewMillis(null, frame, true, true, phone.copy(columns = 80)))
        assertEquals(350L, restorePreviewMillis(null, frame, true, true, phone.copy(rows = 12)))
        assertEquals(0L, restorePreviewMillis(null, frame, true, true, phone))
        assertEquals(0L, restorePreviewMillis(null, frame, false, false, phone))
        assertEquals(0L, restorePreviewMillis(null, null, true, false, phone))
    }

    @Test fun retryCopyTracksTheRealDeadlineAndNeverSuggestsAnInputReplay() {
        val panel = RecoveryPane(RecoveryKind.WAITING, "Studio", "Atlas", "Shell", "", 0, 9000, false, "")
        assertEquals("Can’t reach Studio", panel.heading)
        assertEquals("Trying again in 8 seconds.", panel.description(8))
        assertEquals("Trying again in 1 second.", panel.description(1))
        assertEquals("Trying to reach the server now…", panel.description(0))
        assertEquals("Next connection attempt in 3 seconds.", panel.copy(uncertain = true).description(3))
        val failed = AppState(phase = "error")
        assertEquals(RecoveryKind.OFFLINE, kind(failed, network = false))
        assertEquals(RecoveryKind.ERROR, kind(failed))
        assertNull(kind(AppState(phase = "preview")))
    }

    @Test fun stoppedServerStaysRequestedAndOffersRetryWithoutACountdown() {
        val stopped = AppState.parse("""{"phase":"offline","retryAtMs":null,"uncertainInput":42}""")
        assertEquals(RecoveryKind.SERVER_OFFLINE, kind(stopped))
        assertEquals(RecoveryKind.OFFLINE, kind(stopped, network = false))
        val panel = RecoveryPane(kind(stopped)!!, "Studio", "", "", "", 0, 0, true, "")
        assertEquals("Server offline", panel.heading)
        assertTrue(panel.description(0).contains("5 retries"))
        assertTrue(ServerStatus(stopped.phase).maintained)
        assertEquals("Server offline", ServerStatus(stopped.phase).label)
        assertTrue(canRetryServer(stopped.phase, stopped.retryAtMs))
        assertFalse(canRetryServer("disconnected", 0))
        assertFalse(canRetryServer("reconnecting", 0))
        assertEquals("Waiting to retry", ServerStatus("reconnecting", retryAtMs = 9000).label)
        assertEquals("Reconnecting…", ServerStatus("reconnecting").label)
        assertTrue(canRetryServer("reconnecting", 9000, 8999))
        assertFalse(canRetryServer("reconnecting", 9000, 9000))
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
