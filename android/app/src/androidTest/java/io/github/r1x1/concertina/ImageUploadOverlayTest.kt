package io.github.r1x1.concertina

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ImageUploadOverlayTest {
    @get:Rule val ui=createComposeRule()
    @Test fun pillKeepsItsRightEdgeAcrossPhasesAndExposesSafeActionsInBothThemes() {
        val target=ImageTarget("fixture","https://fixture","s","b",1,1,ProgramKind.CODEX,"Fixture")
        val state=mutableStateOf(ImageUploadStatus(target,ImagePhase.PREPARING))
        val dark=mutableStateOf(true);val retryable=mutableStateOf(true)
        var canceled=0;var retried=0
        val visible=mutableStateOf(true)
        ui.mainClock.autoAdvance=false
        ui.setContent {ConcertinaTheme(dark.value,ThemeCatalog.defaults[if(dark.value) 0 else 1]) {
            Box(Modifier.size(360.dp,420.dp).background(MaterialTheme.colorScheme.background).testTag("upload-host")) {
                val backdrop=MaterialTheme.colorScheme.background
                val text=MaterialTheme.colorScheme.onBackground
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    drawRect(backdrop)
                    repeat(30) {row->drawRect(text.copy(alpha=.5f),androidx.compose.ui.geometry.Offset(4.dp.toPx(),row*14.dp.toPx()),androidx.compose.ui.geometry.Size(size.width*.8f,1.dp.toPx()))}
                }
                if(visible.value) ImageUploadOverlay(state.value,{retried++},{canceled++},Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("upload-pill"),retryable.value)
            }
        }}
        fun settle() {ui.mainClock.advanceTimeBy(1000);ui.waitForIdle()}
        fun right()=ui.onNodeWithTag("upload-pill").fetchSemanticsNode().boundsInRoot.right
        fun capture(name:String) {
            File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,name).outputStream().use {
                ui.onNodeWithTag("upload-pill").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it)
            }
        }
        settle();val anchor=right()
        val actionAnchor=ui.onNodeWithContentDescription("Cancel file upload").fetchSemanticsNode().boundsInRoot.right
        ui.onNodeWithText("Preparing file").assertIsDisplayed()
        ui.onNodeWithText("Cancel").assertIsDisplayed()
        ui.runOnIdle {state.value=state.value.copy(phase=ImagePhase.UPLOADING,progress=0f)};settle()
        ui.onNodeWithText("Uploading file").assertIsDisplayed()
        ui.onNodeWithContentDescription("0%").assertDoesNotExist()
        for(isDark in listOf(true,false)) {
            ui.runOnIdle {dark.value=isDark;state.value=state.value.copy(phase=ImagePhase.UPLOADING,progress=.42f)};settle()
            ui.onNodeWithContentDescription("42%").assertIsDisplayed();assertEquals(anchor,right(),.5f)
            capture("upload-pill-${if(isDark) "dark" else "light"}.png")
            ui.runOnIdle {state.value=state.value.copy(progress=.73f)};settle()
            ui.onNodeWithContentDescription("73%").assertIsDisplayed();assertEquals(anchor,right(),.5f)
            ui.runOnIdle {state.value=state.value.copy(phase=ImagePhase.FINISHING)};settle()
            ui.onNodeWithText("Finishing upload").assertIsDisplayed();assertEquals(anchor,right(),.5f)
            ui.onNodeWithContentDescription("Cancel file upload").performClick()
            ui.runOnIdle {state.value=state.value.copy(phase=ImagePhase.FAILED,error="The file may have been inserted. Check the original pane before trying again.");retryable.value=false};settle()
            ui.onNodeWithText("Dismiss").assertIsDisplayed()
            ui.onNodeWithText("Retry").assertDoesNotExist();assertEquals(anchor,right(),.5f)
            assertEquals(actionAnchor,ui.onNodeWithContentDescription("Dismiss upload error").fetchSemanticsNode().boundsInRoot.right,.5f)
            capture("upload-pill-error-${if(isDark) "dark" else "light"}.png")
            ui.onNodeWithContentDescription("Dismiss upload error").performClick()
            ui.runOnIdle {retryable.value=true};settle();ui.onNodeWithText("Retry").performClick()
        }
        ui.runOnIdle {assertEquals(4,canceled);assertEquals(2,retried)}
        ui.runOnIdle {state.value=state.value.copy(phase=ImagePhase.SUCCESS,progress=1f)};settle()
        ui.onNodeWithText("File uploaded").assertIsDisplayed()
        ui.onNodeWithContentDescription("Cancel file upload").assertDoesNotExist()
        assertEquals(anchor,right(),.5f);capture("upload-pill-success.png")
        if(InstrumentationRegistry.getArguments().getString("uploadAnimationCapture")=="true") {
            var frame=0
            fun frames(count:Int) {repeat(count) {
                ui.mainClock.advanceTimeBy(40);ui.waitForIdle()
                File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"upload-motion-%03d.png".format(frame++)).outputStream().use {
                    ui.onNodeWithTag("upload-host").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it)
                }
            }}
            ui.runOnIdle {dark.value=true;state.value=state.value.copy(phase=ImagePhase.UPLOADING,progress=.90f)};settle()
            for(progress in listOf(.91f,.92f,.93f,.94f)) {ui.runOnIdle {state.value=state.value.copy(progress=progress)};frames(7)}
            ui.runOnIdle {state.value=state.value.copy(phase=ImagePhase.FINISHING,progress=1f)};frames(8)
            ui.runOnIdle {state.value=state.value.copy(phase=ImagePhase.SUCCESS,progress=1f)};frames(18)
            ui.runOnIdle {visible.value=false};frames(4)
        }

    }

    @Test fun progressAtLargeTextMovesCancelBelowTheDestinationAndKeepsWordsWhole() {
        val target = ImageTarget("fixture", "https://fixture", "s", "b", 1, 1, ProgramKind.CODEX, "Dev server · Studio Mac")
        ui.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f), LocalNoticeFillsWidth provides true) {
                ConcertinaTheme(true, ThemeCatalog.defaults.first { it.dark }) {
                    Box(Modifier.width(280.dp)) {
                        ImageUploadOverlay(ImageUploadStatus(target, ImagePhase.UPLOADING, progress = .42f), {}, {})
                    }
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        ui.onNodeWithText("Uploading file").performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val text = layouts.single()
        assertTrue("The word Uploading fits on one line", text.getLineEnd(0, visibleEnd = true) >= "Uploading".length)
        val cancel = ui.onNodeWithContentDescription("Cancel file upload").assertHasClickAction().getUnclippedBoundsInRoot()
        val destination = ui.onNodeWithText(target.label).getUnclippedBoundsInRoot()
        assertTrue(cancel.top >= destination.bottom)
    }

    @Test fun longFailureAtLargeTextKeepsTheTextColumnAndBothActionsReachable() {
        val target = ImageTarget("fixture","https://fixture","s","b",1,1,ProgramKind.CODEX,"Dev server · Studio Mac")
        val error = "The connection closed while uploading build-artifacts.zip. Reconnect to the server before retrying the upload."
        val layout = mutableListOf<TextLayoutResult>()
        ui.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale = 2f),
                LocalNoticeFillsWidth provides true,
            ) {
                MaterialTheme {
                    Box(Modifier.widthIn(max = 326.dp)) {
                        ImageUploadOverlay(ImageUploadStatus(target, ImagePhase.FAILED, error = error), {}, {})
                    }
                }
            }
        }
        val title = ui.onNodeWithText("Upload failed").assertIsDisplayed().getUnclippedBoundsInRoot()
        val destination = ui.onNodeWithText(target.label).assertIsDisplayed().getUnclippedBoundsInRoot()
        val message = ui.onNodeWithText(error).assertIsDisplayed()
        val messageBounds = message.getUnclippedBoundsInRoot()
        assertEquals(title.left.value, destination.left.value, .6f)
        assertEquals(title.left.value, messageBounds.left.value, .6f)
        message.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
        assertTrue(layout.single().lineCount > 1)
        assertFalse(layout.single().hasVisualOverflow)
        val dismiss = ui.onNodeWithText("Dismiss").assertIsDisplayed().assertHasClickAction().getUnclippedBoundsInRoot()
        val retry = ui.onNodeWithText("Retry").assertIsDisplayed().assertHasClickAction().getUnclippedBoundsInRoot()
        assertTrue(dismiss.top >= messageBounds.bottom)
        assertTrue(retry.top >= messageBounds.bottom)
        assertTrue(retry.right > dismiss.right)
    }
}
