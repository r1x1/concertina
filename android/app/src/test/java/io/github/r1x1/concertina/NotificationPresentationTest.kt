package io.github.r1x1.concertina

import android.app.Notification
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class NotificationPresentationTest {
    private val studio = ServerProfile.create("Studio Mac", "https://studio.example", "studio")
    private val build = ServerProfile.create("Build server", "https://build.example", "build")

    private fun record(
        state: String = "blocked",
        kind: String = "",
        title: String = "Refactor auth middleware",
        message: String = "",
        app: String = "claude",
        sessionLabel: String = "concertina",
        windowLabel: String = "api",
        blockLabel: String = "",
        id: String = "",
        progress: Int? = null,
        updatedAt: String = "2026-12-11T09:40:00Z",
    ): ActivityRecord {
        val json = JSONObject()
            .put("session", "s1")
            .put("sessionLabel", sessionLabel)
            .put("window", "w1")
            .put("windowLabel", windowLabel)
            .put("block", "b1")
            .put("blockLabel", blockLabel)
            .put("id", id)
            .put("app", app)
            .put("owner", app)
            .put("title", title)
            .put("message", message)
            .put("state", state)
            .put("kind", kind)
            .put("updatedAt", updatedAt)
            .put("attentionKey", "k:$state:$id")
            .put("attentionVersion", "v1")
        if (progress != null) json.put("progress", progress)
        return ActivityRecord.parse(json)!!
    }

    @Test fun approvalAlertPromotesServerToSubTextAndShowsPromptCollapsed() {
        val spec = TaskAlertSpec.from(
            studio,
            record(state = "blocked", kind = "permission", message = "Allow Bash: cargo test --workspace"),
        )
        assertEquals(BackgroundAlerts.ATTENTION_CHANNEL, spec.channelId)
        assertEquals("Approval · Refactor auth middleware", spec.title)
        assertEquals("Studio Mac · concertina", spec.subText)
        assertEquals("Allow Bash: cargo test --workspace", spec.collapsedText)
        assertTrue(spec.bigText.contains("Allow Bash: cargo test --workspace"))
        assertTrue(spec.bigText.contains("Tab: api · Claude Code"))
        assertFalse(spec.bigText.contains("Studio Mac · concertina"))
        assertEquals("Task needs approval", spec.publicTitle)
        assertEquals("Unlock to view command and open terminal", spec.publicText)
        assertEquals(NotificationAccents.AMBER, spec.accentColor)
        assertNotNull(spec.whenMillis)
        assertNull(spec.copyActionLabel)
        assertFalse(spec.markSeenOnSwipe)
    }

    @Test fun codexAttentionStripsPrefixAndUsesDisplayProgramName() {
        val stripped = TaskAlertSpec.from(
            studio,
            record(state = "blocked", title = "[!] Action Required | Migrate SQLite", app = "codex"),
        )
        assertEquals("Needs you · Migrate SQLite", stripped.title)
        assertEquals("Task needs your attention", stripped.publicTitle)

        val fallback = TaskAlertSpec.from(
            build,
            record(state = "blocked", kind = "auth", title = "", blockLabel = "cloudflared", app = "cloudflared", windowLabel = "window-deadbeef01"),
        )
        assertEquals("Sign in · Cloudflare", fallback.title)
        assertEquals("Sign-in required", fallback.publicTitle)
        assertFalse(fallback.bigText.contains("window-deadbeef01"))
    }

    @Test fun errorAndDoneUseDistinctChannelsLockCopyActionsAndSortPriority() {
        val blocked = TaskAlertSpec.from(studio, record(state = "blocked", kind = "question", updatedAt = "2026-12-11T09:38:00Z"))
        val failed = TaskAlertSpec.from(build, record(state = "error", message = "Exit 1: 3 tests failed", app = "python", updatedAt = "2026-12-11T09:39:00Z"))
        val done = TaskAlertSpec.from(studio, record(state = "done", message = "Updated 12 schemas", app = "codex", updatedAt = "2026-12-11T09:40:00Z"))

        assertEquals(BackgroundAlerts.ATTENTION_CHANNEL, failed.channelId)
        assertEquals(Notification.CATEGORY_ERROR, failed.category)
        assertEquals(NotificationAccents.RED, failed.accentColor)
        assertEquals("Task failed", failed.publicTitle)
        assertEquals("Copy error", failed.copyActionLabel)
        assertFalse(failed.markSeenOnSwipe)

        assertEquals(BackgroundAlerts.COMPLETION_CHANNEL, done.channelId)
        assertEquals(Notification.CATEGORY_STATUS, done.category)
        assertEquals(NotificationAccents.GREEN, done.accentColor)
        assertEquals("Task finished", done.publicTitle)
        assertEquals("Copy summary", done.copyActionLabel)
        assertTrue(done.markSeenOnSwipe)

        assertTrue("Blocked must sort ahead of Error", blocked.sortKey < failed.sortKey)
        assertTrue("Error must sort ahead of Done", failed.sortKey < done.sortKey)
    }

    @Test fun groupSummaryOrdersUrgentFirstAndNeverLeaksPrivateData() {
        assertNull(TaskGroupSummarySpec.from(listOf(studio to record(state = "done"))))

        val summary = TaskGroupSummarySpec.from(
            listOf(
                studio to record(state = "done", title = "Generate API types", message = "Updated 12 schemas"),
                build to record(state = "error", title = "Release pipeline", message = "3 tests failed"),
                studio to record(state = "blocked", kind = "permission", title = "Refactor auth", message = "Allow Bash"),
            ),
        )!!
        assertEquals(BackgroundAlerts.ATTENTION_CHANNEL, summary.channelId)
        assertEquals("2 need attention · 1 finished", summary.title)
        assertEquals("3 updates · 2 servers", summary.subText)
        assertEquals("2 need attention · 1 finished", summary.publicTitle)
        assertFalse(summary.publicTitle.contains("Studio"))
        assertTrue(summary.lines[0].startsWith("Approval"))
        assertTrue(summary.lines[1].startsWith("Failed"))
        assertTrue(summary.lines[2].startsWith("Finished"))
    }

    @Test fun monitorStatusCoversActiveIdleReconnectingAndOfflineStates() {
        val active = MonitorStatusSpec.from(
            listOf(
                MonitorServerSnapshot("Studio Mac", "connected", listOf(record(state = "working", title = "Refactor auth", progress = 64))),
                MonitorServerSnapshot("Build server", "connected", listOf(record(state = "blocked", kind = "permission", title = "Deploy"))),
            ),
            networkOnline = true,
        )
        assertEquals("1 working · 1 needs you", active.title)
        assertEquals("2 servers · live", active.subText)
        assertEquals(64, active.progress)
        assertEquals("64%", active.shortChip)
        assertTrue(active.showWorkspaceAction)
        assertFalse(active.showRetry)

        val idle = MonitorStatusSpec.from(
            listOf(
                MonitorServerSnapshot("Studio Mac", "connected", emptyList()),
                MonitorServerSnapshot("Build server", "connected", emptyList()),
            ),
            networkOnline = true,
        )
        assertEquals("All clear · Studio Mac, Build server", idle.title)
        assertEquals("2 online", idle.subText)
        assertEquals(NotificationAccents.GREEN, idle.accentColor)

        val degraded = MonitorStatusSpec.from(
            listOf(
                MonitorServerSnapshot("Studio Mac", "connected", emptyList()),
                MonitorServerSnapshot("Build server", "reconnecting", emptyList()),
            ),
            networkOnline = true,
        )
        assertEquals("Reconnecting · Build server", degraded.title)
        assertEquals("1 of 2 online", degraded.subText)
        assertFalse(degraded.showRetry)
        assertEquals(NotificationAccents.AMBER, degraded.accentColor)

        val offline = MonitorStatusSpec.from(
            listOf(
                MonitorServerSnapshot("Studio Mac", "reconnecting", emptyList()),
                MonitorServerSnapshot("Build server", "reconnecting", emptyList()),
            ),
            networkOnline = false,
        )
        assertEquals("Waiting for network", offline.title)
        assertEquals("Offline", offline.subText)
        assertFalse(offline.showRetry)
    }

    @Test fun monitorDistinguishesCountdownsStoppedServersAndActiveHandshakes() {
        val waiting = MonitorServerSnapshot("Studio", serverDisplayPhase("reconnecting", 9000), emptyList())
        val stopped = MonitorServerSnapshot("Build", "offline", emptyList())
        val countdown = MonitorStatusSpec.from(listOf(waiting), true)
        assertEquals("Waiting to retry · Studio", countdown.title)
        assertTrue(countdown.showRetry)
        val offline = MonitorStatusSpec.from(listOf(stopped), true)
        assertEquals("Server offline · Build", offline.title)
        assertEquals("Automatic retries stopped", offline.collapsedText)
        assertTrue(offline.showRetry)
        val mixed = MonitorStatusSpec.from(listOf(waiting, stopped), true)
        assertFalse(mixed.title.contains("Reconnecting"))
        assertEquals(listOf("Studio — Waiting to retry", "Build — Server offline"), mixed.lines)
        assertFalse(MonitorStatusSpec.from(listOf(stopped), false).showRetry)
    }

    @Test fun monitorHandoffKeepsTheCurrentRetryDeadlineAndCount() {
        val state = AppState.parse("""{"phase":"reconnecting","retryCount":4,"retryAtMs":9000}""")
        val feed = BackgroundAlerts.Feed("https://studio", emptyList(), false, state.phase, state.retryAtMs, state.retryCount)
        val recovery = feed.recovery(8000)!!
        assertEquals(4, recovery.getInt("retryCount"))
        assertEquals(1000L, recovery.getLong("delayMs"))
        assertEquals(0L, feed.recovery(9001)!!.getLong("delayMs"))
        assertEquals("offline", feed.copy(phase = "offline").recovery(0)!!.getString("phase"))
        assertNull(feed.copy(phase = "connected").recovery(0))
    }

    @Test fun temporaryLinksCannotBePersistedOrLaunchedFromANotification() {
        for (lifetime in listOf(ForwardLifetime.BROWSER,ForwardLifetime.CALLBACK)) {
            val item = PortForward("1","Studio","localhost",4567,phase = "active",address = "127.0.0.1:4567",
                route = RexHost("vm","Build"),lifetime = lifetime)
            val notice = PortForwardNotificationSpec.from(listOf(item))
            assertNull(notice.singleActive)
            assertEquals(lifetime.label,notice.subText)
            assertEquals(lifetime.limit,notice.collapsedText)
            assertTrue("Build" in notice.title)
            assertEquals("Stop",notice.stopLabel)
            assertThrows(IllegalStateException::class.java) { item.saved() }
        }
    }

    @Test fun portForwardSpecFixesPluralizationAndSurfacesActiveMappings() {
        val starting = PortForwardNotificationSpec.from(emptyList())
        assertEquals("Starting port forward…", starting.title)
        assertFalse(starting.collapsedText.contains("0 forwards"))

        val single = PortForwardNotificationSpec.from(
            listOf(PortForward("1", "Studio Mac", "127.0.0.1", 5173, phase = "active", address = "127.0.0.1:5174", localPort = 5174)),
        )
        assertEquals("Forwarding :5174 → Studio Mac :5173", single.title)
        assertEquals("Phone listener open", single.subText)
        assertEquals("http://127.0.0.1:5174 · Active", single.collapsedText)
        assertNotNull(single.singleActive)
        assertEquals("Stop", single.stopLabel)
        assertEquals(":5174", single.shortChip)

        val multi = PortForwardNotificationSpec.from(
            listOf(
                PortForward("1", "Studio Mac", "127.0.0.1", 3000, phase = "active", address = "127.0.0.1:3000", localPort = 3000),
                PortForward("2", "Build server", "127.0.0.1", 8080, phase = "reconnecting", address = "", localPort = 8080),
            ),
        )
        assertEquals("1 active · 1 reconnecting", multi.title)
        assertEquals("Reconnecting", multi.subText)
        assertNull(multi.singleActive)
        assertEquals("Stop all", multi.stopLabel)
        assertEquals(NotificationAccents.AMBER, multi.accentColor)
        assertEquals(2, multi.lines.size)
    }

    @Test fun transferByteFormattingProducesReadableSizesAndClampsProgress() {
        assertEquals("0 B", formatTransferBytes(0L))
        assertEquals("512 B", formatTransferBytes(512L))
        assertEquals("16 KB", formatTransferBytes(16L * 1024L))
        assertEquals("1.5 MB", formatTransferBytes(1536L * 1024L))
        assertEquals("1.50 GB", formatTransferBytes(1536L * 1024L * 1024L))
        assertEquals("1.4 MB / 3.3 MB", formatTransferProgress(1_468_006L, 3_460_301L))
        assertEquals("2.0 MB / 2.0 MB", formatTransferProgress(3_000_000L, 2L * 1024L * 1024L))
        assertEquals("", formatTransferProgress(0L, 0L))
    }
}
