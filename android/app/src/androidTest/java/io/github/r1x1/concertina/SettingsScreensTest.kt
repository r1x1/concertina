package io.github.r1x1.concertina

import android.app.Application
import android.os.Build
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsScreensTest {
    @get:Rule val ui=createComposeRule()
    private lateinit var app: Application
    private lateinit var model: RexModel
    private lateinit var preferences: String
    private val store=ViewModelStore()

    @Before fun createModel() {
        app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        preferences="settings-screen-test-${System.nanoTime()}"
        ui.runOnUiThread {model=RexModel(app,preferences);store.put("settings",model)}
    }

    @After fun clearModel() {
        ui.runOnUiThread {store.clear()}
        app.deleteSharedPreferences(preferences)
    }

    @Test fun indexContainsOnlyCurrentPreferenceDestinations() {
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {PreferencesForTest(model)}}
        listOf("Display","Keyboard","Network","SSH keys","Background alerts","About").forEach {
            ui.onNodeWithText(it).assertIsDisplayed()
        }
        listOf("Tabs by window width","Panes by orientation","Compact top bar","Experimental","Port forwarding").forEach {
            ui.onNodeWithText(it).assertDoesNotExist()
        }
        ui.onNodeWithContentDescription("Close preferences").assertIsDisplayed()
    }

    @Test fun headerAndSystemBackReturnToTheSamePreferenceParent() {
        var page by mutableStateOf(PreferencesPage.INDEX)
        var editingToolbar by mutableStateOf(false)
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
            SettingsWindow(depth=if(editingToolbar) 2 else 0,
                backDescription="Back to keyboard".takeIf {editingToolbar}) {
                if(editingToolbar) KeyboardToolbarSheet(model.toolbarKeys,model::changeToolbar,onClose={editingToolbar=false})
                else PreferencesForTest(model,page=page,onPage={page=it},onToolbar={editingToolbar=true})
            }
        }}
        ui.onNodeWithText("Keyboard").performClick()
        ui.onNodeWithText("Ctrl shortcuts").assertIsDisplayed()
        ui.onNodeWithText("Keyboard toolbar").assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("Back to keyboard").assertIsDisplayed()
        ui.onNodeWithText("Arrow joystick").assertDoesNotExist()
        androidx.test.espresso.Espresso.pressBack()
        ui.onNodeWithText("Arrow joystick").assertIsDisplayed()
        ui.onNodeWithText("Keyboard toolbar").performClick()
        ui.onNodeWithContentDescription("Back to keyboard").performClick()
        ui.onNodeWithText("Arrow joystick").assertIsDisplayed()
        ui.onNodeWithContentDescription("Back to preferences").performClick()
        ui.onNodeWithText("Background alerts").assertIsDisplayed()
    }

    @Test fun pendingChangesBlockBothBackActionsUntilDismissIsEnabled() {
        var dismissEnabled by mutableStateOf(false)
        var closed = false
        var returned = false
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
            SettingsDrawer("Editor","Close editor",onClose={closed=true},
                onBack={returned=true},backDescription="Back to settings",dismissEnabled=dismissEnabled) {}
        }}
        ui.onNodeWithContentDescription("Back to settings").assertIsNotEnabled()
        androidx.test.espresso.Espresso.pressBack()
        ui.runOnIdle {
            Assert.assertFalse(closed)
            Assert.assertFalse(returned)
            dismissEnabled=true
        }
        ui.onNodeWithContentDescription("Back to settings").assertIsEnabled()
        androidx.test.espresso.Espresso.pressBack()
        ui.runOnIdle {
            Assert.assertFalse(closed)
            Assert.assertTrue(returned)
        }
    }

    @Test fun terminalVoiceTypingIsOffByDefaultAndRemembersOptIn() {
        ui.setContent { ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
            PreferencesForTest(model, page = PreferencesPage.KEYBOARD)
        } }
        ui.onNode(hasText("Terminal voice typing") and isToggleable())
            .performScrollTo().assertIsOff().performClick().assertIsOn()
        ui.runOnIdle {
            Assert.assertTrue(model.terminalVoiceTyping)
            val restored = RexModel(app, preferences)
            store.put("restored", restored)
            Assert.assertTrue(restored.terminalVoiceTyping)
        }
    }

    @Test fun keyboardBehaviorWritesThroughTheModel() {
        ui.setContent {ConcertinaTheme(true,ThemeCatalog.defaults[0]) {
            PreferencesForTest(model,page=PreferencesPage.KEYBOARD)
        }}
        val joystick=ui.onNode(hasText("Arrow joystick") and isToggleable())
        joystick.assertIsOn().performClick().assertIsOff()
        ui.onNode(hasText("Android Enter sends") and isToggleable()).assertIsOff().performClick().assertIsOn()
        ui.onNodeWithText("Double tap").performScrollTo().performClick().assertIsSelected()
        ui.runOnIdle {
            Assert.assertFalse(model.arrowJoystickEnabled)
            Assert.assertTrue(model.enterSubmits)
            Assert.assertEquals(ControlShortcutGesture.DOUBLE_TAP,model.shortcutGesture)
        }
        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.S) {
            ui.onNode(hasText("Use system colors") and isToggleable()).performScrollTo().assertIsOff().performClick().assertIsOn()
            ui.runOnIdle {Assert.assertTrue(model.toolbarSystemColors)}
        }
    }

    @Test fun newPanesDefaultToRightAndRememberBelow() {
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
            PreferencesForTest(model, page = PreferencesPage.DISPLAY)
        } }
        ui.onNodeWithText("Right").performScrollTo().assertIsSelected()
        ui.onNodeWithText("Below").performClick().assertIsSelected()
        ui.runOnIdle {
            val restored = RexModel(app, preferences)
            store.put("restored", restored)
            Assert.assertEquals(PaneSplit.BELOW, restored.newPaneDirection)
        }
        ui.onNodeWithText("Right").performClick().assertIsSelected()
        ui.runOnIdle { Assert.assertEquals(PaneSplit.RIGHT, model.newPaneDirection) }
    }

    @Test fun displayKeepsThreeScreenAwakeModes() {
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
            PreferencesForTest(model,page=PreferencesPage.DISPLAY)
        }}
        ui.onNodeWithText("Keep screen awake").performClick()
        ui.onNodeWithText("While a terminal is visible").performClick()
        ui.runOnIdle {Assert.assertEquals(KeepScreenAwake.VISIBLE,model.keepScreenAwake)}
        ui.onNodeWithText("Appearance").assertIsDisplayed()
        ui.onNodeWithText("Terminal text size").assertIsDisplayed()
    }
}

@Composable private fun PreferencesForTest(model: RexModel,page: PreferencesPage=PreferencesPage.INDEX,
    onPage: (PreferencesPage)->Unit={},onToolbar: ()->Unit={}) {
    PreferencesSheet(model,onAppearance={},onFont={},onToolbar=onToolbar,onControlItems={},
        onNetwork={},onSshKeys={},onAlerts={},onAbout={},onClose={},page=page,onPage=onPage)
}
