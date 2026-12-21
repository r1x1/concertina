package io.github.r1x1.concertina

import android.app.Application
import android.os.SystemClock
import android.util.Base64
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SessionSwipeIntegrationTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test fun keyboardToggleLongPressOpensTheThreeSettingsScreens() {
        val store = ViewModelStore()
        val preferenceName = "keyboard-menu-${System.nanoTime()}"
        Peer().use { peer ->
            val profile = ServerProfile.create("Loopback", peer.endpoint, "keyboard-menu-peer")
            app.getSharedPreferences(preferenceName, 0).edit()
                .putString("servers", SavedServers.encode(listOf(profile)))
                .putStringSet("connected_servers", setOf(profile.id)).commit()
            try {
                val model = ui.runOnUiThread {
                    WindowCompat.setDecorFitsSystemWindows(ui.activity.window, false)
                    @Suppress("DEPRECATION")
                    ui.activity.window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                    RexModel(app, preferenceName).also { store.put("keyboard-menu", it); it.openFocusedPane = true }
                }
                val client = model.activeClient
                ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) { ConcertinaApp(model) } }
                ui.waitUntil(15_000) { ui.runOnUiThread { client.hasScreen && client.chromeState.value.controlled } }
                val showKeyboard = ui.onNodeWithContentDescription("Show keyboard")
                val hideKeyboard = ui.onNodeWithContentDescription("Hide keyboard")
                val editToolbar = ui.onNodeWithText("Edit toolbar")
                val ctrlShortcuts = ui.onNodeWithText("Ctrl shortcuts")
                val fnMacros = ui.onNodeWithText("Macros")

                showKeyboard.performTouchInput { longClick() }
                showKeyboard.assertIsDisplayed()
                editToolbar.assertIsDisplayed()
                ctrlShortcuts.assertIsDisplayed()
                fnMacros.assertIsDisplayed()
                pressBack()
                editToolbar.assertDoesNotExist()
                showKeyboard.performTouchInput { longClick() }
                editToolbar.performClick()
                ui.onNodeWithText("Keyboard toolbar").assertIsDisplayed()
                ui.onNodeWithContentDescription("Close keyboard toolbar").performClick()

                showKeyboard.performTouchInput { click() }
                ui.waitUntil(7_000) {
                    ui.onAllNodesWithContentDescription("Hide keyboard").fetchSemanticsNodes().isNotEmpty()
                }
                hideKeyboard.performTouchInput { longClick() }
                hideKeyboard.assertIsDisplayed()
                ctrlShortcuts.performClick()
                ui.onNodeWithContentDescription("Save Ctrl shortcuts").assertIsDisplayed()
                pressBack()
                ui.waitUntil(7_000) {
                    ui.onAllNodesWithContentDescription("Show keyboard").fetchSemanticsNodes().isNotEmpty()
                }

                showKeyboard.performTouchInput { longClick() }
                ui.onNodeWithText("Fn menu").performClick()
                ui.onNodeWithText("Add section").assertIsDisplayed()
                ui.onNodeWithContentDescription("Close Fn menu").performClick()
                showKeyboard.performTouchInput { longClick() }
                fnMacros.performClick()
                ui.onNodeWithText("Add macro").assertIsDisplayed()
                ui.onNodeWithContentDescription("Close macros").performClick()
                showKeyboard.assertIsDisplayed()
            } finally {
                ui.runOnUiThread { store.clear() }
                app.deleteSharedPreferences(preferenceName)
            }
        }
    }

    @Test fun heldModifiersAffectJoystickUntilTheModifierFingerLifts() {
        val store = ViewModelStore()
        val preferenceName = "toolbar-chord-${System.nanoTime()}"
        Peer().use { peer ->
            val profile = ServerProfile.create("Loopback", peer.endpoint, "toolbar-peer")
            app.getSharedPreferences(preferenceName, 0).edit()
                .putString("servers", SavedServers.encode(listOf(profile)))
                .putStringSet("connected_servers", setOf(profile.id))
                .putString("keyboard_toolbar", ToolbarLayout.encode(listOf(ToolbarRow("row", listOf("control", "alt", "shift", "arrows")))))
                .commit()
            try {
                val model = ui.runOnUiThread {
                    RexModel(app, preferenceName).also { store.put("toolbar", it); it.openFocusedPane = true }
                }
                val client = model.activeClient
                ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) { ConcertinaApp(model) } }
                ui.waitUntil(15_000) { ui.runOnUiThread { client.hasScreen && client.chromeState.value.controlled } }
                fun centerOf(label: String) = ui.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot.center
                val stick = centerOf("Arrow keys")
                val expected = mutableListOf<String>()
                for ((label, modifier) in listOf("Shift" to 2, "Alt" to 3, "Control" to 5)) {
                    val key = centerOf(label)
                    ui.onRoot().performTouchInput {
                        val left = Offset(-32.dp.toPx(), 0f)
                        down(0, key)
                        down(1, stick)
                        moveTo(1, stick + left)
                        moveTo(1, stick)
                        moveTo(1, stick + left)
                        moveTo(1, stick)
                        up(0)
                        moveTo(1, stick + left)
                        up(1)
                    }
                    expected += listOf("\u001b[1;${modifier}D", "\u001b[1;${modifier}D", "\u001b[D")
                    ui.waitUntil(5_000) { peer.keyInputs.size >= expected.size }
                    val keys = peer.keyInputs.map { it.getJSONObject("event").getJSONObject("payload").getString("text") }
                    assertEquals(expected, keys)
                    ui.runOnIdle { assertFalse(client.shiftModifier || client.altModifier || client.controlModifier) }
                }
            } finally {
                ui.runOnUiThread { store.clear() }
                app.deleteSharedPreferences(preferenceName)
            }
        }
    }

    @Test fun fnMacroSendsOneUnmodifiedSequenceToTheControlledPane() {
        val store = ViewModelStore()
        val preferenceName = "fn-macro-${System.nanoTime()}"
        val prefs = app.getSharedPreferences(preferenceName, 0)
        val macro = FnMacroConfig.defaults.first()
        Peer().use { peer ->
            val profile = ServerProfile.create("Loopback", peer.endpoint, "macro-peer")
            prefs.edit().putString("servers", SavedServers.encode(listOf(profile)))
                .putStringSet("connected_servers", setOf(profile.id))
                .putString("fn_menu", FnMenuLayout.encode(listOf(FnMenuSection("m", "Macros", listOf("macro:claude")))))
                .putString("fn_macros", FnMacroConfig.encode(listOf(macro))).commit()
            try {
                val model = ui.runOnUiThread {
                    RexModel(app, preferenceName).also { store.put("macro", it); it.openFocusedPane = true }
                }
                val client = model.activeClient
                ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) { ConcertinaApp(model) } }
                ui.waitUntil(15_000) { ui.runOnUiThread { client.hasScreen && client.chromeState.value.controlled } }
                ui.runOnIdle {
                    client.macroForTarget(macro, "stale-pane")
                    client.toggleAlt()
                    client.toggleShift()
                }
                ui.onNodeWithContentDescription("More terminal keys").performClick()
                ui.onNodeWithText(macro.label).performClick()
                ui.waitUntil(5_000) { peer.keyInputs.isNotEmpty() }
                val input = peer.keyInputs.single()
                assertEquals(First, input.getString("session_id"))
                assertEquals(SharedBlock, input.getString("block_id"))
                val event = input.getJSONObject("event")
                assertEquals("key", event.getString("type"))
                assertEquals("claude\r", event.getJSONObject("payload").getString("text"))
            } finally {
                ui.runOnUiThread { store.clear() }
                app.deleteSharedPreferences(preferenceName)
            }
        }
    }

    @Test fun notificationAndActivityOpenTheLiveTerminalDirectly() {
        val store = ViewModelStore()
        val preferenceName = "alert-navigation-${System.nanoTime()}"
        Peer(reportTask = true).use { peer ->
            val profile = ServerProfile.create("Loopback", peer.endpoint, "alert-peer")
            app.getSharedPreferences(preferenceName, 0).edit()
                .putString("servers", SavedServers.encode(listOf(profile)))
                .putStringSet("connected_servers", emptySet()).commit()
            try {
                val model = ui.runOnUiThread {
                    RexModel(app, preferenceName).also {
                        store.put("alerts", it)
                        it.openAlert(AlertDestination(profile.id, profile.endpoint, Second, SharedBlock))
                        it.windowFocusChanged(true)
                    }
                }
                val client = model.activeClient
                ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) { ConcertinaApp(model) } }

                // Both sessions have the same block ID. Check the actual terminal frame.
                fun awaitTerminal(session: String, marker: String) {
                    ui.waitUntil(30_000) {
                        ui.runOnUiThread {
                            !model.activityOpen && !client.navigationRequest.pending &&
                                client.chromeState.value.selectedSession == session &&
                                terminalViews().any { it.interactive && it.screen?.visibleText()?.contains(marker) == true }
                        }
                    }
                    ui.onNodeWithContentDescription("Terminal actions").assertIsDisplayed()
                }
                awaitTerminal(Second, "SECOND_SESSION")
                ui.onNodeWithContentDescription("Workspace browser").performClick()
                ui.onNodeWithText("Activity").performClick()
                ui.waitUntil(20_000) { client.state.value.activity.any { it.title == "Check deployment" } }
                ui.onNodeWithText("Check deployment").performClick()
                awaitTerminal(First, "FIRST_SESSION")
                ui.runOnIdle {
                    model.openAlert(AlertDestination(profile.id, profile.endpoint, "ended", SharedBlock))
                    assertEquals("Session ended", model.appNotice?.title)
                    model.openAlert(AlertDestination(profile.id, "https://stale.test", First, SharedBlock))
                    assertEquals("Server unavailable", model.appNotice?.title)
                    assertFalse(client.navigationRequest.pending)
                }
            } finally {
                ui.runOnUiThread { store.clear(); app.deleteSharedPreferences(preferenceName) }
            }
        }
    }

    @Test fun sessionEdgesUseTheRealRouteAndNeverReuseTheOtherSessionsFrame() {
        val store = ViewModelStore()
        val preferenceName = "session-swipe-${System.nanoTime()}"
        val prefs = app.getSharedPreferences(preferenceName, 0)
        Peer().use { peer ->
            val profile = ServerProfile.create("Loopback", peer.endpoint, "swipe-peer")
            prefs.edit().putString("servers", SavedServers.encode(listOf(profile)))
                .putStringSet("connected_servers", setOf(profile.id)).commit()
            try {
                val model = ui.runOnUiThread { RexModel(app, preferenceName).also { store.put("swipe", it) } }
                val client = model.activeClient
                ui.waitUntil(15_000) { client.terminal.value?.visibleText()?.contains("FIRST_SESSION") == true }
                ui.runOnIdle {
                    val origin = client.chromeState.value
                    val firstDestination = adjacentSessionPane(origin.sessions, First, expectedCatalog(), 1)!!
                    assertNull(origin.paneCatalog)
                    assertFalse("A missing catalog must reject the guessed destination",
                        model.openSessionSwipe(client, First to SharedBlock, firstDestination))
                    assertEquals(1, peer.attachedSessions().size)
                    model.openFocusedPane = true
                }
                ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) { ConcertinaApp(model) } }
                ui.waitUntil(15_000) {
                    val state = client.chromeState.value
                    adjacentSessionPane(state.sessions, First, state.paneCatalog, 1)?.session?.id == Second &&
                        ui.runOnUiThread { terminalViews().any { it.interactive && it.onPaneDragEnd != null } }
                }
                ui.runOnIdle {
                    val state = client.chromeState.value
                    val destination = adjacentSessionPane(state.sessions, First, state.paneCatalog, 1)!!
                    assertTrue(model.moveSession(profile, Second, First))
                    assertFalse("A saved forward gesture must not reverse direction after a reorder",
                        model.openSessionSwipe(client, First to SharedBlock, destination))
                    assertTrue(model.moveSession(profile, First, Second))
                    assertFalse("A callback from an old origin cannot commit a new navigation",
                        model.openSessionSwipe(client, First to "removed-pane", destination))
                    assertFalse(client.navigationRequest.pending)
                }

                val originalHistory = ui.runOnIdle { model.lastSessionKey }
                for (change in TargetChange.entries) {
                    val attachCount = peer.attachedSessions().size
                    val detachCount = peer.detachedSessions().size
                    val streamCount = peer.dataSessions().size
                    peer.changeNextAttach(change)
                    ui.runOnIdle { swipe(1) }
                    ui.waitUntil(15_000) {
                        ui.runOnUiThread {
                            peer.attachedSessions().size > attachCount && !client.navigationRequest.pending &&
                                client.chromeState.value.error.contains(change.error) &&
                                terminalViews().any { it.interactive && it.onPaneDragEnd != null }
                        }
                    }
                    ui.runOnIdle {
                        val state = client.chromeState.value
                        assertEquals(First, state.selectedSession)
                        assertEquals(SharedBlock, state.selectedBlock)
                        assertEquals(originalHistory, model.lastSessionKey)
                        assertTrue("Rejected switch should retain control of the source pane", state.controlled)
                        assertTrue(terminalViews().single { it.interactive }.screen!!.visibleText().contains("FIRST_SESSION"))
                        assertEquals("The existing terminal stream should remain open", streamCount, peer.dataSessions().size)
                        assertEquals("The source pane must stay owned", 0, peer.disownedSessions().size)
                        val expectedDetaches = if (change == TargetChange.ATTACH_FAILED) emptyList() else listOf(Second)
                        assertEquals(expectedDetaches, peer.detachedSessions().drop(detachCount))
                    }
                }

                fun cross(from: String, to: String, step: Int, marker: String, oldMarker: String) {
                    val before = client.displayLayout.value.target
                    val historyBefore = ui.runOnIdle { model.lastSessionKey }
                    peer.holdReply("session.attach", to)
                    peer.holdFrame(to)
                    ui.runOnIdle { swipe(step) }
                    ui.waitUntil(10_000) { peer.hasHeldReply() }
                    ui.runOnIdle {
                        assertEquals(from, client.chromeState.value.selectedSession)
                        assertEquals(to, client.navigationRequest.session)
                        assertEquals(SharedBlock, client.navigationRequest.block)
                        assertTrue(client.navigationRequest.pending)
                        assertTrue("An old frame must never stay interactive while its shared pane ID is pending",
                            terminalViews().none { it.interactive })
                        val state = client.chromeState.value
                        val target = adjacentSessionPane(state.sessions, from, expectedCatalog(), step)!!
                        assertFalse("A callback from the departing session must not replace the visible destination",
                            model.openSessionSwipe(client, from to SharedBlock, target))
                    }
                    peer.releaseReply()
                    ui.waitUntil(10_000) {
                        client.chromeState.value.selectedSession == to && peer.hasHeldFrame()
                    }
                    ui.runOnIdle {
                        assertTrue("The selected block ID alone cannot complete navigation", client.navigationRequest.pending)
                        assertEquals(historyBefore, model.lastSessionKey)
                        assertTrue(terminalViews().none { it.interactive })
                    }
                    peer.releaseFrame()
                    ui.waitUntil(15_000) {
                        ui.runOnUiThread {
                            val focused = terminalViews().singleOrNull { it.interactive }
                            assertFalse(focused?.screen?.visibleText()?.contains(oldMarker) == true)
                            client.chromeState.value.selectedSession == to &&
                                !client.navigationRequest.pending &&
                                focused?.onPaneDragEnd != null && focused.screen?.visibleText()?.contains(marker) == true
                        }
                    }
                    ui.runOnIdle {
                        assertEquals(profile.id, model.activeServerId)
                        assertEquals(sessionKey(profile.id, from), model.lastSessionKey)
                        assertEquals(SharedBlock, client.chromeState.value.selectedBlock)
                        assertNotEquals(before, client.displayLayout.value.target)
                        val focused = terminalViews().single { it.interactive }
                        assertFalse(focused.screen!!.visibleText().contains(oldMarker))
                    }
                }

                cross(First, Second, 1, "SECOND_SESSION", "FIRST_SESSION")
                cross(Second, First, -1, "FIRST_SESSION", "SECOND_SESSION")
                assertEquals(listOf(First) + List(TargetChange.entries.size + 1) { Second } + First, peer.attachedSessions())
                assertEquals(listOf(First, Second, First), peer.dataSessions())
                assertTrue("The edge watch should gather topology", peer.labels.contains("concertina-android-pane-catalog"))
                assertFalse("The edge watch must not fetch terminal thumbnails",
                    peer.labels.contains("concertina-android-preview"))
            } finally {
                ui.runOnUiThread { store.clear(); app.deleteSharedPreferences(preferenceName) }
            }
        }
    }

    @Test fun aSessionPullCanRecoverAnIncompleteCatalogWithoutLeavingThePane() {
        val store = ViewModelStore()
        val preferenceName = "retry-swipes-${System.nanoTime()}"
        Peer().use { peer ->
            peer.failSecondView = true
            val profile = ServerProfile.create("Loopback", peer.endpoint, "retry-peer")
            app.getSharedPreferences(preferenceName, 0).edit()
                .putString("servers", SavedServers.encode(listOf(profile)))
                .putStringSet("connected_servers", setOf(profile.id)).commit()
            try {
                val model = ui.runOnUiThread {
                    RexModel(app, preferenceName).also { store.put("swipe", it); it.openFocusedPane = true }
                }
                val client = model.activeClient
                ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) { ConcertinaApp(model) } }
                ui.waitUntil(15_000) {
                    val state = client.chromeState.value
                    state.paneCatalog?.partial == true && !state.paneCatalogLoading &&
                        ui.runOnUiThread { terminalViews().any { it.interactive && it.onPaneDragEnd != null } }
                }
                val attempts = peer.labels.count { it == "concertina-android-pane-catalog" }
                ui.onRoot().performTouchInput { swipeRight() }
                ui.runOnIdle { assertTrue(model.terminalNotice.isEmpty()) }
                peer.failSecondView = false
                ui.onRoot().performTouchInput { swipeLeft() }
                ui.waitUntil(5_000) { client.chromeState.value.paneCatalog?.swipeTabs(Second)?.size == 1 }
                ui.runOnIdle {
                    assertFalse(client.navigationRequest.pending)
                    assertEquals(First, client.chromeState.value.selectedSession)
                    assertEquals(listOf(First), peer.attachedSessions())
                    assertEquals(attempts + 1, peer.labels.count { it == "concertina-android-pane-catalog" })
                }
                ui.onRoot().performTouchInput { swipeLeft() }
                ui.waitUntil(10_000) {
                    client.chromeState.value.selectedSession == Second &&
                        ui.runOnUiThread { !client.navigationRequest.pending }
                }
            } finally {
                ui.runOnUiThread { store.clear(); app.deleteSharedPreferences(preferenceName) }
            }
        }
    }

    @Test fun swipesContinueThroughAnUnattachedSessionAndAWaitingTerminal() {
        val store = ViewModelStore()
        val preferenceName = "loading-swipes-${System.nanoTime()}"
        Peer(extraTab = true).use { peer ->
            val profile = ServerProfile.create("Loopback", peer.endpoint, "loading-peer")
            app.getSharedPreferences(preferenceName, 0).edit()
                .putString("servers", SavedServers.encode(listOf(profile)))
                .putStringSet("connected_servers", setOf(profile.id)).commit()
            try {
                val model = ui.runOnUiThread {
                    RexModel(app, preferenceName).also { store.put("swipe", it); it.openFocusedPane = true }
                }
                val client = model.activeClient
                ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) { ConcertinaApp(model) } }
                ui.waitUntil(15_000) {
                    client.chromeState.value.paneCatalog?.swipeTabs(Second)?.size == 2 &&
                        ui.runOnUiThread { terminalViews().any { it.interactive && it.onPaneDragEnd != null } }
                }
                val history = ui.runOnIdle { model.lastSessionKey }
                // Reverse before attachment, while both sessions still name the same block.
                for (change in listOf(null, TargetChange.MINIMIZED)) {
                    peer.holdReply("session.attach", Second)
                    ui.runOnIdle { swipe(1) }
                    ui.waitUntil(10_000) { peer.hasHeldReply() }
                    if (change != null) peer.changeNextAttach(change)
                    ui.onRoot().performTouchInput { swipeRight() }
                    ui.runOnIdle {
                        assertEquals(First, client.navigationRequest.session)
                        assertTrue(terminalViews().none { it.interactive })
                    }
                    peer.releaseReply()
                    ui.waitUntil(10_000) {
                        ui.runOnUiThread { !client.navigationRequest.pending && terminalViews().any { it.interactive } }
                    }
                    ui.runOnIdle {
                        val state = client.chromeState.value
                        assertEquals(First, state.selectedSession)
                        if (change == null) assertTrue(state.error.isBlank()) else assertTrue(state.error.contains(change.error))
                        assertFalse(First in peer.detachedSessions())
                        assertEquals(history, model.lastSessionKey)
                    }
                }

                // Continue to the next tab before attachment, then back before its frame.
                peer.holdReply("session.attach", Second)
                ui.runOnIdle { swipe(1) }
                ui.waitUntil(10_000) { peer.hasHeldReply() }
                ui.onRoot().performTouchInput { swipeLeft() }
                ui.runOnIdle {
                    assertEquals(First, client.chromeState.value.selectedSession)
                    assertEquals(Second, client.navigationRequest.session)
                    assertEquals(ExtraBlock, client.navigationRequest.block)
                    assertTrue(terminalViews().none { it.interactive })
                }
                peer.holdFrame(Second)
                peer.releaseReply()
                ui.waitUntil(10_000) { peer.hasHeldFrame() && client.chromeState.value.selectedBlock == ExtraBlock }
                ui.runOnIdle {
                    assertTrue(client.navigationRequest.pending)
                    assertEquals(history, model.lastSessionKey)
                }
                ui.onRoot().performTouchInput { swipeRight() }
                ui.waitUntil(10_000) {
                    ui.runOnUiThread {
                        !client.navigationRequest.pending && client.chromeState.value.selectedBlock == SharedBlock &&
                            terminalViews().singleOrNull { it.interactive }?.screen?.visibleText()?.contains("SECOND_SESSION") == true
                    }
                }
                ui.runOnIdle {
                    assertEquals(Second, client.chromeState.value.selectedSession)
                    assertEquals(sessionKey(profile.id, First), model.lastSessionKey)
                    assertTrue(peer.keyInputs.isEmpty())
                }

                // Back across both boundaries while the first tab's data connection is still blocked.
                ui.onRoot().performTouchInput { swipeLeft() }
                ui.waitUntil(10_000) {
                    ui.runOnUiThread {
                        client.chromeState.value.selectedBlock == ExtraBlock && !client.navigationRequest.pending &&
                            terminalViews().any { it.interactive }
                    }
                }
                peer.holdReply("data.connect", Second)
                ui.onRoot().performTouchInput { swipeRight() }
                ui.waitUntil(10_000) { peer.hasHeldReply() }
                ui.onRoot().performTouchInput { swipeRight() }
                ui.runOnIdle {
                    assertEquals(First, client.navigationRequest.session)
                    assertTrue(terminalViews().none { it.interactive })
                }
                peer.releaseReply()
                ui.waitUntil(10_000) {
                    ui.runOnUiThread {
                        client.chromeState.value.selectedSession == First && !client.navigationRequest.pending &&
                            terminalViews().singleOrNull { it.interactive }?.screen?.visibleText()?.contains("FIRST_SESSION") == true
                    }
                }
            } finally {
                ui.runOnUiThread { store.clear(); app.deleteSharedPreferences(preferenceName) }
            }
        }
    }

    private enum class TargetChange(val error: String) {
        MISSING("no longer visible"),
        MINIMIZED("no longer visible"),
        ATTACH_FAILED("Could not verify"),
    }

    private fun terminalViews(): List<TerminalView> {
        fun View.terminals(): Sequence<TerminalView> = when (this) {
            is TerminalView -> sequenceOf(this)
            is ViewGroup -> (0 until childCount).asSequence().flatMap { getChildAt(it).terminals() }
            else -> emptySequence()
        }
        return ui.activity.window.decorView.terminals().filter { it.isShown }.toList()
    }

    private fun swipe(step: Int) {
        val view = terminalViews().single { it.interactive }
        val start = if (step > 0) 0.82f else 0.18f
        val end = 1f - start
        val time = SystemClock.uptimeMillis()
        fun send(action: Int, fraction: Float, elapsed: Long) {
            val event = MotionEvent.obtain(time, time + elapsed, action, fraction * view.width, view.height / 2f, 0)
            try { view.dispatchTouchEvent(event) } finally { event.recycle() }
        }
        send(MotionEvent.ACTION_DOWN, start, 0)
        for (sample in 1..6) send(MotionEvent.ACTION_MOVE, start + (end - start) * sample / 6, sample * 26L)
        send(MotionEvent.ACTION_UP, end, 170)
    }

    private class Peer(private val extraTab: Boolean = false, private val reportTask: Boolean = false) : AutoCloseable {
        // The same Ghostty snapshot as core/tests/fixtures/ghostty-remote.bin, followed by a unique live marker.
        private val snapshot = InstrumentationRegistry.getInstrumentation().context.assets
            .open("session-swipe-terminal.bin").use { it.readBytes() }
        private val sockets = CopyOnWriteArrayList<WebSocket>()
        private val calls = CopyOnWriteArrayList<Pair<String, String>>()
        val keyInputs = CopyOnWriteArrayList<JSONObject>()
        val labels = CopyOnWriteArrayList<String>()
        @Volatile var failSecondView = false
        private val gate = AtomicReference<Pair<String, String>?>(null)
        private val heldReply = AtomicReference<Pair<WebSocket, String>?>(null)
        private val frameSession = AtomicReference<String?>(null)
        private val heldFrame = AtomicReference<Pair<WebSocket, ByteString>?>(null)
        private val changedTarget = AtomicReference<TargetChange?>(null)
        private val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val data = request.path == "/api/data"
                    val protocol = if (data) "rex.data.terminal.v1" else "rex.control.v1"
                    return MockResponse().setHeader("Sec-WebSocket-Protocol", protocol)
                        .withWebSocketUpgrade(if (data) dataListener() else controlListener())
                }
            }
            start(InetAddress.getByName("127.0.0.1"), 0)
        }
        val endpoint get() = "http://127.0.0.1:${server.port}"

        fun attachedSessions() = calls.filter { it.first == "session.attach" }.map { it.second }
        fun dataSessions() = calls.filter { it.first == "data.connect" }.map { it.second }
        fun detachedSessions() = calls.filter { it.first == "session.detach" }.map { it.second }
        fun disownedSessions() = calls.filter { it.first == "session.disown_block" }.map { it.second }
        fun changeNextAttach(change: TargetChange) { changedTarget.set(change) }
        fun holdReply(method: String, session: String) { gate.set(method to session) }
        fun holdFrame(session: String) { frameSession.set(session) }
        fun hasHeldReply() = heldReply.get() != null
        fun hasHeldFrame() = heldFrame.get() != null
        fun releaseReply() {
            val (socket, reply) = checkNotNull(heldReply.getAndSet(null))
            socket.send(reply)
        }
        fun releaseFrame() {
            val (socket, frame) = checkNotNull(heldFrame.getAndSet(null))
            socket.send(frame)
        }

        private fun controlListener() = object : WebSocketListener() {
            private var terminalConnection = false

            override fun onOpen(webSocket: WebSocket, response: Response) { sockets += webSocket }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val request = JSONObject(text)
                if (request.optString("type") == "hello") {
                    webSocket.send("""{"type":"welcome","protocol":"rex.control.v1","api_revision":8,"limits":{"max_message_bytes":1048576},"client":{"id":"fixture","resumed":false}}""")
                    return
                }
                val method = request.getString("method")
                val arguments = request.optJSONObject("payload") ?: JSONObject()
                val session = arguments.optString("session_id")
                if (method == "session.attach_all" && arguments.optString("event_scope") == "all") {
                    terminalConnection = true
                }
                if (terminalConnection) calls += method to session
                val isTerminalAttach = terminalConnection && method == "session.attach"
                val change = if (isTerminalAttach) changedTarget.getAndSet(null) else null
                val payload = when (method) {
                    "client.set_label" -> JSONObject().also { labels += arguments.getString("label") }
                    "server.whoami" -> JSONObject("""{"principal":{"display":"Loopback"}}""")
                    "session.attach_all", "session.list" -> JSONObject().put("sessions",
                        JSONArray().put(JSONObject().put("session_id", First).put("label", "First session"))
                            .put(JSONObject().put("session_id", Second).put("label", "Second session")))
                    "session.view" -> view(session)
                    "com.superlogical.terminal.program_status" -> if (reportTask && session == First)
                        JSONObject("""{"records":[{"id":"deploy","title":"Check deployment","state":"error"}]}""")
                    else JSONObject()
                    "session.attach" -> JSONObject().put("view", view(session, change))
                    "block.event" -> JSONObject().also {
                        if (arguments.optJSONObject("event")?.optString("type") == "key") keyInputs += arguments
                    }
                    "data.connect" -> {
                        val ticket = ByteArray(16) { if (session == First) 1 else 2 }
                        JSONObject().put("ticket", Base64.encodeToString(ticket,
                            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP))
                    }
                    else -> JSONObject()
                }
                val response = JSONObject().put("type", "response").put("id", request.getString("id"))
                val failedView = failSecondView && !terminalConnection && method == "session.view" && session == Second
                val reply = if (change == TargetChange.ATTACH_FAILED || failedView) response.put("error",
                    JSONObject("""{"code":"session_not_found","message":"The session closed","status":404}""")).toString()
                else response.put("payload", payload).toString()
                val requestKey = method to session
                if (terminalConnection && gate.getAndUpdate { if (it == requestKey) null else it } == requestKey) {
                    heldReply.set(webSocket to reply)
                } else {
                    webSocket.send(reply)
                }
            }
        }

        private fun dataListener() = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { sockets += webSocket }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (bytes.size != 17 || bytes[0] != 1.toByte()) return
                val welcome = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
                    .put(0x81.toByte()).put(ByteArray(16) { 42 }).put(ByteArray(3))
                    .putInt(60_000).putLong(1L).array()
                val session = if (bytes[1] == 1.toByte()) First else Second
                val marker = if (session == First) "FIRST_SESSION" else "SECOND_SESSION"
                val live = "\u001b[2J\u001b[H$marker".toByteArray()
                webSocket.send(welcome.toByteString())
                val frame = (snapshot + live).toByteString()
                if (frameSession.getAndUpdate { gated -> if (gated == session) null else gated } == session) {
                    heldFrame.set(webSocket to frame)
                } else {
                    webSocket.send(frame)
                }
            }
        }

        private fun view(session: String, change: TargetChange? = null): JSONObject {
            val label = if (session == First) "First" else "Second"
            val owner = if (session == First) "fixture" else "other-client"
            val view = JSONObject("""{"windows":[{"window_id":"$session-tab","label":"$label tab","layers":[{"kind":"tiled","blocks":[{"block_id":"$SharedBlock","label":"$label pane","creator_name":"com.superlogical.terminal","owner":"$owner"}]}]}]}""")
            val layer = view.getJSONArray("windows").getJSONObject(0).getJSONArray("layers").getJSONObject(0)
            if (extraTab && session == Second) {
                view.getJSONArray("windows").put(JSONObject("""{"window_id":"extra","label":"Extra","layers":[{"kind":"tiled","blocks":[{"block_id":"$ExtraBlock","label":"Extra pane","creator_name":"com.superlogical.terminal","owner":"$owner"}]}]}"""))
            }
            when (change) {
                TargetChange.MISSING -> layer.put("blocks", JSONArray())
                TargetChange.MINIMIZED -> layer.put("kind", "floating").put("state", "minimized")
                else -> Unit
            }
            return view
        }

        override fun close() {
            sockets.forEach { it.close(1000, "Fixture finished") }
            server.shutdown()
        }
    }

    private companion object {
        const val First = "session:first"
        const val Second = "session:second"
        const val SharedBlock = "block:shared"
        const val ExtraBlock = "block:extra"

        fun expectedCatalog() = PaneCatalogSnapshot(
            items = listOf(First, Second).map { session ->
                PaneCatalogEntry(session, SharedBlock, "Fixture pane", ProgramIdentity.Terminal, "", "", "$session-tab")
            },
            partial = false,
            error = false,
        )
    }
}
