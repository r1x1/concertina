package io.github.r1x1.concertina

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FilePreviewDeviceTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext

    @Test fun webPagesHaveARealViewportAndNoAccessToDeviceFilesOrRemoteResources() {
        instrumentation.runOnMainSync {
            val page=android.webkit.WebView(context)
            try {
                page.configurePreviewPage(false,{},{},{})
                assertEquals(android.view.ViewGroup.LayoutParams.MATCH_PARENT,page.layoutParams.height)
                assertEquals(android.view.ViewGroup.LayoutParams.MATCH_PARENT,page.layoutParams.width)
                assertFalse(page.settings.allowContentAccess)
                assertFalse(page.settings.allowFileAccess)
                assertFalse(page.settings.domStorageEnabled)
                assertTrue(page.settings.blockNetworkLoads)
                assertFalse(page.settings.javaScriptEnabled)
            } finally {page.destroy()}
        }
    }

    @Test fun aFileTapPreviewsWithoutASavePickerAndLongPressCanStillSave() {
        instrumentation.runOnMainSync {
            val path="/tmp/diagram.png"
            val cells=path.mapIndexed {x,c->TerminalCell(x,0,c.toString(),-1,0,0,1)}
            val view=TerminalView(context).apply {
                layout(0,0,1200,300)
                screen=TerminalScreen(48,3,null,null,-1,0,cells,inputFlags=3)
            }
            var opened: String?=null
            var saved: String?=null
            view.onOpenLink={opened=TerminalLinks.filePath(it)}
            view.onSaveFile={saved=TerminalLinks.filePath(it)}
            fun touch(action: Int) {
                val event=MotionEvent.obtain(0,0,action,5f,5f,0)
                view.onTouchEvent(event)
                event.recycle()
            }
            touch(MotionEvent.ACTION_DOWN)
            touch(MotionEvent.ACTION_UP)
            assertEquals(path,opened)
            assertNull(saved)
            touch(MotionEvent.ACTION_DOWN)
            assertTrue(view.performLongClick())
            assertTrue(view.selectedLinkAction(TerminalLinkAction.SAVE_FILE))
            assertEquals(path,saved)
        }
    }

    @Test fun previewDecodesInTheBackgroundAndDeletesTheFileBeforeDisplay()=runBlocking {
        val scope=CoroutineScope(Dispatchers.Main+SupervisorJob())
        var staging: File?=null
        val downloads=FileDownloads(context,scope) {_,output,progress->
            val file=(output as TransferFile.Staged).file
            assertNotEquals(android.os.Looper.getMainLooper(),android.os.Looper.myLooper())
            staging=file
            val bitmap=Bitmap.createBitmap(200,120,Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.BLUE)
            file.outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
            bitmap.recycle()
            progress(file.length(),file.length())
        }
        val target=FileDownloadTarget(ServerProfile.create("Desktop","http://127.0.0.1"),"session","pane","/tmp/picture.png")
        try {
            withContext(Dispatchers.Main) {downloads.open(target)}
            withTimeout(30000) {while(downloads.preview==null && downloads.active!=null) delay(25)}
            val image=downloads.preview
            assertTrue(downloads.notice,image is FilePreview.Picture)
            assertEquals(200,(image as FilePreview.Picture).width)
            assertEquals(120,(image.drawable as android.graphics.drawable.BitmapDrawable).bitmap.height)
            assertFalse(requireNotNull(staging).exists())
            assertNull(downloads.prompt)
            assertNull(downloads.completed)
            withContext(Dispatchers.Main) {downloads.cancel()}
            withTimeout(30000) {while(downloads.active!=null) delay(25)}
            assertNull(downloads.viewing)
            assertNull(downloads.preview)
        } finally {scope.cancel()}
    }

    @Test fun requestedPreviewReportsAnAcceptedDownloadOrAnErrorWithoutAComposition() = runBlocking {
        val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
        val target = FileDownloadTarget(ServerProfile.create("Desktop","http://127.0.0.1"),"session","pane","/sample.txt")
        val downloads = FileDownloads(context,scope) { item,output,progress ->
            if (item.path != target.path) error("code=not_found")
            (output as TransferFile.Staged).file.writeText("Preview")
            progress(7,7)
        }
        try {
            withTimeout(30_000) {
                withContext(Dispatchers.Main) {
                    assertEquals(PreviewDispatch.OPENED,downloads.openRequested(target))
                    assertTrue(downloads.preview is FilePreview.Text)
                    assertEquals(PreviewDispatch.BUSY,downloads.openRequested(target))
                    downloads.cancel()
                    while (downloads.active!=null) delay(25)
                    assertEquals(PreviewDispatch.FAILED,downloads.openRequested(target.copy(path="/missing.txt")))
                    assertNotNull(downloads.failure)
                }
            }
        } finally { scope.cancel() }
    }

    @Test fun pdfPagesStillRenderAfterTheTemporaryPathIsRemoved()=runBlocking {
        TemporaryDownloads.stage(context.cacheDir) {file->
            val pdf=PdfDocument()
            try {
                for(i in 1..2) {
                    val page=pdf.startPage(PdfDocument.PageInfo.Builder(100,150,i).create())
                    page.canvas.drawColor(if(i==1) Color.RED else Color.BLUE)
                    page.canvas.drawRect(64f,120f,65f,121f,android.graphics.Paint().apply {color=Color.GREEN})
                    pdf.finishPage(page)
                }
                file.outputStream().use(pdf::writeTo)
            } finally {pdf.close()}
            showTemporaryPreview(file) {preview->
                assertFalse(file.exists())
                val pdf=preview as FilePreview.Pdf
                assertEquals(2,pdf.pages)
                assertEquals(Color.RED,pdf.render(0).getPixel(40,40))
                assertEquals(Color.BLUE,pdf.render(1).getPixel(40,40))
                assertEquals(384,pdf.render(1,thumbnail=true).height)
                val tile=requireNotNull(pdf.detail(0,2000,3000,DetailRegion(1200,2300,1400,2500,2)))
                assertEquals(100,tile.width)
                assertEquals(Color.RED,tile.getPixel(35,55))
                assertEquals(Color.GREEN,tile.getPixel(45,55))
                assertEquals(Color.RED,tile.getPixel(55,55))
            }
        }
    }

    @Test fun zoomReadsOriginalPixelsAfterUnlinkingATallScreenshot()=runBlocking {
        TemporaryDownloads.stage(context.cacheDir) {file->
            val bitmap=Bitmap.createBitmap(120,5000,Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.BLUE)
            bitmap.setPixel(60,4000,Color.RED)
            file.outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
            bitmap.recycle()
            showTemporaryPreview(file,"long.png") {preview->
                val picture=preview as FilePreview.Picture
                assertFalse(file.exists())
                val detail=requireNotNull(picture.detail)
                val pixels=requireNotNull(detail.read(DetailRegion(0,3990,120,4010,1)))
                assertEquals(Color.BLUE,pixels.getPixel(59,10))
                assertEquals(Color.RED,pixels.getPixel(60,10))
            }
        }
    }

    @Test fun playerSeeksAndReleasesAnUnlinkedWavFile() {
        // Audio focus requires a foreground activity on Android 15 and later.
        ActivityScenario.launch(ComponentActivity::class.java).use {runBlocking {playTemporaryAudio()}}
    }

    @Test fun audioArtworkIsDownsampledAndMalformedArtworkIsOptional() {
        val original=Bitmap.createBitmap(2000,600,Bitmap.Config.ARGB_8888)
        val data=java.io.ByteArrayOutputStream()
        original.eraseColor(Color.GREEN)
        original.compress(Bitmap.CompressFormat.PNG,100,data)
        original.recycle()
        val cover=requireNotNull(decodeThumbnail(data.toByteArray()))
        assertEquals(500,cover.width)
        assertEquals(150,cover.height)
        assertEquals(Color.GREEN,cover.getPixel(250,75))
        cover.recycle()
        assertNull(decodeThumbnail(byteArrayOf(0x10,0x08)))
    }

    private suspend fun playTemporaryAudio() {
        TemporaryDownloads.stage(context.cacheDir) {file->
            val pcm=ByteArray(32000)
            val wav=java.nio.ByteBuffer.allocate(pcm.size+44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            wav.put("RIFF".toByteArray()).putInt(pcm.size+36).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
                .put("data".toByteArray()).putInt(pcm.size).put(pcm)
            file.writeBytes(wav.array())
            showTemporaryPreview(file,"tone.wav") {preview->
                assertFalse(file.exists())
                withContext(Dispatchers.Main) {
                    val playback=PreviewPlayback.open(context,preview as FilePreview.Media)
                    try {
                        withTimeout(30_000) {while(playback.buffering && playback.error==null) delay(25)}
                        assertNull(playback.error)
                        assertTrue(playback.audioOnly)
                        assertFalse(playback.playing)
                        assertTrue(playback.duration in 1990L..2010L)
                        playback.skip(1000L)
                        assertEquals(1000L,playback.player.currentPosition)
                        playback.scrub(500L)
                        assertTrue(playback.dragging)
                        assertEquals(500L,playback.scrubAt)
                        playback.finishScrub()
                        assertEquals(500L,playback.player.currentPosition)
                        playback.toggle()
                        withTimeout(30_000) {while(!playback.ended && playback.error==null) delay(25)}
                        assertTrue(playback.ended)
                        playback.toggle()
                        assertTrue(playback.player.currentPosition<1000L)
                        playback.pause()
                        assertFalse(playback.player.playWhenReady)
                    } finally {playback.close()}
                }
            }
        }
    }
}
