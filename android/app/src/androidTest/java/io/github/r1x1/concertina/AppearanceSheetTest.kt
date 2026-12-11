package io.github.r1x1.concertina

import android.app.Application
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AppearanceSheetTest {
    @get:Rule val ui=createComposeRule()
    private val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    private val themes=ThemeCatalog.load(app)
    @Test fun devicePalettesUseTheAndroidSchemeForTheirOwnMode() {
        var theme by mutableStateOf(SystemTheme.Light)
        ui.setContent {
            val context = LocalContext.current
            val dark = theme.dark
            val expected = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            } else {
                if (dark) darkColorScheme() else lightColorScheme()
            }
            ConcertinaTheme(dark, theme) {
                val scheme = MaterialTheme.colorScheme
                val palette = LocalTerminalPalette.current
                assertEquals(expected.primary, scheme.primary)
                if (theme == SystemTheme.Dim) {
                    assertTrue(scheme.background.luminance() > expected.background.luminance())
                    assertTrue(scheme.surface.luminance() > expected.surface.luminance())
                } else {
                    assertEquals(expected.background, scheme.background)
                    assertEquals(expected.surface, scheme.surface)
                }
                assertEquals(scheme.surface.toArgb(), palette.background)
                assertEquals(expected.onSurface.toArgb(), palette.foreground)
                assertEquals(expected.primary.toArgb(), palette.accent)
            }
        }
        for (variant in listOf(SystemTheme.Black, SystemTheme.Dim)) {
            ui.runOnIdle {theme=variant}
            ui.waitForIdle()
        }
    }

    @Test fun onlyActivePalettesAppearAndChoicesAreKeptForEachMode() {
        var light by mutableStateOf<AppTheme>(SystemTheme.Light)
        var dark by mutableStateOf<AppTheme>(SystemTheme.Dim)
        var mode by mutableStateOf(Appearance.DARK)
        var androidDark by mutableStateOf(false)
        ui.setContent {
            val active = when (mode) {
                Appearance.SYSTEM -> if (androidDark) dark else light
                Appearance.LIGHT -> light
                Appearance.DARK -> dark
            }
            ConcertinaTheme(active.dark,active) {AppearanceSheet(mode,themes,light,dark,{mode=it},{id->
                val theme=themes.single {it.id==id}
                if(theme.dark) dark=theme else light=theme
            },onClose={})}
        }
        val deviceLight = ui.onNodeWithContentDescription("Device colors, Light palette")
        val deviceDim = ui.onNodeWithContentDescription("Device dim, Dark palette")
        val deviceBlack = ui.onNodeWithContentDescription("Device black, Dark palette")
        deviceDim.assertIsDisplayed().assertIsSelected()
        deviceBlack.performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithText("In use · Device black").assertIsDisplayed()
        deviceDim.performClick().assertIsSelected()
        ui.onNodeWithText("In use · Device dim").assertIsDisplayed()
        ui.onNodeWithContentDescription("Graphite, Dark palette").performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithText("In use · Graphite").assertIsDisplayed()
        ui.onNodeWithText("Appearance").assertIsDisplayed()

        deviceLight.assertDoesNotExist()
        ui.onNodeWithText("Light palette").assertDoesNotExist()
        ui.onNodeWithText("Light").performClick().assertIsSelected()
        deviceLight.assertIsDisplayed().assertIsSelected()
        deviceDim.assertDoesNotExist()
        deviceBlack.assertDoesNotExist()
        ui.onNodeWithText("Dark palette").assertDoesNotExist()
        ui.onNodeWithContentDescription("Folio, Light palette").performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithText("In use · Folio").assertIsDisplayed()
        ui.runOnIdle {assertEquals(Appearance.LIGHT,mode);assertEquals("selene-graphite",dark.id)}

        val viewport = ui.onNode(hasScrollAction())
        viewport.performSemanticsAction(SemanticsActions.ScrollBy) {it(0f,10_000f)}
        val lastChoice = ui.onNodeWithContentDescription("Pumice, Light palette").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(lastChoice.bottom-lastChoice.top>=55.dp)
        assertTrue(viewport.getUnclippedBoundsInRoot().bottom-lastChoice.bottom>=23.dp)

        ui.onNodeWithText("Dark").performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithText("In use · Graphite").assertIsDisplayed()
        deviceLight.assertDoesNotExist()
        ui.onNodeWithText("System").performClick().assertIsSelected()
        ui.onNodeWithText("In use · Folio").assertIsDisplayed()
        deviceDim.assertDoesNotExist()
        deviceBlack.assertDoesNotExist()
        ui.runOnIdle {androidDark=true}
        ui.onNodeWithText("In use · Graphite").assertIsDisplayed()
        deviceLight.assertDoesNotExist()
        ui.runOnIdle {androidDark=false}
        ui.onNodeWithText("In use · Folio").assertIsDisplayed()
        deviceLight.performClick().assertIsSelected()
        ui.onNodeWithText("In use · Device colors").assertIsDisplayed()
        ui.runOnIdle {assertEquals(Appearance.SYSTEM,mode);assertSame(SystemTheme.Light,light);assertEquals("selene-graphite",dark.id)}
    }
    @Test fun portraitFontSizeChangesOneSpAtATime() {
        var size by mutableFloatStateOf(10.5f)
        ui.setContent {MaterialTheme {FontSizeDialog(size,{size=it},onClose={})}}
        ui.onNodeWithText("10.5 sp").assertIsDisplayed()
        ui.runOnIdle {size=10f}
        ui.onNodeWithContentDescription("Increase font size").performClick();ui.onNodeWithText("11 sp").assertIsDisplayed()
        ui.onNodeWithContentDescription("Decrease font size").performClick();ui.onNodeWithText("10 sp").assertIsDisplayed()
        ui.onNodeWithContentDescription("Font size").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.SetProgress) {it(12f)}
        ui.onNodeWithText("12 sp").assertIsDisplayed()
        ui.runOnIdle {size=8f}
        ui.onNodeWithContentDescription("Decrease font size").assertIsNotEnabled()
    }
    @Test fun lightAndDarkChoicesAndFontSizeSurviveModelRecreation() {
        val name="concertina-theme-test-${System.nanoTime()}";val store=ViewModelStore()
        fun main(block: ()->Unit)=InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
        try {
            main {
                app.getSharedPreferences(name,0).edit().putFloat("font_size_narrow_sp",11.5f).apply()
                val first=RexModel(app,name);store.put("theme",first)
                assertEquals(11.5f,first.fontSize)
                assertEquals(Appearance.SYSTEM,first.appearance)
                assertSame(SystemTheme.Dim,first.theme(true))
                assertSame(SystemTheme.Light,first.theme(false))
                first.chooseTheme("selene-sakura");first.chooseTheme("selene-pumice")
                first.changeFontSize(21f)
                first.changeAppearance(Appearance.DARK)
                assertTrue(first.arrowJoystickEnabled)
                first.changeArrowJoystick(false)
                assertEquals(ControlShortcutGesture.HOLD,first.shortcutGesture)
                assertFalse(first.toolbarSystemColors)
                first.changeToolbarSystemColors(true)
                first.changeShortcutGesture(ControlShortcutGesture.DOUBLE_TAP)
                val second=RexModel(app,name);store.put("theme2",second)
                assertEquals("selene-sakura",second.theme(true).id);assertEquals("selene-pumice",second.theme(false).id)
                assertEquals(20f,second.fontSize)
                assertEquals(Appearance.DARK,second.appearance)
                assertFalse(second.arrowJoystickEnabled)
                assertTrue(second.toolbarSystemColors)
                assertEquals(ControlShortcutGesture.DOUBLE_TAP,second.shortcutGesture)
                second.chooseTheme(SystemTheme.Dim.id)
                val third=RexModel(app,name);store.put("theme3",third)
                assertSame(SystemTheme.Dim,third.theme(true))
                assertEquals("selene-pumice",third.theme(false).id)
            }
        } finally {main {store.clear()};app.deleteSharedPreferences(name)}
    }
    @Test fun themedSheetsRenderInLightAndDark() {
        val selected=mutableStateOf(themes.first {it.id=="selene-graphite"})
        ui.setContent {val theme=selected.value;ConcertinaTheme(theme.dark,theme) {
            Surface(Modifier.fillMaxSize()) {AppearanceSheet(Appearance.SYSTEM,themes,themes.first {it.id=="selene-folio"},themes.first {it.id=="selene-graphite"},{},{},onClose={})}
        }}
        for(id in listOf("selene-graphite","selene-folio")) {
            ui.runOnIdle {selected.value=themes.first {it.id==id}};ui.waitForIdle()
            ui.onNodeWithText("Appearance").assertIsDisplayed()
            File(app.cacheDir,"theme-$id.png").outputStream().use {InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}
        }
    }
}
