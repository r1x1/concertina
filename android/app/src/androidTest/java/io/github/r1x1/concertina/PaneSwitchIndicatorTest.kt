package io.github.r1x1.concertina

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PaneSwitchIndicatorTest {
    @get:Rule val ui = createComposeRule()

    @Test fun sessionReceiptShowsExactCoordinatesAtLargeTextAndAnnouncesOnlyArrival() {
        val panes = List(24) { SwipePane("pane-$it", "Pane ${it + 1}", ProgramIdentity.Terminal) }
        val tab = SwipeTab("services", "Services", 3, 18, panes)
        val session = SwipeSession("release", "Release monitoring", 127, 240)
        val target = SwipeNeighbor(panes[8], tab, 8, crossesTab = true, session, crossesSession = true)
        var phase by mutableStateOf(PaneSwitchPhase.DRAGGING)
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                    Box(Modifier.width(320.dp).padding(horizontal = 12.dp)) {
                        PaneSwitchPill(target, phase, direction = if (phase == PaneSwitchPhase.DRAGGING) 1 else 0)
                    }
                }
            }
        }
        val receipt = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        ui.onNodeWithContentDescription("Switch to session Release monitoring").assertIsDisplayed().assert(!receipt)
        ui.runOnIdle { phase = PaneSwitchPhase.PENDING }
        ui.onNodeWithContentDescription("Switching to session Release monitoring").assertIsDisplayed().assert(!receipt)
        ui.runOnIdle { phase = PaneSwitchPhase.ARRIVED }
        val indicator = ui.onNodeWithContentDescription("Switched to session Release monitoring").assertIsDisplayed().assert(receipt)
        indicator.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,
            "Session 128 of 240, Release monitoring, Tab 4 of 18, Services, Pane 9 of 24, Pane 9"))
        val bounds = indicator.getUnclippedBoundsInRoot()
        assertEquals(296f, (bounds.right - bounds.left).value, .5f)
        for (label in listOf("Session", "Release monitoring", "Tab", "Services", "Pane", "Pane 9", "128/240", "4/18", "9/24")) {
            val node = ui.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
            if ('/' in label) {
                val layouts = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                assertTrue("$label must fit", !layouts.single().hasVisualOverflow)
            }
        }
    }

    @Test fun directionChangesAndLongNamesKeepTheHierarchyInPlace() {
        val panes = listOf("Shell", "Build and deploy the release candidate").map {
            SwipePane(it, it, ProgramIdentity.Terminal)
        }
        val tab = SwipeTab("tools", "Tools", 1, 3, panes)
        val session = SwipeSession("dev", "Development", 0, 4)
        var index by mutableStateOf(0)
        var direction by mutableStateOf(-1)
        ui.setContent {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                PaneSwitchPill(SwipeNeighbor(panes[index], tab, index, false, session),
                    PaneSwitchPhase.DRAGGING, direction)
            }
        }
        fun textNode(label: String) = ui.onNodeWithText(label, useUnmergedTree = true)
        val titleStart = textNode("Shell").getUnclippedBoundsInRoot().left
        for (step in listOf(1, 0)) {
            ui.runOnIdle { direction = step }
            assertEquals(titleStart, textNode("Shell").getUnclippedBoundsInRoot().left)
        }
        ui.mainClock.autoAdvance = false
        ui.runOnIdle { index = 1; direction = 1 }
        ui.mainClock.advanceTimeBy(32)
        for (static in listOf("Session", "Development", "Tab", "Tools", "Pane", "1/4", "2/3")) {
            ui.onAllNodesWithText(static, useUnmergedTree = true).assertCountEquals(1)
        }
        textNode("Shell").assertExists()
        textNode(panes[1].title).assertExists()
        ui.mainClock.advanceTimeBy(FeedbackMillis.toLong() + 48)
        val title = textNode(panes[1].title)
        assertEquals(titleStart, title.getUnclippedBoundsInRoot().left)
        ui.onNodeWithContentDescription("Switch to pane ${panes[1].title}").assertWidthIsEqualTo(286.dp)
        val layouts = mutableListOf<TextLayoutResult>()
        title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue(layouts.single().isLineEllipsized(0))
    }

    @Test fun singlePaneTabOmitsPanePosition() {
        val pane = SwipePane("one", "Build log", ProgramIdentity.Terminal)
        val tab = SwipeTab("monitoring", "Monitoring", 1, 3, listOf(pane))
        ui.setContent {
            PaneSwitchPill(SwipeNeighbor(pane, tab, 0, crossesTab = true), PaneSwitchPhase.ARRIVED)
        }
        ui.onNodeWithContentDescription("Switched to tab Monitoring").assertIsDisplayed().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Tab 2 of 3, Monitoring"))
        for (label in listOf("Tab", "Monitoring", "2/3")) {
            ui.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
        }
        for (label in listOf("Pane", "Build log", "1/1")) {
            ui.onNodeWithText(label, useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test fun enteringSplitTabShowsItsRememberedPaneAndHighlightsTheTab() {
        val panes = listOf("API", "Android", "Worker").map { SwipePane(it, it, ProgramIdentity.Terminal) }
        val tab = SwipeTab("tests", "Tests", 3, 5, panes)
        val session = SwipeSession("studio", "Studio", 1, 4)
        ui.setContent {
            PaneSwitchPill(SwipeNeighbor(panes[1], tab, 1, crossesTab = true, session), PaneSwitchPhase.ARRIVED)
        }
        ui.onNodeWithContentDescription("Switched to tab Tests").assertIsDisplayed()
        val positions = listOf("Studio", "Tests", "Android").map { name ->
            val node = ui.onNodeWithText(name, useUnmergedTree = true).assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            assertEquals(name == "Tests", layouts.single().layoutInput.style.fontWeight == FontWeight.Bold)
            node.getUnclippedBoundsInRoot()
        }
        assertTrue(positions.zipWithNext().all { (a, b) -> a.bottom < b.top && a.left == b.left })
        for (count in listOf("2/4", "4/5", "2/3")) {
            ui.onNodeWithText(count, useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test fun paneReceiptOmitsSingleItemParentLevels() {
        val first = SwipePane("one", "Build log", ProgramIdentity.Terminal)
        val second = SwipePane("two", "Deploy log", ProgramIdentity.Terminal)
        val tab = SwipeTab("monitoring", "Monitoring", 0, 1, listOf(first, second))
        val session = SwipeSession("release", "Release monitoring", 0, 1)
        ui.setContent {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                PaneSwitchPill(SwipeNeighbor(second, tab, 1, crossesTab = false, session), PaneSwitchPhase.ARRIVED)
            }
        }
        ui.onNodeWithContentDescription("Switched to pane Deploy log").assertIsDisplayed().assert(
            SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Pane 2 of 2, Deploy log"))
        ui.onNodeWithText("1/1", useUnmergedTree = true).assertDoesNotExist()
    }
}
