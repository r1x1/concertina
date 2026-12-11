package io.github.r1x1.concertina

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class KeyboardBarTest {
    @get:Rule val ui = createComposeRule()

    @Test fun newPaneIsAvailableFromTheFirstPaneAndSitsBeforeTheSwitcher() {
        val shell = PaneSibling("shell", "Shell", ProgramIdentity.Terminal)
        val editor = PaneSibling("editor", "Editor", ProgramIdentity.Terminal)
        val panes = mutableStateOf(listOf(shell))
        val ready = mutableStateOf(true)
        ui.setContent {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                PaneStatusBar(
                    title = shell.title, program = shell.program, status = null,
                    phase = if (ready.value) "connected" else "reconnecting", networkAvailable = true,
                    ready = ready.value, controlled = false, siblings = panes.value, selectedId = shell.id,
                    onBrowser = {}, onNewPane = { panes.value = panes.value + editor }, onMenu = {},
                )
            }
        }
        val add = ui.onNodeWithContentDescription("New pane")
        add.assertIsDisplayed().assertIsEnabled().performClick()
        val switcher = ui.onNodeWithContentDescription("Pane 1 of 2, switch pane").assertIsDisplayed()
        assertTrue(add.getUnclippedBoundsInRoot().right <= switcher.getUnclippedBoundsInRoot().left)
        ui.runOnIdle { ready.value = false }
        add.assertIsNotEnabled()
    }

    @Test fun statusBarLivesAtTopAndShortcutsRemainAvailableWithKeyboardClosed() {
        val store = ViewModelStore()
        val application = ApplicationProvider.getApplicationContext<Application>()
        val preferences = "keyboard-bar-${System.nanoTime()}"
        val model = ui.runOnIdle {
            RexModel(application, preferences).also { store.put("dock", it) }
        }
        val keyboard = mutableStateOf(false)
        var browserOpens = 0
        var menuOpens = 0
        var switchedPane = ""
        val siblings = listOf(
            PaneSibling("p1", "Shell", ProgramIdentity.Terminal),
            PaneSibling("p2", "Claude Code", ProgramIdentity.resolve(listOf("claude"))),
        )
        try {
            ui.waitUntil(5_000) { model.activeClient.state.value.revision > 0 }
            ui.setContent {
                ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                    Column(Modifier.fillMaxWidth()) {
                        PaneStatusBar(
                            title = "Shell",
                            program = ProgramIdentity.Terminal,
                            status = PaneTileStatus(ActivityState.WORKING, "Working", null, busy = true, unread = 0, terminalProgress = null),
                            phase = "connected",
                            networkAvailable = true,
                            ready = true,
                            controlled = true,
                            directory = "~/repos/concertina",
                            sessionLabel = "Work",
                            siblings = siblings,
                            selectedId = "p1",
                            onBrowser = { browserOpens++ },
                            onNewPane = {},
                            onSelectPane = { switchedPane = it },
                            onMenu = { menuOpens++ },
                        )
                        PaneInputRow(
                            model, model.activeClient, AppState(), true, true, keyboard.value,
                            { keyboard.value = !keyboard.value }, { false },
                        )
                    }
                }
            }
            // Top status bar shows title, status, sibling switcher, browser, and pane actions.
            ui.onNodeWithText("Shell").assertIsDisplayed()
            ui.onNodeWithText("Working").assertIsDisplayed()
            ui.onNodeWithText("~/repos/concertina").assertIsDisplayed()
            ui.onNodeWithContentDescription("Terminal actions").performClick()
            assertEquals(1, menuOpens)
            ui.onNodeWithContentDescription("Pane 1 of 2, switch pane").performClick()
            ui.onNodeWithText("Claude Code").performClick()
            assertEquals("p2", switchedPane)

            // Shortcut toolbar keys and extra keys are available even with the keyboard closed.
            ui.onNodeWithContentDescription("Escape").assertIsDisplayed()
            ui.onNodeWithContentDescription("Control").assertIsDisplayed()
            ui.onNodeWithContentDescription("More terminal keys").performClick()
            ui.onNodeWithContentDescription("Page Up").assertHasClickAction()
            ui.onNodeWithContentDescription("Page Down").assertHasClickAction()
            ui.onNodeWithContentDescription("Delete").assertHasClickAction()
            ui.onNodeWithContentDescription("F12").assertExists()
            androidx.test.espresso.Espresso.pressBack()

            // Opening and closing the keyboard preserves top chrome and updates the keyboard toggle.
            ui.onNodeWithContentDescription("Show keyboard")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .performClick()
            ui.onNodeWithContentDescription("Hide keyboard").assertIsDisplayed()
            ui.onNodeWithText("Shell").assertIsDisplayed()
            ui.onNodeWithContentDescription("Hide keyboard").performClick()
            ui.onNodeWithContentDescription("Show keyboard").assertIsDisplayed()
            ui.onNodeWithContentDescription("Workspace browser").performClick()
            assertEquals(1, browserOpens)
        } finally {
            ui.runOnIdle { store.clear() }
            application.deleteSharedPreferences(preferences)
        }
    }

    @Test fun shortcutKeysFillTheRailAndOverflowKeepsConfiguredKeysReachable() {
        val store = ViewModelStore()
        val application = ApplicationProvider.getApplicationContext<Application>()
        val preferences = "keyboard-bar-grow-${System.nanoTime()}"
        val model = ui.runOnIdle {
            RexModel(application, preferences).also {
                store.put("dock", it)
                it.changeToolbar(listOf(ToolbarKey.ESCAPE, ToolbarKey.ENTER))
            }
        }
        try {
            ui.setContent {
                ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
                    Box(Modifier.widthIn(max = 360.dp)) {
                        PaneInputRow(
                            model, model.activeClient, AppState(), true, true, false,
                            {}, { false },
                        )
                    }
                }
            }
            val escBounds = ui.onNodeWithContentDescription("Escape").getUnclippedBoundsInRoot()
            val enterBounds = ui.onNodeWithContentDescription("Enter").getUnclippedBoundsInRoot()
            val fnBounds = ui.onNodeWithContentDescription("More terminal keys").getUnclippedBoundsInRoot()
            val keyboardBounds = ui.onNodeWithContentDescription("Show keyboard").getUnclippedBoundsInRoot()
            assertEquals((escBounds.right - escBounds.left).value, (enterBounds.right - enterBounds.left).value, 1.5f)
            assertTrue("Shortcut keys should expand to fill the rail", (escBounds.right - escBounds.left).value > 80f)
            assertTrue("Last shortcut key should reach the Fn button", (fnBounds.left - enterBounds.right).value < 24f)
            for (bounds in listOf(fnBounds, keyboardBounds)) {
                assertEquals(48f, (bounds.right - bounds.left).value, 0.6f)
                assertEquals(48f, (bounds.bottom - bounds.top).value, 0.6f)
            }

            ui.runOnIdle { model.changeToolbar(ToolbarLayout.defaults.dropLast(1) + ToolbarKey.F12) }
            ui.onNodeWithContentDescription("Escape").assertIsDisplayed()
            ui.onNodeWithContentDescription("F12").performScrollTo().assertIsDisplayed()
            ui.onNodeWithContentDescription("More terminal keys").assertIsDisplayed()
            ui.onNodeWithContentDescription("Show keyboard").assertIsDisplayed()
        } finally {
            ui.runOnIdle { store.clear() }
            application.deleteSharedPreferences(preferences)
        }
    }
}
