package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class FloatingPanesTest {
    private val window=WindowItem("tab","Tab",listOf(BlockItem("a","Editor"),BlockItem("f","Float"),BlockItem("b","Shell")),
        listOf(PanePlacement("f",0f,0f,1f,1f,floating=true)))
    @Test fun minimizedLayerStaysInTrayButIsSkippedBySwipesAndWorkspaceRestore() {
        val minimized = window.copy(layout = window.layout.map { it.copy(minimized = true) })
        assertEquals(listOf("f"), minimized.floatingPanes().map { it.id })
        assertEquals(listOf("a", "b"), minimized.visiblePanes().map { it.id })
        val navigation = WorkspaceNavigation().apply { remember("one", listOf(window), "f") }
        val state = AppState(phase = "connected", selectedSession = "one",
            sessions = listOf(SessionItem("one", "One")), windows = listOf(minimized))
        assertEquals(WorkspaceTarget("one", "a"), navigation.target(state, "one"))
        assertFalse(NavigationRequest(block = "f", id = 1).acknowledge(state.copy(navigationId = 1)).pending)
    }
    @Test fun unknownGeometryStaysSwipeableAndFloatingOnlyTabsCanMinimizeToEmpty() {
        assertEquals(window.blocks,window.copy(layout=emptyList()).tiledPanes())
        val only=window.copy(blocks=window.blocks.filter {it.id=="f"})
        assertTrue(only.tiledPanes().isEmpty())
        assertEquals(only.blocks,only.visiblePanes())
    }
}
