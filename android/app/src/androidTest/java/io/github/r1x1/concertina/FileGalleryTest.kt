package io.github.r1x1.concertina

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FileGalleryTest {
    @get:Rule val ui=createComposeRule()
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val server=ServerProfile("one","Desktop","http://127.0.0.1")
    private fun target(name: String)=FileDownloadTarget(server,"s","b","/pictures/$name")

    @Test fun swipesFollowTheGalleryPastABrokenFileAndClosingEndsIt() {
        val scope=CoroutineScope(Dispatchers.Main+SupervisorJob())
        val requested=mutableListOf<String>()
        val downloads=FileDownloads(context,scope) {file,output,_->
            requested.add(file.name)
            val staged=(output as TransferFile.Staged).file
            if(file.name=="broken.png") staged.writeBytes(byteArrayOf(-119,80,78,71,13,10,26,10,0,0))
            else {
                val bitmap=Bitmap.createBitmap(80,60,Bitmap.Config.ARGB_8888)
                staged.outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
            }
        }
        val files=listOf("c.png","broken.png","a.png").map(::target)
        fun shown(name: String)=ui.waitUntil(60_000) {
            ui.runOnUiThread {downloads.viewing?.name==name && downloads.preview is FilePreview.Picture}
        }
        try {
            ui.setContent {MaterialTheme {FileDownloadDialogs(downloads) {error("Unexpected picker")}}}
            ui.runOnIdle {downloads.open(files[0],files)}
            shown("c.png")
            ui.onNodeWithText("c.png").assertIsDisplayed()

            val pager=ui.onNode(hasScrollToIndexAction())
            pager.performTouchInput {swipeLeft()}
            ui.waitUntil(60_000) {ui.runOnUiThread {downloads.failure?.target==files[1]}}
            ui.onNodeWithText("broken.png").assertIsDisplayed()
            ui.onNodeWithText("Save as…").assertIsDisplayed()

            pager.performTouchInput {swipeLeft()}
            shown("a.png")
            ui.runOnIdle {assertNull(downloads.failure)}
            pager.performTouchInput {swipeLeft()}
            ui.waitForIdle()
            assertEquals("The last file has no next one",listOf("c.png","broken.png","a.png"),requested)

            pager.performTouchInput {swipeRight()}
            ui.waitUntil(60_000) {ui.runOnUiThread {downloads.failure?.target==files[1]}}
            pager.performTouchInput {swipeRight()}
            shown("c.png")
            ui.onNodeWithContentDescription("Close preview").performClick()
            ui.waitUntil(60_000) {ui.runOnUiThread {downloads.active==null}}
            ui.runOnIdle {
                assertNull(downloads.viewing)
                assertNull(downloads.preview)
                assertTrue(downloads.gallery.isEmpty())
            }
        } finally {scope.cancel()}
    }

    @Test fun favoritesAndSortSurviveAReloadAndTheirMenusWork() {
        val preferences=context.getSharedPreferences("gallery-test",Context.MODE_PRIVATE)
        preferences.edit().clear().commit()
        val pane=RemotePane(server,"s","b",false)
        val entries=listOf(RemoteItem("a.txt",false,modified=1_700_000_000),RemoteItem("b.txt",false,modified=1_760_000_000))
        val browser=RemoteBrowser(pane,RemoteListing("/work/logs",entries),RemoteFilesSettings(preferences))
        ui.setContent {MaterialTheme {Column {RemoteFilesContent(browser,true,{},{})}}}
        ui.onNodeWithContentDescription("Sort files").performClick()
        ui.onNodeWithText("Newest first").performClick()
        assertTrue(ui.onNodeWithText("b.txt").getUnclippedBoundsInRoot().top<ui.onNodeWithText("a.txt").getUnclippedBoundsInRoot().top)
        ui.onNodeWithContentDescription("Favorite folders").performClick()
        ui.onNodeWithText("Add to favorites").performClick()
        ui.runOnIdle {browser.navigate("/tmp")}
        ui.onNodeWithContentDescription("Favorite folders").performClick()
        ui.onNodeWithText("logs").performClick()
        ui.runOnIdle {
            assertEquals("/work/logs",browser.visit.path)
            val saved=RemoteFilesSettings(preferences)
            assertEquals(FileSort.NEWEST,saved.sort)
            assertEquals(listOf("/work/logs"),saved.favorites(pane))
            saved.forget(server.id)
            assertTrue(RemoteFilesSettings(preferences).favorites(pane).isEmpty())
        }
    }
}
