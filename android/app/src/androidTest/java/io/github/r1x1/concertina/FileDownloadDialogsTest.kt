package io.github.r1x1.concertina

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test

class FileDownloadDialogsTest {
    @get:Rule val ui=createComposeRule()

    @Test fun savedFileKeepsActionsInlineUntilWidthOrTextScaleRequiresWrapping() {
        val scope = CoroutineScope(Dispatchers.Main)
        val downloads = FileDownloads(InstrumentationRegistry.getInstrumentation().targetContext, scope)
        val target = FileDownloadTarget(ServerProfile.create("Desktop", "http://127.0.0.1"), "s", "b", "/portrait.jpg")
        val width = mutableStateOf(360.dp)
        try {
            downloads.completed = CompletedDownload(target, Uri.EMPTY, "image/jpeg", 87 * 1024L)
            ui.setContent {
                val large = width.value == 180.dp
                CompositionLocalProvider(
                    LocalDensity provides Density(LocalDensity.current.density, if (large) 2f else 1f),
                    LocalNoticeFillsWidth provides large,
                ) {
                    MaterialTheme {
                        Box(Modifier.width(width.value)) {
                            FileDownloadDialogs(downloads) {}
                        }
                    }
                }
            }
            for (available in listOf(360.dp, 280.dp, 180.dp)) {
                ui.runOnIdle { width.value = available }
                val card = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).getUnclippedBoundsInRoot()
                val title = ui.onNodeWithText("Saved portrait.jpg").assertIsDisplayed().getUnclippedBoundsInRoot()
                val detail = ui.onNodeWithText("87 KB · Desktop").assertIsDisplayed().getUnclippedBoundsInRoot()
                fun action(name: String) = ui.onNodeWithContentDescription("$name downloaded file")
                    .assertIsDisplayed().assertHasClickAction().getUnclippedBoundsInRoot()
                val share = action("Share")
                val open = action("Open")
                assertEquals(58f, (title.left - card.left).value, 1.5f)
                assertEquals(title.left, detail.left)
                if (available == 360.dp) {
                    assertTrue(share.left >= title.right && share.top <= title.top && share.bottom >= detail.bottom)
                    assertTrue(card.bottom - card.top <= 70.dp)
                } else {
                    assertEquals(8f, (share.top - detail.bottom).value, .6f)
                }
                assertEquals(14f, (card.right - open.right).value, .6f)
                assertEquals(10f, (card.bottom - open.bottom).value, .6f)
                assertTrue(share.bottom - share.top >= 47.5.dp && open.bottom - open.top >= 47.5.dp)
                if (available == 180.dp) assertTrue(open.top >= share.bottom) else assertTrue(open.left >= share.right)
            }
        } finally { scope.cancel() }
    }

    @Test fun aMissingPreviewShowsItsPathAndCanRetryWithoutSaving() {
        val scope=CoroutineScope(Dispatchers.Main)
        val target=FileDownloadTarget(ServerProfile.create("Desktop","http://127.0.0.1"),"session","block","/tmp/Build Files/output.txt")
        var attempted=false
        val downloads=FileDownloads(InstrumentationRegistry.getInstrumentation().targetContext,scope) {requested,file,_->
            assertEquals(target,requested)
            if(!attempted) {
                attempted=true
                error("com.superlogical.terminal.download_begin: not found (code=not_found, status=404)")
            }
            (file as TransferFile.Staged).file.writeText("Preview after retry")
        }
        try {
            ui.setContent {MaterialTheme {FileDownloadDialogs(downloads) {error("Unexpected picker")}}}
            ui.runOnIdle {downloads.open(target)}
            ui.waitUntil(15_000) {ui.runOnUiThread {downloads.failure!=null}}
            ui.onNodeWithText("Couldn’t find output.txt on Desktop.").assertIsDisplayed()
            ui.onNodeWithText("View as text").assertDoesNotExist()
            ui.onNodeWithText(target.path).assertIsDisplayed()
            ui.onNodeWithContentDescription("Copy path").assertIsDisplayed()
            ui.onNodeWithText("Try again").performClick()
            ui.waitUntil(15_000) {ui.runOnUiThread {downloads.preview!=null}}
            ui.onNodeWithText("Preview after retry").assertIsDisplayed()
            ui.runOnIdle {assertNull(downloads.failure);assertNull(downloads.completed);downloads.cancel()}
        } finally {scope.cancel()}
    }

    @Test fun unsupportedFileOpensAsPlainTextWithoutDownloadingAgain() {
        val scope=CoroutineScope(Dispatchers.Main)
        val target=FileDownloadTarget(ServerProfile.create("Desktop","http://127.0.0.1"),"s","b","/tmp/page.html")
        var requests=0
        val downloads=FileDownloads(InstrumentationRegistry.getInstrumentation().targetContext,scope) {_,file,_->
            requests++
            (file as TransferFile.Staged).file.writeText("<title>Example</title>\u0000")
        }
        try {
            ui.setContent {MaterialTheme {FileDownloadDialogs(downloads) {error("Unexpected picker")}}}
            ui.runOnIdle {downloads.open(target)}
            ui.waitUntil(15_000) {ui.runOnUiThread {downloads.failure!=null && downloads.active==null}}
            ui.onNodeWithText("No preview for this format.").assertIsDisplayed()
            ui.onNodeWithText("Save as…").assertIsDisplayed()
            ui.onNodeWithText("View as text").performClick()
            ui.waitUntil(10_000) {ui.onAllNodesWithText("<title>Example</title>�").fetchSemanticsNodes().isNotEmpty()}
            ui.onNodeWithContentDescription("Find in file").assertIsDisplayed()
            ui.onNodeWithContentDescription("Close preview").performClick()
            ui.runOnIdle {assertEquals(1,requests);assertNull(downloads.failure);assertNull(downloads.prompt)}
        } finally {scope.cancel()}
    }

    @Test fun aRemoteFileRequiresConfirmationBeforeThePickerOpens() {
        val scope=CoroutineScope(Dispatchers.Main)
        val downloads=FileDownloads(InstrumentationRegistry.getInstrumentation().targetContext,scope)
        val server=ServerProfile.create("Mac","http://127.0.0.1:1","test")
        val target=FileDownloadTarget(server,"session:example","block:original","/tmp/Build Files/Concertina.apk")
        var pickerRequests=0
        try {
            ui.setContent {MaterialTheme {FileDownloadDialogs(downloads) {pickerRequests++}}}
            ui.runOnIdle {downloads.offer(target)}
            ui.onNodeWithText("Download file?").assertIsDisplayed()
            ui.onNodeWithText("Save Concertina.apk from Mac?").assertIsDisplayed()
            ui.onNodeWithText(target.path).assertIsDisplayed()
            ui.runOnIdle {assertEquals(0,pickerRequests);assertNull(downloads.active)}
            ui.onNodeWithText("Cancel").performClick()
            ui.onNodeWithText("Download file?").assertDoesNotExist()
            ui.runOnIdle {assertEquals(0,pickerRequests);downloads.offer(target)}
            ui.onNodeWithText("Save as…").performClick()
            ui.runOnIdle {assertEquals(1,pickerRequests)}
        } finally {scope.cancel()}
    }

    @Test fun aSecondLinkGetsBusyFeedbackAfterTheCurrentPrompt() {
        val scope=CoroutineScope(Dispatchers.Main)
        val downloads=FileDownloads(InstrumentationRegistry.getInstrumentation().targetContext,scope)
        val server=ServerProfile.create("Mac","http://127.0.0.1:1","test")
        val first=FileDownloadTarget(server,"session","block","/tmp/first.txt")
        val second=FileDownloadTarget(server,"session","block","/tmp/second.txt")
        try {
            ui.setContent {MaterialTheme {FileDownloadDialogs(downloads) {}}}
            ui.runOnIdle {downloads.offer(first);downloads.offer(second)}
            ui.onNodeWithText("Save first.txt from Mac?").assertIsDisplayed()
            ui.onNodeWithText("Finish the current file download before starting another.").assertDoesNotExist()
            ui.onNodeWithText("Cancel").performClick()
            ui.onNodeWithText("Finish the current file download before starting another.").assertIsDisplayed()
        } finally {scope.cancel()}
    }

    @Test fun removingOrEditingAServerClearsItsPendingDownload() {
        val scope=CoroutineScope(Dispatchers.Main)
        val downloads=FileDownloads(InstrumentationRegistry.getInstrumentation().targetContext,scope)
        val server=ServerProfile.create("Mac","http://127.0.0.1:1","test")
        val target=FileDownloadTarget(server,"session","block","/tmp/file.txt")
        try {
            ui.setContent {MaterialTheme {FileDownloadDialogs(downloads) {}}}
            ui.runOnIdle {downloads.offer(target);downloads.pendingSave=target;downloads.forget(server.id)}
            ui.runOnIdle {
                assertNull(downloads.prompt)
                assertNull(downloads.pendingSave)
                assertNotNull(downloads.notice.takeIf {it.contains("server changed or was removed")})
            }
            ui.onNodeWithText("The download was canceled because the server changed or was removed.").assertIsDisplayed()
        } finally {scope.cancel()}
    }

    @Test fun aLatePermissionResultCannotReopenAForgottenDownload() {
        val scope=CoroutineScope(Dispatchers.Main)
        val downloads=FileDownloads(InstrumentationRegistry.getInstrumentation().targetContext,scope)
        val server=ServerProfile.create("Mac","http://127.0.0.1:1","test")
        var granted: (()->Unit)?=null
        try {
            ui.setContent {MaterialTheme {FileDownloadDialogs(downloads) {granted=it}}}
            ui.runOnIdle {downloads.offer(FileDownloadTarget(server,"session","block","/tmp/file.txt"))}
            ui.onNodeWithText("Save as…").performClick()
            ui.runOnIdle {
                downloads.forget(server.id)
                requireNotNull(granted).invoke()
                assertNull(downloads.pendingSave)
            }
        } finally {scope.cancel()}
    }

    @SdkSuppress(minSdkVersion=Build.VERSION_CODES.Q)
    @Test fun downloadsThroughNativeRexTransportToAnAndroidDocument() {
        val args=InstrumentationRegistry.getArguments()
        val endpoint=args.getString("downloadServer")
        assumeNotNull(endpoint)
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val resolver=context.contentResolver
        val scope=CoroutineScope(Dispatchers.Main)
        val downloads=FileDownloads(context,scope)
        val target=FileDownloadTarget(ServerProfile.create("Fixture",requireNotNull(endpoint),"test"),
            requireNotNull(args.getString("downloadSession")),requireNotNull(args.getString("downloadBlock")),
            requireNotNull(args.getString("downloadSource")))
        val destination=requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME,"concertina-test-${System.nanoTime()}.bin")
            put(MediaStore.Downloads.MIME_TYPE,"application/octet-stream")
        }))
        try {
            ui.runOnUiThread {downloads.start(target,destination)}
            ui.waitUntil(15_000) {ui.runOnUiThread {downloads.active==null}}
            ui.runOnUiThread {assertEquals("Saved ${target.name}",downloads.notice)}
            assertEquals("Rex download bytes",resolver.openInputStream(destination)!!.bufferedReader().use {it.readText()})
        } finally {
            scope.cancel()
            resolver.delete(destination,null,null)
        }
    }
}
