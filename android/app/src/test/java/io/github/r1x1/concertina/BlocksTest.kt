package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class BlocksTest {
    @Test fun placeholdersAreRealNavigationTargetsWithoutAStream() {
        val state = AppState.parse("""{
            "phase":"connected","navigationId":2,"selectedSession":"s","selectedBlock":"p",
            "windows":[{"id":"w","blocks":[{"id":"p","details":{"terminal":false,"creator":"video"}}]}]
        }""")
        assertTrue(state.panePresented)
        assertFalse(NavigationRequest("s","p",2).acknowledge(state).pending)
        assertTrue(NavigationRequest("s","p",2).acknowledge(state.copy(
            windows = listOf(WindowItem("w", "", listOf(BlockItem("p","shell")))))).pending)
        assertFalse(state.activeBlock!!.details.shell)
    }

    @Test fun catalogRetainsPluginAndRouteWhenTheCreatorGoesDown() {
        val state = AppState.parse("""{
            "paneCatalog":{"items":[{"session":"s","block":"b","details":{
                "creator":"com.superlogical.fs","flavor":"com.superlogical.fs.browser",
                "host":"host:one","hostId":"disk","terminal":true,"ui":["future","terminal"],
                "availability":{"state":"unavailable","reason":"plugin_crashed","retry_at":"2026-12-20T01:00:00Z"}
            }}]}}""")
        val info = state.paneCatalog!!.items.single().details
        assertTrue(info.browser)
        assertFalse(info.renderable)
        assertEquals("Plugin crashed", info.explanation)
        assertNotNull(info.retryLabel)
        assertEquals("host:one", info.host)
        assertEquals("disk", info.hostId)
        assertTrue(info.copy(state = "").renderable)
        assertFalse(info.copy(state = "").shell)
    }
}
