package io.github.r1x1.concertina

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FilePreviewDeviceTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private val context get()=instrumentation.targetContext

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
        val downloads=FileDownloads(context,scope) {_,file,progress->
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

    @Test fun pdfPagesStillRenderAfterTheTemporaryPathIsRemoved()=runBlocking {
        TemporaryDownloads.stage(context.cacheDir) {file->
            val pdf=PdfDocument()
            try {
                for(i in 1..2) {
                    val page=pdf.startPage(PdfDocument.PageInfo.Builder(100,150,i).create())
                    page.canvas.drawColor(if(i==1) Color.RED else Color.BLUE)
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
            }
        }
    }
}
