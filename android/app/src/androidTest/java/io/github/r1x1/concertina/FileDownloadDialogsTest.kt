package io.github.r1x1.concertina

import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test

class FileDownloadDialogsTest {
    @get:Rule val ui=createComposeRule()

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
            file.writeText("Preview after retry")
        }
        try {
            ui.setContent {MaterialTheme {FileDownloadDialogs(downloads) {error("Unexpected picker")}}}
            ui.runOnIdle {downloads.open(target)}
            ui.waitUntil(15_000) {ui.runOnUiThread {downloads.failure!=null}}
            ui.onNodeWithText("Couldn’t find output.txt on Desktop.").assertIsDisplayed()
            ui.onNodeWithText(target.path).assertIsDisplayed()
            ui.onNodeWithContentDescription("Copy path").assertIsDisplayed()
            ui.onNodeWithText("Try again").performClick()
            ui.waitUntil(15_000) {ui.runOnUiThread {downloads.preview!=null}}
            ui.onNodeWithText("Preview after retry").assertIsDisplayed()
            ui.runOnIdle {assertNull(downloads.failure);assertNull(downloads.completed);downloads.cancel()}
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

    @Test fun downloadsThroughNativeRexTransportToAnAndroidDocument() {
        val args=InstrumentationRegistry.getArguments()
        val endpoint=args.getString("downloadServer")
        assumeNotNull(endpoint)
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.Q) return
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
