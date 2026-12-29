package io.github.r1x1.concertina

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class KeyboardBarTest {
    @get:Rule val ui = createComposeRule()

    @Test fun activityAndProgressLeaveTheTerminalAtTheSameHeight() {
        var status by mutableStateOf<PaneTileStatus?>(null)
        ui.setContent {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                Column(Modifier.widthIn(max = 320.dp)) {
                    PaneStatusBar("Build", ProgramIdentity.Terminal, status, "connected", true, true, true,
                        directory = "~/app", selectedId = "a", onBrowser = {}, onNewTab = {}, onMenu = {}, onOverview = {},
                        siblings = listOf(PaneSibling("a", "Build", ProgramIdentity.Terminal),
                            PaneSibling("b", "Logs", ProgramIdentity.Terminal)))
                    Box(Modifier.fillMaxWidth().testTag("terminal"))
                }
            }
        }
        val terminal = ui.onNodeWithTag("terminal")
        val top = terminal.fetchSemanticsNode().positionInRoot.y
        ui.onNodeWithText("~/app").assertIsDisplayed()
        ui.runOnIdle { status = PaneTileStatus(ActivityState.WORKING, "Working · 64%", 64, true, 0, null) }
        ui.onNodeWithText("Working · 64%").assertIsDisplayed()
        ui.onNodeWithText("~/app").assertDoesNotExist()
        assertEquals(top, terminal.fetchSemanticsNode().positionInRoot.y, 0f)
        ui.runOnIdle { status = null }
        ui.onNodeWithText("~/app").assertIsDisplayed()
        assertEquals(top, terminal.fetchSemanticsNode().positionInRoot.y, 0f)
    }

    @Test fun theCompactPaneSwitcherHasItsOwnExpandedTouchTarget() {
        var menuOpens = 0
        ui.setContent {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                PaneStatusBar(
                    title = "Shell",
                    program = ProgramIdentity.Terminal,
                    status = null,
                    phase = "connected",
                    networkAvailable = true,
                    ready = true,
                    controlled = true,
                    siblings = listOf(
                        PaneSibling("shell", "Shell", ProgramIdentity.Terminal),
                        PaneSibling("editor", "Editor", ProgramIdentity.Terminal),
                    ),
                    selectedId = "shell",
                    onBrowser = {},
                    onNewTab = {},
                    onMenu = { menuOpens++ },
                )
            }
        }
        ui.onNodeWithText("Connected").assertDoesNotExist()
        val switcher = ui.onNodeWithContentDescription("Pane 1 of 2, switch pane")
        val menu = ui.onNodeWithContentDescription("Terminal actions")
        val node = switcher.fetchSemanticsNode()
        val switchBounds = node.touchBoundsInRoot
        val menuBounds = menu.fetchSemanticsNode().touchBoundsInRoot
        val minTouchSize = with(node.layoutInfo.density) { 47.dp.toPx() }
        assertTrue(switchBounds.height >= minTouchSize)
        assertTrue(switchBounds.width >= minTouchSize)
        assertTrue(switchBounds.right <= menuBounds.left + 1f)
        assertTrue(switchBounds.top < node.boundsInRoot.top)

        switcher.performTouchInput { click(Offset(center.x, center.y - 20.dp.toPx())) }
        ui.onNodeWithText("Editor").assertIsDisplayed()
        ui.runOnIdle { assertEquals(0, menuOpens) }
        androidx.test.espresso.Espresso.pressBack()
        menu.performTouchInput { click(center) }
        ui.runOnIdle { assertEquals(1, menuOpens) }
    }

    @Test fun theStatusBarGrowsToFitTheSecondLineAtLargeText() {
        var fontScale by mutableFloatStateOf(1f)
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                    PaneStatusBar(
                        title = "Shell",
                        program = ProgramIdentity.Terminal,
                        status = null,
                        phase = "connected",
                        networkAvailable = true,
                        ready = true,
                        controlled = false,
                        directory = "~/src/concertina",
                        onBrowser = {},
                        onNewTab = {},
                        onMenu = {},
                        modifier = Modifier.testTag("Terminal status bar"),
                    )
                }
            }
        }
        val bar = ui.onNodeWithTag("Terminal status bar")
        val normalBounds = bar.getUnclippedBoundsInRoot()
        assertEquals(44.5f, (normalBounds.bottom - normalBounds.top).value, 1f)

        ui.runOnIdle { fontScale = 2f }
        val largeBounds = bar.getUnclippedBoundsInRoot()
        val subtitle = ui.onNodeWithText("Read-only").assertIsDisplayed()
        val subtitleBounds = subtitle.getUnclippedBoundsInRoot()
        val layouts = mutableListOf<TextLayoutResult>()
        subtitle.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertFalse(layouts.single().didOverflowHeight)
        assertTrue(largeBounds.bottom - largeBounds.top > normalBounds.bottom - normalBounds.top)
        assertTrue(subtitleBounds.top >= ui.onNodeWithText("Shell").getUnclippedBoundsInRoot().bottom)
        assertTrue(subtitleBounds.bottom <= largeBounds.bottom)
        ui.onNodeWithContentDescription("Workspace browser").assertIsDisplayed()
        ui.onNodeWithContentDescription("Terminal actions").assertIsDisplayed()
    }

    @Test fun narrowLargeTextHeaderShowsTheFullPaneTitleAndKeepsAllFourActions() {
        val title = "Release verification"
        val directory = "~/src/concertina"
        val panes = List(24) { index ->
            PaneSibling("pane-$index", if (index == 8) title else "Build pane ${index + 1}", ProgramIdentity.Terminal)
        }
        var compactIdentity by mutableStateOf(false)
        var opened = ""
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                    PaneStatusBar(
                        title = if (compactIdentity) "Shell" else title,
                        program = ProgramIdentity.Terminal, status = null, phase = "connected",
                        networkAvailable = true, ready = true, controlled = true,
                        directory = if (compactIdentity) "~" else directory,
                        siblings = if (compactIdentity) listOf(panes[8], panes[0]) else panes,
                        selectedId = "pane-8", onBrowser = { opened = "browser" },
                        onNewTab = { opened = "new" }, onSelectPane = { opened = it }, onMenu = { opened = "menu" },
                        modifier = Modifier.widthIn(max = 320.dp),
                    )
                }
            }
        }
        val identity = ui.onNodeWithText(title).assertIsDisplayed()
        val titleTop = identity.getUnclippedBoundsInRoot().top
        for (text in listOf(title, directory)) {
            val layouts = mutableListOf<TextLayoutResult>()
            ui.onNodeWithText(text).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            val lastLine = layout.lineCount - 1
            assertFalse("$text is ellipsized at ${layout.size}", layout.isLineEllipsized(lastLine))
            assertEquals("Visible characters of $text at ${layout.size}", text.length, layout.getLineEnd(lastLine, visibleEnd = true))
            val lastGlyph = layout.getBoundingBox(text.lastIndex)
            assertTrue("$text ends outside the measured width at ${layout.size}", lastGlyph.right <= layout.size.width + 1f)
        }
        val actions = listOf("Workspace browser", "New tab", "Pane 9 of 24, switch pane", "Terminal actions")
            .map { ui.onNodeWithContentDescription(it).assertIsDisplayed().assertHasClickAction() }
        for (action in actions) {
            val node = action.fetchSemanticsNode()
            assertTrue(node.touchBoundsInRoot.height >= with(node.layoutInfo.density) { 47.dp.toPx() })
            assertTrue(action.getUnclippedBoundsInRoot().bottom <= titleTop)
        }
        actions[0].performClick()
        assertEquals("browser", opened)
        actions[1].performClick()
        assertEquals("new", opened)
        actions[2].performClick()
        ui.onNodeWithText("Build pane 1").performClick()
        assertEquals("pane-0", opened)
        actions[3].performClick()
        assertEquals("menu", opened)

        ui.runOnIdle { compactIdentity = true }
        val shortTitle = ui.onNodeWithText("Shell").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(shortTitle.top < actions[0].getUnclippedBoundsInRoot().bottom)
    }

    @Test fun fnShowsKeysWithoutSendingInputUntilTheTerminalHasControl() {
        val store = ViewModelStore()
        val application = ApplicationProvider.getApplicationContext<Application>()
        val preferences = "toolbar-availability-${System.nanoTime()}"
        val model = ui.runOnIdle {
            RexModel(application, preferences).also {
                store.put("dock", it)
                it.changeToolbar(listOf(ToolbarRow("keys", listOf(ToolbarKey.CONTROL.id, ToolbarKey.ARROWS.id, ToolbarKey.FN.id, ToolbarKey.KEYBOARD.id))))
                it.activeClient.close()
            }
        }
        val client = model.activeClient
        val setState = RexConnection::class.java.getDeclaredMethod("setState", AppState::class.java).apply {
            isAccessible = true
        }
        val prompts = RexConnection::class.java.getDeclaredField("hasSemanticPrompts\$delegate").apply {
            isAccessible = true
        }
        @Suppress("UNCHECKED_CAST")
        val hasPrompts = prompts.get(client) as MutableState<Boolean>
        var state by mutableStateOf(AppState(phase = "connected", controlled = true, selectedBlock = "shell"))
        var keyboardTaps = 0
        try {
            ui.runOnIdle { setState.invoke(client, state) }
            ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                Box(Modifier.testTag("Terminal toolbar")) {
                    PaneInputRow(model, client, state, state.controlled, state.connected, false,
                        { keyboardTaps++ }, { false }, onKeyboardSettings = {})
                }
            } }
            val fn = ui.onNodeWithContentDescription("More terminal keys")
            val control = ui.onNodeWithContentDescription("Control")
            val arrows = ui.onNodeWithContentDescription("Arrow keys")
            val f12 = ui.onNodeWithContentDescription("F12")
            val dock = ui.onNodeWithTag("Terminal toolbar").getUnclippedBoundsInRoot()
            val firstKey = control.getUnclippedBoundsInRoot()
            val lastKey = ui.onNodeWithContentDescription("Show keyboard").getUnclippedBoundsInRoot()
            val fnBounds = fn.getUnclippedBoundsInRoot()
            assertEquals(7f, (firstKey.left - dock.left).value, .6f)
            assertEquals(7f, (dock.right - lastKey.right).value, .6f)
            assertEquals(5.5f, (lastKey.top - dock.top).value, .6f) // Includes the divider.
            assertEquals(5f, (dock.bottom - lastKey.bottom).value, .6f)
            assertEquals(4f, (lastKey.left - fnBounds.right).value, .6f)
            assertEquals(48f, (lastKey.bottom - lastKey.top).value, .6f)
            fn.assertIsEnabled().performClick()
            f12.assertIsEnabled()
            ui.runOnIdle {
                state = state.copy(selectedBlock = "editor")
                setState.invoke(client, state)
            }
            f12.assertDoesNotExist()

            fn.performClick()
            f12.assertIsEnabled()
            ui.runOnIdle {
                state = state.copy(controlled = false)
                setState.invoke(client, state)
            }
            f12.assertIsNotEnabled()
            ui.onNodeWithContentDescription("Page Up").assertIsNotEnabled()
            androidx.test.espresso.Espresso.pressBack()
            f12.assertDoesNotExist()
            fn.assertIsEnabled()
            control.assertIsNotEnabled()
            arrows.assertIsNotEnabled()
            ui.onNodeWithContentDescription("Take control and show keyboard").assertIsEnabled().performClick()
            ui.runOnIdle { assertEquals(1, keyboardTaps) }

            ui.runOnIdle { hasPrompts.value = true }
            arrows.assertIsEnabled().performTouchInput { click() }
            ui.onNodeWithContentDescription("Up arrow").assertIsNotEnabled()
            ui.onNodeWithText("Prev command").assertIsEnabled()
            ui.onNodeWithText("Next command").assertIsEnabled()
            androidx.test.espresso.Espresso.pressBack()

            ui.runOnIdle {
                hasPrompts.value = false
                state = state.copy(phase = "preview")
                setState.invoke(client, state)
            }
            control.assertIsNotEnabled()
            arrows.assertIsNotEnabled()
            ui.onNodeWithContentDescription("Take control and show keyboard").assertIsNotEnabled()
            fn.assertIsEnabled().performClick()
            f12.assertIsNotEnabled()
        } finally {
            ui.runOnIdle { store.clear() }
            application.deleteSharedPreferences(preferences)
        }
    }

    @Test fun longPressChoosesAShellForJustOneTab() {
        val launches = mutableListOf<WindowsShell?>()
        ui.setContent {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                PaneStatusBar("Shell", ProgramIdentity.Terminal, null, "connected", true, true, true,
                    onBrowser = {}, defaultShell = WindowsShell.WSL, onNewTab = { launches.add(it) }, onMenu = {})
            }
        }
        val add = ui.onNodeWithContentDescription("New tab")
        add.performTouchInput { longClick() }
        ui.onNodeWithText("WSL").assertIsSelected()
        ui.onNodeWithText("Windows PowerShell (Admin)").performClick()
        add.performClick()
        ui.runOnIdle { assertEquals(listOf(WindowsShell.POWERSHELL_ADMIN, null), launches) }
    }

    @Test fun newTabStaysAvailableWithOrWithoutThePaneSwitcher() {
        val shell = PaneSibling("shell", "Shell", ProgramIdentity.Terminal)
        val editor = PaneSibling("editor", "Editor", ProgramIdentity.Terminal)
        var created = 0
        val panes = mutableStateOf(listOf(shell))
        val ready = mutableStateOf(true)
        ui.setContent {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                PaneStatusBar(
                    title = shell.title, program = shell.program, status = null,
                    phase = if (ready.value) "connected" else "reconnecting", networkAvailable = true,
                    ready = ready.value, controlled = false, siblings = panes.value, selectedId = shell.id,
                    onBrowser = {}, onNewTab = { created++ }, onMenu = {},
                )
            }
        }
        val add = ui.onNodeWithContentDescription("New tab")
        add.assertIsDisplayed().assertIsEnabled().performClick()
        val switcher = ui.onNodeWithContentDescription("Pane 1 of 2, switch pane")
        switcher.assertDoesNotExist()
        ui.runOnIdle { panes.value = listOf(shell, editor) }
        switcher.assertIsDisplayed()
        add.performClick()
        ui.runOnIdle { assertEquals(2, created) }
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
                            onNewTab = {},
                            onSelectPane = { switchedPane = it },
                            onMenu = { menuOpens++ },
                        )
                        PaneInputRow(
                            model, model.activeClient, AppState(), true, true, keyboard.value,
                            { keyboard.value = !keyboard.value }, { false }, onKeyboardSettings = {},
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
                it.changeToolbar(listOf(ToolbarRow("keys", listOf(ToolbarKey.ESCAPE.id, ToolbarKey.ENTER.id, ToolbarKey.FN.id, ToolbarKey.KEYBOARD.id))))
            }
        }
        try {
            ui.setContent {
                ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
                    Box(Modifier.widthIn(max = 360.dp)) {
                        PaneInputRow(
                            model, model.activeClient, AppState(), true, true, false,
                            {}, { false }, onKeyboardSettings = {},
                        )
                    }
                }
            }
            val escBounds = ui.onNodeWithContentDescription("Escape").getUnclippedBoundsInRoot()
            val enterBounds = ui.onNodeWithContentDescription("Enter").getUnclippedBoundsInRoot()
            val fnBounds = ui.onNodeWithContentDescription("More terminal keys").getUnclippedBoundsInRoot()
            val keyboardBounds = ui.onNodeWithContentDescription("Show keyboard").getUnclippedBoundsInRoot()
            assertEquals((escBounds.right - escBounds.left).value, (enterBounds.right - enterBounds.left).value, 1.5f)
            assertTrue("Keys should expand to fill the row", (escBounds.right - escBounds.left).value > 70f)
            for (bounds in listOf(fnBounds, keyboardBounds)) {
                assertEquals((escBounds.right - escBounds.left).value, (bounds.right - bounds.left).value, 1.5f)
                assertEquals(48f, (bounds.bottom - bounds.top).value, 0.6f)
            }

            ui.runOnIdle { model.changeToolbar(listOf(ToolbarLayout.defaultRows.single().let { it.copy(buttons = listOf(ToolbarKey.F12.id) + it.buttons.drop(1)) })) }
            ui.onNodeWithContentDescription("Enter").performScrollTo().assertIsDisplayed()
            ui.onNodeWithContentDescription("F12").performScrollTo().assertIsDisplayed()
            ui.onNodeWithContentDescription("More terminal keys").assertIsDisplayed()
            ui.onNodeWithContentDescription("Show keyboard").assertIsDisplayed()
        } finally {
            ui.runOnIdle { store.clear() }
            application.deleteSharedPreferences(preferences)
        }
    }
}
