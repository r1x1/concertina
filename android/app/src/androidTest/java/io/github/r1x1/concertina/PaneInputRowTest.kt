package io.github.r1x1.concertina

import android.app.Application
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
            model.changeToolbar(listOf(ToolbarKey.ENTER))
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

            ui.runOnIdle {model.changeToolbar(emptyList())}
            ui.onNodeWithContentDescription("Send prompt").assertDoesNotExist()
            ui.onNodeWithContentDescription("More terminal keys").performClick()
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
            model.changeToolbar(listOf(ToolbarKey.ESCAPE,ToolbarKey.ENTER))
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
}
