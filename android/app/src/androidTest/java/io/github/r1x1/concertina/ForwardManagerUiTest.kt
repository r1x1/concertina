package io.github.r1x1.concertina

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class ForwardManagerUiTest {
    @get:Rule val ui=createComposeRule()
    @Test fun anUpdateRemovesClosedListenersAndManualEntryStillWorksWithoutDiscovery() {
        val server = ForwardServer(ServerProfile("dev", "Studio", "https://studio.example"), "s2", true)
        val discovery = mutableStateOf(PortDiscovery("ok", listOf(DetectedPort("127.0.0.1", 3000, "node"))))
        ui.setContent {
            MaterialTheme {
                PortForwardSheet(listOf(server), "dev", {}, discovery = discovery.value) { _, _, _, _ ->
                    fail("Opening the editor must not start forwarding")
                }
            }
        }
        ui.onNodeWithText("node").assertIsDisplayed()
        ui.runOnIdle { discovery.value = PortDiscovery("ok") }
        ui.onNodeWithText("node").assertDoesNotExist()
        ui.onNodeWithText("No listening ports", substring = true).assertIsDisplayed()
        ui.runOnIdle { discovery.value = PortDiscovery("unsupported") }
        ui.onNodeWithText("Rex can’t list ports", substring = true).assertIsDisplayed()
        ui.onNodeWithContentDescription("Add port forward").performClick()
        ui.onNodeWithText("Remote port").assertIsDisplayed()
    }

    @Test fun selectingAListenerPrefillsTheCorrectServerAndWaitsForConfirmation() {
        val other = ForwardServer(ServerProfile("other", "Other", "https://other.example"), "s1", true)
        val server = ForwardServer(ServerProfile("dev", "Studio", "https://studio.example"), "s2", true)
        val discovery = PortDiscovery("partial", listOf(DetectedPort("::1", 5173, "vite")))
        var added: List<Any>? = null
        ui.setContent {
            MaterialTheme {
                PortForwardSheet(listOf(other, server), "dev", {}, discovery = discovery) { target, host, port, local ->
                    added = listOf(target, host, port, local)
                }
            }
        }
        ui.onNodeWithText("Some ports may be missing", substring = true).assertIsDisplayed()
        ui.onNodeWithText("[::1]:5173").performClick()
        ui.onNodeWithText("Studio").assertExists()
        ui.onNodeWithText("5173").assertExists()
        ui.onNodeWithText("::1").assertExists()
        ui.runOnIdle { assertNull(added) }
        ui.onNodeWithText("Forward", useUnmergedTree = true).performClick()
        ui.runOnIdle { assertEquals(listOf(server, "::1", 5173, 5173), added) }
    }

    @Test fun forwardsAcrossServersOfferSeparateStartAndStopControls() {
        val original=PortForwards.items.toList();var started=""
        try {
            ui.runOnIdle {
                PortForwards.items.clear()
                PortForwards.items+=PortForward("a","MacBook","127.0.0.1",3000,"stopped",serverId="mac",endpoint="https://mac.example",session="s1",localPort=3000)
                PortForwards.items+=PortForward("b","Shipyard","127.0.0.1",5173,"active","127.0.0.1:5173",serverId="shipyard",endpoint="https://shipyard.example",session="s2",localPort=5173)
            }
            val available=ForwardServer(ServerProfile.create("MacBook","https://mac.example","mac"),"s1",true)
            ui.setContent {MaterialTheme {PortForwardSheet(listOf(available),"mac",{},onStart={started=it}) {_,_,_,_->}}}
            ui.onNodeWithText("MacBook").assertIsDisplayed();ui.onNodeWithText("Shipyard").assertIsDisplayed()
            val port=ui.onNodeWithText("5173",useUnmergedTree=true).getUnclippedBoundsInRoot()
            val url=ui.onNodeWithText("http://127.0.0.1:5173",useUnmergedTree=true).getUnclippedBoundsInRoot()
            val remove=ui.onNodeWithContentDescription("Remove forward to 127.0.0.1:5173").getUnclippedBoundsInRoot()
            val copy=ui.onNodeWithContentDescription("Copy forwarded URL").getUnclippedBoundsInRoot()
            assertEquals("URL aligns with port",port.left.value,url.left.value,.5f)
            assertEquals("Copy aligns under remove",(remove.left.value+remove.right.value)/2,(copy.left.value+copy.right.value)/2,.5f)
            ui.onNodeWithContentDescription("Start").performClick();ui.runOnIdle {assertEquals("a",started)}
            ui.onNodeWithContentDescription("Stop").assertIsDisplayed()
        } finally {ui.runOnIdle {PortForwards.items.clear();PortForwards.items.addAll(original)}}
    }
}
