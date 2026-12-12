package io.github.r1x1.concertina

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FileViewerTest {
    @get:Rule val ui=createComposeRule()
    private val server=ServerProfile.create("Desktop","http://127.0.0.1")

    private fun showPicture(close: ()->Unit={}) {
        val resources=InstrumentationRegistry.getInstrumentation().targetContext.resources
        val drawable=BitmapDrawable(resources,Bitmap.createBitmap(400,700,Bitmap.Config.ARGB_8888))
        val file=FileDownloadTarget(server,"session","pane","/tmp/image.png")
        val picture=FilePreview.Picture(drawable,400,700)
        ui.setContent {MaterialTheme {FileViewer(file,picture,1f,1000L,1000L,close)}}
    }

    @Test fun tapsZoomAndFitWithoutClosingAndThePathIsAvailable() {
        showPicture {fail("Unexpected dismissal")}
        ui.onNodeWithContentDescription("image.png").performTouchInput {doubleClick()}
        ui.onNodeWithContentDescription("Fit to screen").assertIsDisplayed().performClick()
        ui.onNodeWithText("Fit").assertIsDisplayed()
        ui.onNodeWithContentDescription("Rotate clockwise").performClick()
        ui.onNodeWithContentDescription("File details").performClick()
        ui.onNodeWithText("/tmp/image.png").assertIsDisplayed()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithContentDescription("Light background").performClick()
        ui.onNodeWithContentDescription("Dark background").assertIsDisplayed()
    }

    @Test fun fittedSwipeDismissesButZoomedSwipePans() {
        var closed=false
        showPicture {closed=true}
        ui.onNodeWithContentDescription("Zoom in").performClick()
        ui.onNodeWithContentDescription("image.png").performTouchInput {swipeDown()}
        ui.runOnIdle {assertFalse(closed)}
        ui.onNodeWithContentDescription("Fit to screen").performClick()
        ui.onNodeWithContentDescription("image.png").performTouchInput {
            swipe(center,center.copy(y=height*.9f))
        }
        ui.runOnIdle {assertTrue(closed)}
    }
}
