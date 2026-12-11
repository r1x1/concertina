package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

class InlineReorderTest {
    @get:Rule val ui = createComposeRule()

    @Composable private fun ReorderList(ids: List<String>, onMove: (String, String?) -> Boolean) {
        val list = rememberLazyListState()
        val order = rememberInlineReorder(list, ids, onMove)
        LazyColumn(Modifier.heightIn(max = 360.dp).inlineReorderGestures(order), state = list) {
            item { Text("Group above") }
            items(order?.displayOrder(ids) { it } ?: ids, key = { it }) { id ->
                InlineReorderRow(order, id, id) { Text(id) }
            }
            item { Text("Group below") }
        }
    }

    @Test fun draggingAGripMovesOnlyThatSibling() {
        var ids by mutableStateOf(listOf("First", "Second", "Third"))
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[0]) {
            ReorderList(ids) { id, before ->
                ids = requireNotNull(moveTabBefore(ids, id, before))
                true
            }
        } }
        val first = ui.onNodeWithContentDescription("Reorder First")
        val last = ui.onNodeWithContentDescription("Reorder Third")
        val distance = last.fetchSemanticsNode().boundsInRoot.center.y - first.fetchSemanticsNode().boundsInRoot.center.y
        first.performTouchInput {
            down(center)
            moveBy(Offset(0f, distance + 2f))
            up()
        }
        ui.runOnIdle { assertEquals(listOf("Second", "Third", "First"), ids) }
        ui.onNodeWithContentDescription("Reorder Group above").assertDoesNotExist()
        ui.onNodeWithContentDescription("Reorder Group below").assertDoesNotExist()
    }

    @Test fun theDraggedFillFollowsTheRoundedShadowOutline() {
        ui.setContent {
            MaterialTheme(colorScheme = lightColorScheme(surfaceContainerHighest = Color.Red)) {
                Box(Modifier.width(200.dp).background(Color.White).testTag("reorder backdrop")) {
                    ReorderList(listOf("First", "Second")) { _, _ -> true }
                }
            }
        }
        val backdrop = ui.onNodeWithTag("reorder backdrop")
        val grip = ui.onNodeWithContentDescription("Reorder First")
        grip.performTouchInput {
            down(center)
            moveBy(Offset(0f, 12.dp.toPx()))
        }
        try {
            val bounds = grip.fetchSemanticsNode().boundsInRoot
            val origin = backdrop.fetchSemanticsNode().boundsInRoot.topLeft
            val top = (bounds.top - origin.y).roundToInt()
            val inset = with(ui.density) { 1.dp.roundToPx() }
            val pixels = backdrop.captureToImage().toPixelMap()
            val center = pixels[pixels.width / 2, (bounds.center.y - origin.y).roundToInt()]
            assertTrue("The dragged row has the red fill", center.red > .9f && center.green < .1f)
            assertTrue("The rounded corner leaves the backdrop visible", pixels[inset, top + inset].green > .3f)
        } finally {
            grip.performTouchInput { up() }
        }
    }

    @Test fun reorderGripsDragImmediatelyInBothDirectionsInRtl() {
        var ids by mutableStateOf(listOf("First", "Second", "Third", "Fourth"))
        val moves = mutableListOf<Pair<String, String?>>()
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[0]) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                ReorderList(ids) { id, before ->
                    moves += id to before
                    ids = requireNotNull(moveTabBefore(ids, id, before))
                    true
                }
            }
        } }
        val grip = ui.onNodeWithTag("Reorder handle First", useUnmergedTree = true)
        val second = ui.onNodeWithTag("Reorder handle Second", useUnmergedTree = true)
        val fourth = ui.onNodeWithTag("Reorder handle Fourth", useUnmergedTree = true)
        val gripBounds = grip.getUnclippedBoundsInRoot()
        assertTrue(gripBounds.right - gripBounds.left >= 47.5.dp)
        assertTrue(gripBounds.right <= ui.onNodeWithText("First", useUnmergedTree = true).getUnclippedBoundsInRoot().left)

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
    }

    @Test fun theGripOffersAccessibleMovesForItsPosition() {
        var ids by mutableStateOf(listOf("First", "Second", "Third"))
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[0]) {
            ReorderList(ids) { id, before ->
                ids = requireNotNull(moveTabBefore(ids, id, before))
                true
            }
        } }
        val grip = ui.onNodeWithContentDescription("Reorder First")
        val actions = grip.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Move down"), actions.map { it.label })
        ui.runOnIdle { assertTrue(actions.single().action()) }
        ui.runOnIdle { assertEquals(listOf("Second", "First", "Third"), ids) }
        assertEquals(listOf("Move up", "Move down"),
            grip.fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label })
    }

    @Test fun movingDownKeepsTheGripVisibleAtTheViewportEdge() {
        var ids by mutableStateOf((1..40).map { "Item $it" })
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[0]) {
            ReorderList(ids) { id, before ->
                ids = requireNotNull(moveTabBefore(ids, id, before))
                true
            }
        } }
        val list = ui.onNode(hasScrollToIndexAction())
        val bottom = list.getUnclippedBoundsInRoot().bottom
        val lastVisible = (1..39).last { number ->
            val grip = ui.onAllNodesWithContentDescription("Reorder Item $number")
            grip.fetchSemanticsNodes().isNotEmpty() && grip[0].getUnclippedBoundsInRoot().bottom <= bottom
        }
        val name = "Item $lastVisible"
        val grip = ui.onNodeWithContentDescription("Reorder $name")
        repeat(2) { step ->
            val down = grip.fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "Move down" }
            ui.runOnIdle { assertTrue(down.action()) }
            grip.assertIsDisplayed()
            assertTrue(grip.getUnclippedBoundsInRoot().bottom <= bottom)
            ui.runOnIdle { assertEquals(lastVisible + step, ids.indexOf(name)) }
        }
    }

    @Test fun holdingAtTheReorderListEdgeScrollsAndDropsBeyondTheInitiallyVisibleRows() {
        val original = (1..40).map { "Item $it" }
        var ids by mutableStateOf(original)
        var moves = 0
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[0]) {
            ReorderList(ids) { id, before ->
                ids = requireNotNull(moveTabBefore(ids, id, before))
                moves++
                true
            }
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
    }
}
