package io.github.r1x1.concertina

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SiblingOrderSheetTest {
    @get:Rule val ui = createComposeRule()

    @Test fun draggingAReorderRowMovesOnlyThatSibling() {
        var ids by mutableStateOf(listOf("First", "Second", "Third"))
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[0]) {
            SiblingOrderSheet("Reorder sessions", "Workspace", ids.map { it to it }, "First",
                onMove = { id, before ->
                    ids = requireNotNull(moveTabBefore(ids, id, before))
                    true
                }, onDismiss = {})
        } }
        val first = ui.onNodeWithText("First")
        val last = ui.onNodeWithText("Third")
        val distance = last.fetchSemanticsNode().boundsInRoot.center.y - first.fetchSemanticsNode().boundsInRoot.center.y
        first.performTouchInput {
            down(center)
            advanceEventTime(700)
            moveBy(Offset(0f, distance + 2f))
            up()
        }
        ui.runOnIdle { assertEquals(listOf("Second", "Third", "First"), ids) }
    }

    @Test fun reorderGripsDragImmediatelyInBothDirectionsInRtl() {
        var ids by mutableStateOf(listOf("First", "Second", "Third", "Fourth"))
        val moves = mutableListOf<Pair<String, String?>>()
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[0]) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                SiblingOrderSheet("Reorder sessions", "Workspace", ids.map { it to it }, "First",
                    onMove = { id, before ->
                        moves += id to before
                        ids = requireNotNull(moveTabBefore(ids, id, before))
                        true
                    }, onDismiss = {})
            }
        } }
        val grip = ui.onNodeWithTag("Reorder handle First", useUnmergedTree = true)
        val second = ui.onNodeWithTag("Reorder handle Second", useUnmergedTree = true)
        val fourth = ui.onNodeWithTag("Reorder handle Fourth", useUnmergedTree = true)
        val gripBounds = grip.getUnclippedBoundsInRoot()
        assertTrue(gripBounds.right - gripBounds.left >= 47.5.dp)
        assertTrue(gripBounds.left >= ui.onNodeWithText("First", useUnmergedTree = true).getUnclippedBoundsInRoot().right)

        fun dragTo(target: SemanticsNodeInteraction, beyond: Float) {
            val distance = target.fetchSemanticsNode().boundsInRoot.center.y - grip.fetchSemanticsNode().boundsInRoot.center.y
            grip.performTouchInput {
                down(center)
                moveBy(Offset(0f, distance + beyond), delayMillis = 64)
                up()
            }
        }

        dragTo(fourth, 2f)
        ui.runOnIdle { assertEquals(listOf("Second", "Third", "Fourth", "First"), ids) }
        dragTo(second, -2f)
        ui.runOnIdle {
            assertEquals(listOf("First", "Second", "Third", "Fourth"), ids)
            assertEquals(listOf("First" to null, "First" to "Second"), moves)
        }
        ui.onNodeWithText("Done").assertIsDisplayed()
    }

    @Test fun holdingAtTheReorderListEdgeScrollsAndDropsBeyondTheInitiallyVisibleRows() {
        val original = (1..40).map { "Item $it" }
        var ids by mutableStateOf(original)
        var moves = 0
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[0]) {
            SiblingOrderSheet("Reorder panes", "Workspace", ids.map { it to it }, null,
                onMove = { id, before ->
                    ids = requireNotNull(moveTabBefore(ids, id, before))
                    moves++
                    true
                }, onDismiss = {})
        } }
        val list = ui.onNode(hasScrollToIndexAction())
        val grip = ui.onNodeWithTag("Reorder handle Item 1", useUnmergedTree = true)
        list.performTouchInput { swipe(percentOffset(.5f, .8f), percentOffset(.5f, .2f)) }
        grip.assertIsNotDisplayed()
        ui.runOnIdle { assertEquals(original, ids) }
        list.performScrollToIndex(0)

        val start = grip.fetchSemanticsNode().boundsInRoot.center - list.fetchSemanticsNode().boundsInRoot.topLeft
        val edge = list.fetchSemanticsNode().boundsInRoot.height - 10f
        val initialLast = (1..40).last { number ->
            ui.onAllNodesWithTag("Reorder handle Item $number", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        ui.mainClock.autoAdvance = false
        list.performTouchInput {
            down(start)
            moveTo(Offset(start.x, edge), delayMillis = 64)
        }
        ui.mainClock.advanceTimeBy(900)
        grip.assertIsDisplayed()
        ui.runOnIdle { assertEquals(original, ids) }
        list.performTouchInput { up() }
        ui.mainClock.autoAdvance = true
        ui.runOnIdle {
            assertEquals(1, moves)
            assertTrue("Expected a drop after item $initialLast, got ${ids.indexOf(original.first())}",
                ids.indexOf(original.first()) >= initialLast)
            assertEquals(original.drop(1), ids.filterNot { it == original.first() })
        }
        ui.onNodeWithText("Done").assertIsDisplayed()
    }
}
