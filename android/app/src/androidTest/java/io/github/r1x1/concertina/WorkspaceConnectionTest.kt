package io.github.r1x1.concertina

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkspaceConnectionTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun lastUsedServerReconnectsWithProgressInsteadOfTheServerForm() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName.endsWith(".renderbench"))
        val preferences = context.getSharedPreferences("rex", 0)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            server.start(InetAddress.getByName("127.0.0.1"), 0)
            val host = ServerProfile.create("Slow Rex", "http://127.0.0.1:${server.port}", "test-server")
            val other = ServerProfile.create("Other Rex", "http://127.0.0.1:1", "other-server")
            preferences.edit().clear()
                .putString("servers", SavedServers.encode(listOf(other, host)))
                .putString("active_server", host.id)
                .putStringSet("connected_servers", setOf(host.id))
                .commit()
            try {
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    val progress = hasText("Connecting…") or hasText("Reconnecting · input paused")
                    ui.waitUntil(10_000) { ui.onAllNodes(progress).fetchSemanticsNodes().isNotEmpty() }
                    ui.onNode(progress).assertIsDisplayed()
                    ui.onNode(SemanticsMatcher.expectValue(
                        SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate,
                    )).assertIsDisplayed()
                    ui.onNodeWithText("Connect over Tailscale").assertDoesNotExist()
                    ui.onNodeWithText("Rex server URL").assertDoesNotExist()
                    assertNotNull("Saved connection should start automatically", server.takeRequest(5, TimeUnit.SECONDS))
                    scenario.recreate()
                    ui.waitForIdle()
                    org.junit.Assert.assertNull("Recreation must keep the in-flight handshake",
                        server.takeRequest(1_200, TimeUnit.MILLISECONDS))
                }
                preferences.edit().remove("connected_servers").commit()
                ActivityScenario.launch(MainActivity::class.java).use {
                    ui.onNodeWithText(host.label).assertIsDisplayed()
                    ui.onNodeWithContentDescription("Connect to ${host.label}").assertIsDisplayed()
                }
            } finally {
                preferences.edit().clear().commit()
            }
        }
    }
}
