package io.github.r1x1.concertina

import android.app.Application
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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

    @Test fun longSettingsTitleWrapsAtLargeTextAndLeavesBackReachable() {
        var backs = 0
        val title = "Add port forward"
        ui.setContent {
            SettingsWindow {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                    Box(Modifier.width(320.dp)) {
                        SettingsDrawer(title, "Back to port forwarding", { backs++ },
                            headerActions = { TextButton(onClick = {}) { Text("Forward", style = SettingsType.row) } }) {
                            Text("Editor content")
                        }
                    }
                }
            }
        }
        val header = ui.onNodeWithText(title)
        val layout = mutableListOf<TextLayoutResult>()
        header.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        val measured = layout.single()
        Assert.assertFalse(measured.didOverflowHeight)
        Assert.assertEquals(title.length, measured.getLineEnd(measured.lineCount - 1, visibleEnd = true))
        for (line in 0 until measured.lineCount) {
            Assert.assertFalse(measured.isLineEllipsized(line))
            Assert.assertTrue("Line extends beyond the title", measured.getLineRight(line) <= measured.size.width + 1)
            val end = measured.getLineEnd(line, visibleEnd = true)
            Assert.assertTrue("A word was split", end == title.length || title[end].isWhitespace())
        }
        ui.onNodeWithText("Forward").assertIsDisplayed().assertIsEnabled()
        Assert.assertTrue(header.getUnclippedBoundsInRoot().bottom <=
            ui.onNodeWithText("Editor content").getUnclippedBoundsInRoot().top)
        ui.onNodeWithContentDescription("Back to port forwarding").performClick()
        ui.runOnIdle { Assert.assertEquals(1, backs) }
    }

    @Test fun offlineAlertHintBelongsToTheUnavailableSwitch() {
        val theme = ThemeCatalog.defaults[0]
        var expectedColor = Color.Unspecified
        ui.setContent {
            ConcertinaTheme(true, theme) {
                val subtitleColor = MaterialTheme.colorScheme.onSurfaceVariant
                SideEffect { expectedColor = subtitleColor }
                BackgroundAlertsSheet(model, onClose = {})
            }
        }
        val hint = "Connect a server to turn on background alerts."
        val taskUpdates = ui.onNode(hasText("Notify about task updates") and
            hasText(hint))
        taskUpdates.assertIsDisplayed().assertIsNotEnabled()
        val layout = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText(hint, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        Assert.assertEquals(expectedColor, layout.single().layoutInput.style.color)
        ui.onNodeWithText("Android notification settings").assertIsEnabled()
        val available = ui.onNode(hasText("Codex attention alerts") and isToggleable()).assertIsEnabled()
        fun thumbContrast(row: SemanticsNodeInteraction): Float {
            val pixels = row.captureToImage().toPixelMap()
            // The 52dp switch sits 24dp from the trailing edge. Sample inside each half.
            val thumbX = pixels.width - with(ui.density) { 60.dp.roundToPx() }
            val trackX = pixels.width - with(ui.density) { 40.dp.roundToPx() }
            val thumb = pixels[thumbX, pixels.height / 2].luminance()
            val track = pixels[trackX, pixels.height / 2].luminance()
            return (maxOf(thumb, track) + .05f) / (minOf(thumb, track) + .05f)
        }
        val activeContrast = thumbContrast(available)
        Assert.assertTrue("Enabled switch thumb blends into its track", activeContrast >= 3f)
        Assert.assertTrue("Disabled thumb is more prominent than enabled", activeContrast > thumbContrast(taskUpdates))
    }

    @Before fun createModel() {
        app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        preferences="settings-screen-test-${System.nanoTime()}"
        ui.runOnUiThread {model=RexModel(app,preferences);store.put("settings",model)}
    }

    @After fun clearModel() {
        ui.runOnUiThread {store.clear()}
        app.deleteSharedPreferences(preferences)
    }

    @Test fun settingsIndexShowsCurrentDestinations() {
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {PreferencesForTest(model)}}
        ui.onNodeWithText("Settings").assertIsDisplayed()
        listOf("Display","Keyboard","File handling","Network","SSH keys","Background alerts","About").forEach {
            ui.onNodeWithText(it).assertIsDisplayed()
        }
        listOf("Tabs by window width","Panes by orientation","Compact top bar","Experimental","Port forwarding").forEach {
            ui.onNodeWithText(it).assertDoesNotExist()
        }
        ui.onNodeWithContentDescription("Close settings").assertIsDisplayed()
    }

    @Test fun fileHandlingSavesJavaScriptAcrossSettingsVisits() {
        var page by mutableStateOf(PreferencesPage.INDEX)
        ui.setContent {ConcertinaTheme(true,ThemeCatalog.defaults[0]) {
            PreferencesForTest(model,page=page,onPage={page=it})
        }}
        ui.onNodeWithText("File handling").performClick()
        val scripts=ui.onNode(hasText("Run JavaScript") and isToggleable())
        scripts.assertIsOn().performClick().assertIsOff()
        ui.onNodeWithContentDescription("Back to settings").performClick()
        ui.onNodeWithText("File handling").performClick()
        scripts.assertIsOff()
        ui.runOnIdle {
            val reopened=RexModel(app,preferences)
            store.put("reopened",reopened)
            Assert.assertFalse(reopened.fileHandling.javaScript)
        }
    }

    @Test fun viewerSizesPersistSeparatelyAcrossFilesAndSettingsReloads() {
        val server=ServerProfile.create("Desktop","http://127.0.0.1")
        val text=indexedText("First line\nSecond line")
        var target by mutableStateOf(FileDownloadTarget(server,"session","pane","/tmp/notes.txt"))
        ui.setContent {MaterialTheme {
            key(target) {
                ProvideFileHandling(model) {FileViewer(target,text,1f,22,22) {}}
            }
        }}
        fun checkSize(size: Int) {
            ui.onNodeWithContentDescription("Reading options").performClick()
            ui.onNodeWithText("Text size · $size").assertIsDisplayed()
        }
        checkSize(12)
        ui.onNodeWithContentDescription("Smaller text").assertIsNotEnabled()
        repeat(2) {ui.onNodeWithContentDescription("Larger text").performClick()}
        ui.onNodeWithText("Text size · 14").assertIsDisplayed()
        ui.runOnIdle {target=target.copy(path="/tmp/Main.kt")}
        checkSize(12)
        ui.onNodeWithContentDescription("Larger text").performClick()
        ui.runOnIdle {
            model=RexModel(app,preferences)
            store.put("settings",model)
            target=target.copy(path="/tmp/other.txt",line=2)
        }
        checkSize(14)
        repeat(2) {ui.onNodeWithContentDescription("Smaller text").performClick()}
        ui.runOnIdle {
            Assert.assertEquals(FileHandling(codeSize=13,readingSize=12),FileHandling.load(app.getSharedPreferences(preferences,0)))
            target=target.copy(path="/tmp/events.log",line=null)
        }
        checkSize(13)
    }

    @Test fun fileDefaultsRoundTripAndResetOnlyAfterConfirmation() {
        val custom=FileHandling(javaScript=false,sourceFormats=setOf(SourceFormat.MARKDOWN,SourceFormat.JSON),
            wrapText=false,wrapLogs=true,lineNumbers=false,codeSize=16,readingSize=20,
            imageBackground=ImageBackground.LIGHT,animateImages=false,autoplay=true,muteVideos=true,
            pdfThumbnails=true,tableHeader=TableHeader.DATA,sortArchive=true)
        val saved=app.getSharedPreferences(preferences,0)
        ui.runOnIdle {
            model.changeFileHandling(custom)
            Assert.assertEquals(custom,FileHandling.load(saved))
        }
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
            PreferencesForTest(model,page=PreferencesPage.FILES)
        }}
        ui.onNodeWithText("Markdown, JSON").performClick()
        ui.onNodeWithText("Markdown").assertIsOn().performClick()
        ui.onNodeWithText("CSV and TSV").assertIsOff().performClick()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithText("JSON, CSV and TSV").assertIsDisplayed()
        ui.onNodeWithText("Text sizes").performClick()
        ui.onNodeWithContentDescription("Larger code text").performClick()
        ui.onNodeWithContentDescription("Smaller reading text").performClick()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithText("Code 17 · Reading 19").assertIsDisplayed()
        val list=ui.onNode(hasScrollToIndexAction())
        fun row(label: String): SemanticsNodeInteraction {
            list.performScrollToNode(hasText(label))
            return ui.onNodeWithText(label)
        }
        row("Image background").performClick()
        ui.onNodeWithText("Dark").performClick()
        row("First row in tables").performClick()
        ui.onNodeWithText("Column names").performClick()
        row("Reset file settings").performClick()
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle {
            Assert.assertEquals(custom.copy(sourceFormats=setOf(SourceFormat.JSON,SourceFormat.DELIMITED),
                codeSize=17,readingSize=19,imageBackground=ImageBackground.DARK,tableHeader=TableHeader.HEADER),
                FileHandling.load(saved))
        }
        row("Reset file settings").performClick()
        ui.onNodeWithText("Reset").performClick()
        ui.onNodeWithText("Reset file settings").assertIsNotEnabled()
        ui.runOnIdle {
            Assert.assertEquals(FileHandling(),model.fileHandling)
            Assert.assertEquals(FileHandling(),FileHandling.load(saved))
        }
    }

    @Test fun headerAndSystemBackReturnToTheSameSettingsPage() {
        var page by mutableStateOf(PreferencesPage.INDEX)
        var editingToolbar by mutableStateOf(false)
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
            SettingsWindow(depth=if(editingToolbar) 2 else 0,
                backDescription="Back to keyboard".takeIf {editingToolbar}) {
                if(editingToolbar) KeyboardToolbarSheet(model.toolbarRows,model.toolbarButtons,model::changeToolbar,onClose={editingToolbar=false})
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
        ui.onNodeWithContentDescription("Back to settings").performClick()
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

    @Test fun keyboardSettingsOpenTheSharedFnEditorAndSaveItIndependentlyOfTheToolbar() {
        var open by mutableStateOf(false)
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
            SettingsWindow {
                if (open) FnMenuSheet(model.fnMenu, model.toolbarButtons, model::changeFnMenu) { open = false }
                else PreferencesForTest(model, page = PreferencesPage.KEYBOARD, onFnMenu = { open = true })
            }
        } }
        ui.onNodeWithText("Fn menu").performClick()
        ui.onNodeWithText("Navigation").performClick()
        ui.onNodeWithContentDescription("Remove Home").performClick()
        ui.runOnIdle {
            model.changeToolbar(emptyList())
            val restored = RexModel(app, preferences)
            store.put("restored", restored)
            Assert.assertEquals(model.fnMenu, restored.fnMenu)
            Assert.assertFalse(restored.fnMenu.flatMap { it.buttons }.any { it == "home" || it == "enter" })
        }
    }

    @Test fun renamingThenDeletingAMacroKeepsItsPositionThenRemovesIt() {
        ui.runOnIdle {
            val original = model.fnMacros.first()
            val section = FnMenuSection("mixed", "Tools", listOf("paste", "macro:${original.id}", "f1"))
            model.changeFnMenu(listOf(section))
            model.saveFnMacros(listOf(original.copy(label = "New label")))
            Assert.assertEquals(listOf(section), model.fnMenu)
            model.saveFnMacros(emptyList())
            val restored = RexModel(app, preferences)
            store.put("restored", restored)
            Assert.assertEquals(listOf("paste", "f1"), restored.fnMenu.single().buttons)
        }
    }

    @Test fun keyboardSettingsLetYouEditAddAndDeleteMacros() {
        var listOpen by mutableStateOf(false)
        ui.setContent { ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
            SettingsWindow(depth = if (listOpen) 2 else 1) {
                if (listOpen) FnMacrosSheet(model.fnMacros, model::saveFnMacros, onClose = { listOpen = false })
                else PreferencesForTest(model, page = PreferencesPage.KEYBOARD, onFnMacros = { listOpen = true })
            }
        } }
        ui.onNodeWithText("Macros").performClick()
        ui.onNodeWithText("Claude").performClick()
        ui.onNodeWithText("Show in Fn menu").assertDoesNotExist()
        ui.onNodeWithText("Name").performTextReplacement("Claude Code")
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithText("Claude Code").assertIsDisplayed()

        ui.onNodeWithText("Add macro").performClick()
        ui.onNodeWithText("Save").assertIsNotEnabled()
        ui.onNodeWithText("Name").performTextInput("Status")
        ui.onNodeWithText("Sequence").performTextInput("git status<Enter>")
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithText("Status").assertIsDisplayed().performClick()
        ui.onNodeWithText("Delete macro").performScrollTo().performClick()
        ui.onNodeWithText("Status").assertDoesNotExist()

        ui.runOnIdle {
            val stored = app.getSharedPreferences(preferences, 0).getString("fn_macros", null)
            Assert.assertEquals(model.fnMacros, FnMacroConfig.restore(stored))
            Assert.assertEquals(FnMenuLayout.defaults, model.fnMenu)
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
        joystick.performScrollTo().assertIsOn().performClick().assertIsOff()
        ui.onNode(hasText("Android Enter sends") and isToggleable())
            .performScrollTo().assertIsOn().performClick().assertIsOff()
        ui.onNode(hasText("Adaptive toolbar Enter") and isToggleable())
            .performScrollTo().assertIsOn().performClick().assertIsOff()
        ui.onNode(hasText("Hide keyboard after sending a prompt") and isToggleable()).performScrollTo().assertIsOff()
        ui.onNodeWithText("Hold").performScrollTo().assertIsSelected()
        ui.onNodeWithText("Double tap").performScrollTo().performClick().assertIsSelected()
        ui.runOnIdle {
            Assert.assertFalse(model.arrowJoystickEnabled)
            Assert.assertFalse(model.enterSubmits)
            Assert.assertFalse(model.separateSendAndNewline)
            Assert.assertEquals(ControlShortcutGesture.DOUBLE_TAP,model.shortcutGesture)
            val restored = RexModel(app, preferences)
            store.put("restored", restored)
            Assert.assertFalse(restored.enterSubmits)
            Assert.assertFalse(restored.separateSendAndNewline)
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
        ui.onNodeWithText("Workspace view").assertDoesNotExist()
        ui.onNode(hasText("Terminal text size") and hasText("11 sp")).assertIsDisplayed()
        ui.onNode(hasText("Immersive mode") and isToggleable()).performScrollTo().assertIsOff()
        ui.onNodeWithText("Keep screen awake").performScrollTo().performClick()
        ui.onNode(hasText("System default") and isSelected()).assertIsDisplayed()
        ui.onNodeWithText("While a terminal is visible").performClick()
        ui.runOnIdle {Assert.assertEquals(KeepScreenAwake.VISIBLE,model.keepScreenAwake)}
        ui.onNodeWithText("Appearance").assertIsDisplayed()
        ui.onNodeWithText("Terminal text size").assertIsDisplayed()
    }

    @Test fun displaySummarizesModeAndTheCurrentPalette() {
        ui.setContent {
            val dark = model.appearance == Appearance.DARK
            ConcertinaTheme(dark,model.theme(dark)) {PreferencesForTest(model,page=PreferencesPage.DISPLAY)}
        }
        ui.onNodeWithText("System · Device colors").assertIsDisplayed()
        ui.runOnIdle { model.changeAppearance(Appearance.DARK) }
        ui.onNodeWithText("Dark · Device dim").assertIsDisplayed()
        ui.runOnIdle { model.chooseTheme("graphite") }
        ui.onNodeWithText("Dark · Graphite").assertIsDisplayed()
    }
}

@Composable private fun PreferencesForTest(model: RexModel,page: PreferencesPage=PreferencesPage.INDEX,
    onPage: (PreferencesPage)->Unit={},onToolbar: ()->Unit={},onFnMenu: ()->Unit={},onFnMacros: ()->Unit={}) {
    PreferencesSheet(model,onAppearance={},onFont={},onToolbar=onToolbar,onControlItems={},onFnMenu=onFnMenu,onFnMacros=onFnMacros,
        onNetwork={},onSshKeys={},onAlerts={},onAbout={},onClose={},page=page,onPage=onPage)
}
