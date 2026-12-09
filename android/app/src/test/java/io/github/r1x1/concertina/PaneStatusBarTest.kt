package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class PaneStatusBarTest {
    @Test fun compactPathKeepsShortPathsAndPreservesTailForDeepPaths() {
        assertEquals("", formatCompactPath("   "))
        assertEquals("/", formatCompactPath("/"))
        assertEquals("~", formatCompactPath("~"))
        assertEquals("~/repos/concertina", formatCompactPath("~/repos/concertina/"))
        assertEquals(
            "~/…/android/app",
            formatCompactPath("~/workspace/projects/concertina/android/app", maxChars = 24),
        )
        assertEquals(
            "/…/concertina",
            formatCompactPath("/var/lib/containers/storage/overlay/concertina", maxChars = 16),
        )
    }

    @Test fun statusPrioritizesConnectionAndActivityOverReadOnlyAndIdle() {
        val offline = resolvePaneStatusModel(
            phase = "reconnecting",
            networkAvailable = false,
            ready = false,
            controlled = false,
            paneStatus = null,
            directory = "~/repos/concertina",
            sessionLabel = "Work",
            title = "fish",
        )
        assertEquals("Offline", offline.statusLabel)
        assertEquals(PaneStatusTone.WARNING, offline.statusTone)
        assertFalse(offline.spinning)
        assertEquals("~/repos/concertina", offline.contextLabel)
        assertTrue(offline.contextMono)

        val reconnecting = resolvePaneStatusModel(
            phase = "reconnecting",
            networkAvailable = true,
            ready = false,
            controlled = false,
            paneStatus = null,
            directory = "",
            sessionLabel = "Work",
            title = "fish",
        )
        assertEquals("Reconnecting", reconnecting.statusLabel)
        assertEquals(PaneStatusTone.ACTIVE, reconnecting.statusTone)
        assertTrue(reconnecting.spinning)
        assertEquals("Work", reconnecting.contextLabel)
        assertFalse(reconnecting.contextMono)

        val working = resolvePaneStatusModel(
            phase = "connected",
            networkAvailable = true,
            ready = true,
            controlled = true,
            paneStatus = PaneTileStatus(ActivityState.WORKING, "Working", null, busy = true, unread = 0, terminalProgress = null),
            directory = "~/repos/concertina",
            sessionLabel = "Work",
            title = "claude",
        )
        assertEquals("Working", working.statusLabel)
        assertEquals(PaneStatusTone.ACTIVE, working.statusTone)
        assertTrue(working.pulsing)
        assertNull(working.progress)

        val determinate = resolvePaneStatusModel(
            phase = "connected",
            networkAvailable = true,
            ready = true,
            controlled = true,
            paneStatus = PaneTileStatus(
                ActivityState.WORKING,
                "Working · 64%",
                progress = 64,
                busy = false,
                unread = 0,
                terminalProgress = TerminalProgress("set", 64),
            ),
            directory = "~/repos/concertina",
            sessionLabel = "Work",
            title = "cargo",
        )
        assertEquals("Working · 64%", determinate.statusLabel)
        assertEquals(64, determinate.progress)
        assertFalse(determinate.pulsing)

        val readOnly = resolvePaneStatusModel(
            phase = "connected",
            networkAvailable = true,
            ready = true,
            controlled = false,
            paneStatus = PaneTileStatus(ActivityState.IDLE, "", null, busy = false, unread = 0, terminalProgress = null),
            directory = "~/repos/concertina",
            sessionLabel = "Work",
            title = "fish",
        )
        assertEquals("Read-only", readOnly.statusLabel)
        assertEquals(PaneStatusTone.NEUTRAL, readOnly.statusTone)

        val idle = resolvePaneStatusModel(
            phase = "connected",
            networkAvailable = true,
            ready = true,
            controlled = true,
            paneStatus = PaneTileStatus(ActivityState.IDLE, "", null, busy = false, unread = 0, terminalProgress = null),
            directory = "",
            sessionLabel = "Shell",
            title = "Shell",
        )
        assertEquals("", idle.statusLabel)
        assertEquals("", idle.contextLabel)
        assertFalse(idle.hasSecondaryLine)
    }
}
