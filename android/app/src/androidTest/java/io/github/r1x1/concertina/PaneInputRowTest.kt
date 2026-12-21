package io.github.r1x1.concertina

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class PaneInputRowTest {
    @get:Rule val ui=createComposeRule()

    @Test fun codexComplementaryActionUsesTheSelectedBlockProgram() {
        val application=ApplicationProvider.getApplicationContext<Application>()
        val preferences="pane-input-row-test-${System.nanoTime()}"
        val store=ViewModelStore()
        lateinit var model: RexModel
        ui.runOnIdle {
            model=RexModel(application,preferences)
            store.put("model",model)
            model.changeToolbar(listOf(ToolbarRow("enter", listOf(ToolbarKey.ENTER.id, ToolbarKey.FN.id, ToolbarKey.KEYBOARD.id))))
            model.changeSeparateSendAndNewline(true)
            model.changeEnterSubmits(true)
        }
        val block="codex-block"
        val state=AppState(selectedBlock=block,programs=mapOf(block to ProgramIdentity.resolve(listOf("codex"))))
        try {
            ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
                PaneInputRow(model,model.activeClient,state,controlled=true,ready=true,keyboard=true,
                    onKeyboard={},paste={false},onKeyboardSettings={})
            }}
            ui.onNodeWithContentDescription("Insert newline").assertExists()
            ui.onNodeWithContentDescription("Send prompt").assertDoesNotExist()

            ui.runOnIdle {model.changeEnterSubmits(false)}
            ui.onNodeWithContentDescription("Send prompt").assertExists()
            ui.onNodeWithContentDescription("Insert newline").assertDoesNotExist()
            ui.onNodeWithContentDescription("More terminal keys").performClick()
            ui.onNodeWithText("Send prompt").assertDoesNotExist()
            ui.onNodeWithText("Customize toolbar").assertDoesNotExist()
            androidx.test.espresso.Espresso.pressBack()

            ui.runOnIdle {model.changeToolbar(listOf(ToolbarRow("fn", listOf(ToolbarKey.FN.id))))}
            ui.onNodeWithContentDescription("Send prompt").assertDoesNotExist()
            ui.onNodeWithContentDescription("More terminal keys").performClick()
            ui.onNodeWithText("Send prompt").assertDoesNotExist()
            ui.runOnIdle { model.changeFnMenu(listOf(FnMenuSection("submit", "Submit", listOf("enter")))) }
            ui.onNodeWithText("Send prompt").assertExists()
        } finally {
            ui.runOnIdle {store.clear()}
            application.deleteSharedPreferences(preferences)
        }
    }

    @Test fun shortcutToolbarAppearsEvenWhenKeyboardIsClosed() {
        val application=ApplicationProvider.getApplicationContext<Application>()
        val preferences="pane-input-row-closed-${System.nanoTime()}"
        val store=ViewModelStore()
        lateinit var model: RexModel
        ui.runOnIdle {
            model=RexModel(application,preferences)
            store.put("model",model)
            model.changeToolbar(listOf(ToolbarRow("keys", listOf(ToolbarKey.ESCAPE.id, ToolbarKey.ENTER.id, ToolbarKey.FN.id, ToolbarKey.KEYBOARD.id))))
            model.changeSeparateSendAndNewline(true)
            model.changeEnterSubmits(false)
        }
        val block="codex-block"
        val state=AppState(selectedBlock=block,programs=mapOf(block to ProgramIdentity.resolve(listOf("codex"))))
        try {
            ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
                PaneInputRow(model,model.activeClient,state,controlled=true,ready=true,keyboard=false,
                    onKeyboard={},paste={false},onKeyboardSettings={})
            }}
            ui.onNodeWithContentDescription("Escape").assertIsDisplayed()
            ui.onNodeWithContentDescription("Send prompt").assertIsDisplayed()
            ui.onNodeWithContentDescription("Show keyboard").assertIsDisplayed()
            fun buttonFill(description: String) = ui.onNodeWithContentDescription(description)
                .captureToImage().toPixelMap().let { it[it.width / 8, it.height / 2] }
            assertEquals(buttonFill("More terminal keys"), buttonFill("Show keyboard"))
        } finally {
            ui.runOnIdle {store.clear()}
            application.deleteSharedPreferences(preferences)
        }
    }

    @Test fun savedToolbarRowsShowKeysShortcutsAndMacrosInTheirOwnRows() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val preferences = "pane-input-rows-${System.nanoTime()}"
        val store = ViewModelStore()
        val shortcut = ToolbarButton.Shortcut(ControlShortcut("Switch pane", "w + w"))
        val macro = ToolbarButton.Macro(FnMacro("status", "Status", "git status<Enter>"))
        lateinit var model: RexModel
        ui.runOnIdle {
            val initial = RexModel(application, preferences)
            store.put("initial", initial)
            initial.saveControlShortcuts(ControlShortcutConfig.editorText(listOf(shortcut.shortcut)))
            initial.saveFnMacros(listOf(macro.macro))
            initial.changeToolbar(listOf(
                ToolbarRow("mixed", listOf(ToolbarKey.TAB.id, shortcut.id, macro.id, ToolbarKey.F1.id, ToolbarKey.F2.id)),
                ToolbarRow("navigation", listOf(ToolbarKey.HOME.id)),
                ToolbarRow("empty"),
                ToolbarRow("keys", listOf(ToolbarKey.ESCAPE.id, ToolbarKey.FN.id, ToolbarKey.KEYBOARD.id)),
            ))
            model = RexModel(application, preferences)
            store.put("model", model)
        }
        try {
            ui.setContent {
                ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
                    PaneInputRow(model, model.activeClient, AppState(), controlled = true, ready = true, keyboard = false,
                        onKeyboard = {}, paste = { false }, onKeyboardSettings = {})
                }
            }
            fun bounds(description: String) = ui.onNodeWithContentDescription(description)
                .assertIsDisplayed().getUnclippedBoundsInRoot()
            val buttons = listOf("Tab", "Switch pane", "Status", "F1", "F2").map(::bounds)
            val first = buttons.first()
            val home = bounds("Home")
            val escape = bounds("Escape")
            val keyboard = bounds("Show keyboard")
            for (button in buttons) assertEquals(first.top, button.top)
            // Equal weights divide whole pixels. At 220 dpi a single pixel is 0.73dp.
            val widths = buttons.map { with(ui.density) { (it.right - it.left).roundToPx() } }
            val quotient = widths.sum() / widths.size
            val remainder = widths.sum() % widths.size
            assertEquals(List(widths.size) { quotient + if (it < remainder) 1 else 0 }, widths.sortedDescending())
            val buttonGap = (buttons[1].left - first.right).value
            assertEquals(buttonGap, (home.top - first.bottom).value, .6f)
            assertEquals(buttonGap, (escape.top - home.bottom).value, .6f)
            assertEquals(escape.left, first.left)
            assertEquals(keyboard.right, buttons.last().right)
            assertEquals(escape.top, bounds("More terminal keys").top)
            assertEquals(escape.top, keyboard.top)
        } finally {
            ui.runOnIdle { store.clear() }
            application.deleteSharedPreferences(preferences)
        }
    }

    @Test fun toolbarAndFnButtonsRefreshWhenTheInputTargetChanges() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val preferences = "pane-input-target-${System.nanoTime()}"
        val store = ViewModelStore()
        val model = ui.runOnUiThread {
            RexModel(application, preferences).also {
                store.put("model", it)
                it.changeToolbar(listOf(ToolbarRow("tools", listOf("paste", "fn"))))
                it.changeFnMenu(listOf(FnMenuSection("tools", "Tools", listOf("copy-viewport"))))
            }
        }
        val calls = mutableListOf<String>()
        try {
            ui.setContent {
                ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
                    PaneInputRow(model, model.activeClient, AppState(), controlled = true, ready = true, keyboard = false,
                        onKeyboard = {}, paste = { calls.add("paste"); true },
                        onCopyViewport = { calls.add("copy") }, onKeyboardSettings = {})
                }
            }
            repeat(2) {
                ui.onNodeWithContentDescription("Paste").performClick()
                ui.onNodeWithContentDescription("More terminal keys").performClick()
                ui.onNodeWithContentDescription("Copy viewport").performClick()
                ui.runOnIdle { model.activeClient.cancelKeyRepeats() }
            }
            ui.runOnIdle { assertEquals(listOf("paste", "copy", "paste", "copy"), calls) }
        } finally {
            ui.runOnIdle { store.clear() }
            application.deleteSharedPreferences(preferences)
        }
    }

    @Test fun savedToolbarsGainTheOldFixedButtonsOnceAndAnEmptyToolbarTakesNoSpace() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val preferences = "pane-input-upgrade-${System.nanoTime()}"
        val store = ViewModelStore()
        application.getSharedPreferences(preferences, 0).edit().putString("keyboard_toolbar", "escape,tab").commit()
        fun open(key: String) = ui.runOnIdle { RexModel(application, preferences).also { store.put(key, it) } }
        try {
            val upgraded = open("upgraded")
            assertEquals(listOf("escape", "tab", "write", "fn", "keyboard"), upgraded.toolbarRows.single().buttons)
            var writes = 0
            ui.setContent {
                ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
                    PaneInputRow(upgraded, upgraded.activeClient, AppState(), controlled = true, ready = true, keyboard = false,
                        onKeyboard = {}, paste = { false }, onWrite = { writes++ }, onKeyboardSettings = {})
                }
            }
            ui.onNodeWithContentDescription("Write a prompt").performClick()
            ui.runOnIdle { assertEquals(1, writes); upgraded.changeToolbar(emptyList()) }
            for (label in listOf("Write a prompt", "More terminal keys", "Show keyboard")) {
                ui.onNodeWithContentDescription(label).assertDoesNotExist()
            }
            assertEquals(emptyList<String>(), open("reopened").toolbarRows.single().buttons)
            val saved = application.getSharedPreferences(preferences, 0)
            saved.edit().clear().commit()
            repeat(2) { assertEquals(ToolbarLayout.defaultRows, open("new install $it").toolbarRows) }
            saved.edit().remove("toolbar_rows").commit()
            assertEquals(ToolbarLayout.addActions(ToolbarLayout.oldDefaultRows), open("never edited").toolbarRows)
        } finally {
            ui.runOnIdle { store.clear() }
            application.deleteSharedPreferences(preferences)
        }
    }

    @Test fun toolbarFunctionButtonsDispatchActionsAndRespectControlState() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val preferences = "pane-input-functions-${System.nanoTime()}"
        val store = ViewModelStore()
        lateinit var model: RexModel
        ui.runOnIdle {
            model = RexModel(application, preferences)
            store.put("model", model)
            model.changeToolbar(listOf(
                ToolbarRow("fn", listOf(
                    ToolbarKey.PASTE.id,
                    ToolbarKey.ATTACH_FILE.id,
                    ToolbarKey.ATTACH_IMAGE.id,
                    ToolbarKey.COPY_VIEWPORT.id,
                )),
            ))
        }
        val calls = mutableListOf<String>()
        var controlled by mutableStateOf(false)
        var state by mutableStateOf(AppState())
        try {
            ui.setContent {
                ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
                    PaneInputRow(
                        model = model,
                        client = model.activeClient,
                        state = state,
                        controlled = controlled,
                        ready = true,
                        keyboard = false,
                        onKeyboard = {},
                        paste = { calls.add("paste"); true },
                        onAttachFile = { calls.add("attach file") },
                        onAttachImage = { calls.add("attach image") },
                        onCopyViewport = { calls.add("copy viewport") },
                        onKeyboardSettings = {},
                    )
                }
            }
            ui.onNodeWithContentDescription("Paste").assertIsNotEnabled()
            ui.onNodeWithContentDescription("Attach file").assertIsNotEnabled()
            ui.onNodeWithContentDescription("Attach image").assertIsNotEnabled()
            ui.onNodeWithContentDescription("Copy viewport").assertIsEnabled().performClick()
            ui.runOnIdle {
                assertEquals(listOf("copy viewport"), calls)
                controlled = true
            }
            ui.onNodeWithContentDescription("Paste").assertIsEnabled().performClick()
            ui.onNodeWithContentDescription("Attach file").assertIsEnabled().performClick()
            ui.onNodeWithContentDescription("Attach image").assertIsEnabled().performClick()
            val browser = BlockItem("pane", "Files", BlockDetails(creator = "com.superlogical.fs", flavor = FileBrowserFlavor))
            for (restricted in listOf(
                AppState(serverInfo = RexServerInfo(negotiatedRevision = 47)),
                AppState(selectedBlock = browser.id, windows = listOf(WindowItem("w", "Tab", listOf(browser)))),
            )) {
                ui.runOnIdle { state = restricted }
                ui.onNodeWithContentDescription("Attach file").assertDoesNotExist()
                ui.onNodeWithContentDescription("Attach image").assertDoesNotExist()
                ui.onNodeWithContentDescription("Copy viewport").assertIsEnabled()
            }
            ui.runOnIdle {
                state = AppState()
                assertEquals(listOf("copy viewport", "paste", "attach file", "attach image"), calls)
                calls.clear()
                model.changeFnMenu(listOf(FnMenuSection("actions", "Actions", model.toolbarRows.single().buttons)))
                model.changeToolbar(listOf(ToolbarRow("fn", listOf(ToolbarKey.FN.id))))
                controlled = false
            }
            val fn = ui.onNodeWithContentDescription("More terminal keys")
            fn.performClick()
            ui.onNodeWithContentDescription("Paste").assertIsNotEnabled()
            ui.onNodeWithContentDescription("Attach file").assertIsNotEnabled()
            ui.onNodeWithContentDescription("Attach image").assertIsNotEnabled()
            ui.onNodeWithContentDescription("Copy viewport").assertIsEnabled().performClick()
            ui.runOnIdle { controlled = true }
            for (label in listOf("Paste", "Attach file", "Attach image")) {
                fn.performClick()
                ui.onNodeWithContentDescription(label).assertIsEnabled().performClick()
            }
            ui.runOnIdle { assertEquals(listOf("copy viewport", "paste", "attach file", "attach image"), calls) }
        } finally {
            ui.runOnIdle { store.clear() }
            application.deleteSharedPreferences(preferences)
        }
    }
}
