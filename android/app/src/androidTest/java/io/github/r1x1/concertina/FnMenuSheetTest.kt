package io.github.r1x1.concertina

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class FnMenuSheetTest {
    @get:Rule val ui = createComposeRule()

    @Test fun createPickMoveRenameAndDeleteASection() {
        var sections by mutableStateOf(FnMenuLayout.defaults)
        val catalog = ToolbarLayout.catalog(ControlShortcutConfig.defaults, FnMacroConfig.defaults)
        ui.setContent { MaterialTheme { FnMenuSheet(sections, catalog, { sections = it }, {}) } }
        ui.onNodeWithText("Add section").performClick()
        ui.onNodeWithText("Section name").performTextInput("Tools")
        ui.onNodeWithText("Create").performClick()
        val search = ui.onNode(hasSetTextAction())
        search.performTextReplacement("Claude")
        ui.onNodeWithText("Claude").performClick().assertIsOn()
        search.performTextReplacement("Home")
        ui.onNodeWithText("Move from Navigation").performClick().assertIsOn()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithContentDescription("Reorder Home").performClick()
        ui.onNodeWithText("Move up").performClick()
        ui.runOnIdle { assertEquals(listOf("home", "macro:claude"), sections.last().buttons) }
        ui.onNodeWithContentDescription("Rename section").performClick()
        ui.onNodeWithText("Section name").performTextReplacement("Favorites")
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithContentDescription("Back to Fn menu").performClick()
        ui.onNodeWithContentDescription("Reorder Favorites").performClick()
        ui.onNodeWithText("Move up").performClick()
        ui.runOnIdle { assertEquals("Favorites", sections[1].title) }
        ui.onNodeWithText("Favorites").performClick()
        ui.onNodeWithContentDescription("Remove Home").performClick()
        ui.runOnIdle { assertEquals(listOf("macro:claude"), sections[1].buttons) }
        ui.onNodeWithContentDescription("Delete section").performClick()
        ui.onNodeWithText("Delete").performClick()
        ui.runOnIdle { assertEquals(listOf("navigation", "function"), sections.map { it.id }) }
    }
}
