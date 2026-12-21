package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class PaneTilesTest {
    private val left = PanePlacement("a", 0f, 0f, .5f, 1f)
    private val right = PanePlacement("b", .5f, 0f, .5f, 1f)
    private fun window(vararg panes: PanePlacement, zoomed: String = "") =
        WindowItem("w", "Tab", panes.map { BlockItem(it.id, it.id) }, panes.toList(), zoomed = zoomed)

    @Test fun splitsShowSideBySideOnlyWhenEveryPaneHasRoom() {
        assertEquals(listOf("a", "b"), window(left, right).paneTiles("a", 700f, 800f)?.map { it.id })
        assertNull(window(left, right).paneTiles("a", 392f, 800f))
        val short = PanePlacement("b", 0f, .8f, 1f, .2f)
        assertNull(window(PanePlacement("a", 0f, 0f, 1f, .8f), short).paneTiles("a", 900f, 700f))
    }

    @Test fun oneZoomedFloatingOrMinimizedPaneKeepsTheWholeScreen() {
        assertNull(window(left).paneTiles("a", 1200f, 800f))
        assertNull(window(left, right, zoomed = "a").paneTiles("a", 1200f, 800f))
        val floating = PanePlacement("f", .2f, .2f, .5f, .5f, floating = true)
        assertNull(window(left, right, floating).paneTiles("f", 1200f, 800f))
        assertEquals(listOf("a", "b"), window(left, right, floating).paneTiles("b", 1200f, 800f)?.map { it.id })
        assertNull(window(left, right.copy(floating = true, minimized = true)).paneTiles("a", 1200f, 800f))
    }
}
