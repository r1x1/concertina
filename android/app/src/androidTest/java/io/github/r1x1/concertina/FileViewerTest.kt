package io.github.r1x1.concertina

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.pdf.PdfDocument
import android.webkit.WebView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FileViewerTest {
    @Test fun largeTextClipIsReadableOnlyUntilReplaced() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        val manager=context.getSystemService(android.content.ClipboardManager::class.java)
        val text="a".repeat(8191)+"🍄".repeat(150_000)
        ui.runOnIdle {TextClipProvider.publish(context,"Large",text)}
        val item=manager.primaryClip!!.getItemAt(0)
        assertEquals(text,item.coerceToText(context).toString())
        assertThrows(java.io.FileNotFoundException::class.java) {
            context.contentResolver.openFileDescriptor(item.uri!!,"w")?.close()
        }
        ui.runOnIdle {TextClipProvider.publish(context,"Small","ok")}
        assertNull(context.contentResolver.getType(item.uri!!))
    }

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

    @Test fun imageBackgroundSearchAndDetailsStayInTheSameSlotsWhenSwitchingViews() {
        val resources=InstrumentationRegistry.getInstrumentation().targetContext.resources
        val bitmap=Bitmap.createBitmap(24,24,Bitmap.Config.ARGB_8888)
        val picture=FilePreview.Picture(BitmapDrawable(resources,bitmap),24,24)
        val svg=indexedText("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"/>""")
        val type=mutableStateOf("png")
        ui.setContent {MaterialTheme {
            key(type.value) {
                if(type.value=="inline") TerminalPictureViewer(TerminalImage(1,1,24,24,bitmap)) {}
                else {
                    val file=FileDownloadTarget(server,"session","pane","/tmp/long image name.${type.value}")
                    FileViewer(file,if(type.value=="svg") svg else picture,1f,100L,100L) {}
                }
            }
        }}
        fun center(label: String)=ui.onNodeWithContentDescription(label).assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot.center
        val close=center("Close preview")
        val details=center("File details")
        val tool=center("Light background")
        assertTrue(close.x<tool.x && tool.x<details.x)
        assertEquals(close.y,tool.y,1f)
        assertEquals(details.y,tool.y,1f)
        ui.runOnIdle {type.value="inline"}
        assertEquals(details,center("Image details"))
        assertEquals(tool,center("Light background"))
        ui.onNodeWithContentDescription("Image details").performClick()
        ui.onNodeWithText("Codex image · 24 × 24 px").assertIsDisplayed()
        ui.onNodeWithText("Done").performClick()
        ui.runOnIdle {type.value="svg"}
        assertEquals(tool,center("Dark background"))
        ui.onNodeWithContentDescription("Dark background").performClick()
        assertEquals(tool,center("Light background"))
        val mode=center("View source")
        assertTrue(close.x<mode.x && mode.x<tool.x)
        ui.onNodeWithContentDescription("View source").performClick()
        assertEquals(mode,center("Show preview"))
        assertEquals(tool,center("Find in file"))
        assertEquals(details,center("File details"))
        assertEquals(close,center("Close preview"))
        ui.onNodeWithContentDescription("Show preview").performClick()
        assertEquals(tool,center("Light background"))
    }

    @Test fun reopeningAnInlinePictureReusesTheTerminalBitmapAndResetsZoom() {
        val bitmap=Bitmap.createBitmap(600,400,Bitmap.Config.ARGB_8888)
        val picture=TerminalImage(1,1,600,400,bitmap)
        val open=mutableStateOf(true)
        ui.setContent {MaterialTheme {
            if(open.value) TerminalPictureViewer(picture) {open.value=false}
        }}
        ui.onNodeWithText("600 × 400").assertIsDisplayed()
        ui.onNodeWithContentDescription("File details").assertDoesNotExist()
        ui.onNodeWithContentDescription("Zoom in").performClick()
        ui.onNodeWithContentDescription("Fit to screen").assertIsDisplayed()
        ui.onNodeWithContentDescription("Close preview").performClick()
        ui.onNodeWithText("Codex image").assertDoesNotExist()
        ui.runOnIdle {
            assertFalse(bitmap.isRecycled)
            open.value=true
        }
        ui.onNodeWithText("Codex image").assertIsDisplayed()
        ui.onNodeWithText("Fit").assertIsDisplayed()
    }

    @Test fun compactHeadersKeepCompleteLabelsAndExposeFullMetadataInDetails() {
        val file=ViewerFile(FileDownloadTarget(server,"session","pane","/tmp/report.docx"),128) {}
        val detail="Word · Reading view"
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,fontScale=1.6f)) {
                MaterialTheme {
                    Column(Modifier.width(320.dp)) {
                        ViewerHeader(file,detail,compactDetail="Reading view",
                            mode=ViewerAction(ChromeIcon.GRID,"Table of contents") {},
                            tool=ViewerAction.search("Find in document") {})
                    }
                }
            }
        }
        ui.onNodeWithText("Word").assertIsDisplayed()
        ui.onNodeWithContentDescription("Table of contents").assertIsDisplayed()
        ui.onNodeWithContentDescription("Find in document").assertIsDisplayed()
        ui.onNodeWithContentDescription("File details").performClick()
        ui.onNodeWithText(detail,substring=true).assertIsDisplayed()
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

    @Test fun holdingAfterADragDoesNotThrowThePhotoAndSecondTapDragCanZoom() {
        var closed=false
        showPicture {closed=true}
        val photo=ui.onNodeWithContentDescription("image.png")
        photo.performTouchInput {
            down(center)
            moveTo(center.copy(y=height*.55f),delayMillis=10)
            moveTo(center.copy(y=height*.6f),delayMillis=10)
            advanceEventTime(200)
            up()
        }
        ui.runOnIdle {assertFalse(closed)}
        photo.performTouchInput {
            click(center)
            advanceEventTime(100)
            down(center)
            moveTo(center.copy(y=height*.67f))
            up()
        }
        ui.onNodeWithContentDescription("Fit to screen").assertIsDisplayed()
        ui.runOnIdle {assertFalse(closed)}
    }

    @Test fun linkedLineSearchWrapAndJumpUseOriginalLineNumbers() {
        val target=FileDownloadTarget(server,"session","pane","/tmp/Viewer.kt",line=42)
        val text=indexedText((1..100).joinToString("\n") {
            if(it==1) "x".repeat(5000) else if(it==42 || it==99) "val target = $it" else "// Line $it"
        })
        ui.setContent {MaterialTheme {FileViewer(target,text,1f,7000L,7000L,{})}}
        ui.onNodeWithText("val target = 42").assertIsDisplayed()
        ui.onNodeWithContentDescription("Find in file").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("target")
        ui.waitUntil(10_000) {ui.onAllNodesWithText("1 / 2").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription("Next result").performClick()
        ui.onNodeWithText("val target = 99").assertIsDisplayed()
        ui.onNodeWithContentDescription("Close search").performClick()
        ui.onNodeWithContentDescription("Turn off line wrapping").performClick()
        ui.onNodeWithContentDescription("Go to line").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("8")
        ui.onNodeWithText("Go").performClick()
        ui.onNodeWithText("// Line 8").assertIsDisplayed()
    }

    @Test fun pdfOverviewAndNumberEntryCanBothNavigateTheUnlinkedFile()=runBlocking {
        val target=FileDownloadTarget(server,"session","pane","/tmp/book.pdf")
        val cache=InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        TemporaryDownloads.stage(cache) {file->
            val pdf=PdfDocument()
            try {
                for(i in 1..3) {
                    val page=pdf.startPage(PdfDocument.PageInfo.Builder(100,150,i).create())
                    page.canvas.drawText("Page $i",8f,40f,android.graphics.Paint())
                    pdf.finishPage(page)
                }
                file.outputStream().use(pdf::writeTo)
            } finally {pdf.close()}
            val bytes=file.length()
            showTemporaryPreview(file) {preview->
                assertFalse(file.exists())
                ui.setContent {MaterialTheme {FileViewer(target,preview,1f,bytes,bytes,{})}}
                ui.onNodeWithContentDescription("Browse pages").performClick()
                ui.onNodeWithText("Page 3").performScrollTo().performClick()
                ui.onNodeWithText("3 / 3").assertIsDisplayed()
                ui.onNodeWithContentDescription("Go to page").performClick()
                ui.onNode(hasSetTextAction()).performTextInput("2")
                ui.onNodeWithText("Go").performClick()
                ui.onNodeWithText("2 / 3").assertIsDisplayed()
                if(android.os.Build.VERSION.SDK_INT>=35) {
                    assertEquals(1,(preview as FilePreview.Pdf).matchCount(0,"Page"))
                    val first=requireNotNull(preview.find(0,"Page",0))
                    assertEquals(0,first.page)
                    assertTrue(first.bounds.first().centerX() in .08f..0.5f)
                    assertTrue(first.bounds.first().centerY() in .18f..0.3f)
                    ui.onNodeWithContentDescription("Find in PDF").performClick()
                    ui.onNode(hasSetTextAction()).performTextInput("Page")
                    ui.waitUntil(20_000) {ui.onAllNodesWithText("1 / 3").fetchSemanticsNodes().size==2}
                    ui.onNodeWithContentDescription("Next result").performClick()
                    ui.onAllNodesWithText("2 / 3").assertCountEquals(2)
                    ui.onNodeWithContentDescription("Close search").performClick()
                    ui.onNodeWithText("2 / 3").assertIsDisplayed()
                } else ui.onNodeWithContentDescription("Find in PDF").assertDoesNotExist()
            }
        }
    }

    @Test fun linkedRangesCanExtendToOffscreenLinesAndClearWithoutClosing() {
        val target=FileDownloadTarget(server,"session","pane","/tmp/Viewer.kt",line=42,endLine=45)
        val text=indexedText((1..1200).joinToString("\n") {"// Row $it"})
        ui.setContent {MaterialTheme {FileViewer(target,text,1f,9000L,9000L,{})}}
        ui.onNodeWithText("Lines 42–45").assertIsDisplayed()
        ui.onNodeWithText("Copy link").assertIsDisplayed()
        ui.onNodeWithContentDescription("Select line 47").performClick()
        ui.onNodeWithText("Lines 42–47").assertIsDisplayed()
        ui.onNodeWithContentDescription("Scroll by line").performTouchInput {
            swipe(center,center.copy(y=center.y+height*20),durationMillis=500)
        }
        ui.onNodeWithText("// Row 1200").assertIsDisplayed()
        ui.onNodeWithContentDescription("Select line 1200").performClick()
        ui.onNodeWithText("Lines 42–1200").assertIsDisplayed()
        ui.onNodeWithContentDescription("Clear selection").performClick()
        ui.onNodeWithContentDescription("Go to line").assertIsDisplayed()
    }

    @Test fun largeLogOpensBeyondTheFirstHundredThousandLinesAndFindsTheTail()=runBlocking {
        val target=FileDownloadTarget(server,"session","pane","/tmp/large.log",line=105_001)
        val cache=InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        TemporaryDownloads.stage(cache) {file->
            file.writeText("Reading\n".repeat(105_000)+"Linked observation\n"+
                "Reading\n".repeat(5_000)+"Final observation")
            val bytes=file.length()
            showTemporaryPreview(file) {preview->
                assertTrue(preview is PagedText)
                assertFalse(file.exists())
                ui.setContent {MaterialTheme {FileViewer(target,preview,1f,bytes,bytes,{})}}
                fun loaded(text: String) {
                    ui.waitUntil(30_000) {ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()}
                    ui.onNodeWithText(text).assertIsDisplayed()
                }
                loaded("Linked observation")
                ui.onNodeWithContentDescription("End of log").performClick()
                loaded("Final observation")
                ui.onNodeWithContentDescription("Select line 110002").performClick()
                ui.waitUntil(10_000) {ui.onAllNodes(hasText("Copy text") and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
                ui.onNodeWithContentDescription("Clear selection").performClick()
                ui.onNodeWithContentDescription("Find in file").performClick()
                ui.onNode(hasSetTextAction()).performTextInput("observation")
                loaded("Linked observation")
                ui.onNodeWithContentDescription("Next result").performClick()
                loaded("Final observation")
            }
        }
    }

    @Test fun largeSvgRendersThroughTheEndOfTheFile() {
        val target=FileDownloadTarget(server,"session","pane","/tmp/large.svg")
        val svg="""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">
            <!--${"x".repeat(3*1024*1024)}-->
            <rect width="100" height="100" fill="#00ff00"/>
        </svg>"""
        val text=indexedText(svg)
        val size=svg.length.toLong()
        ui.setContent {MaterialTheme {FileViewer(target,text,1f,size,size) {}}}
        ui.waitUntil(15_000) {
            val pixels=ui.onNode(isDialog()).captureToImage().toPixelMap()
            val center=pixels[pixels.width/2,pixels.height/2]
            center.green>.9f && center.red<.1f && center.blue<.1f
        }
    }

    @Test fun htmlRunsScriptsByDefaultAndRespectsFileHandlingAfterReloadAndSource() {
        val target=FileDownloadTarget(server,"session","pane","/tmp/index.html")
        val text=indexedText("<title>Static</title><script>document.title='Interactive'</script>")
        val preferences=mutableStateOf(FileHandling())
        ui.setContent {MaterialTheme {
            CompositionLocalProvider(LocalFileHandling provides preferences.value) {
                key(preferences.value) {FileViewer(target,text,1f,12L,12L) {}}
            }
        }}
        fun loaded(expected: String) {
            ui.waitUntil(15_000) {
                ui.onAllNodes(hasContentDescription("Find on page") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            onView(isAssignableFrom(WebView::class.java)).check {view,error->
                if(error!=null) throw error
                val page=view as WebView
                assertEquals(expected,page.title)
                assertEquals(preferences.value.javaScript,page.settings.javaScriptEnabled)
                assertTrue(page.settings.blockNetworkLoads)
                assertFalse(page.settings.allowFileAccess)
                assertFalse(page.settings.domStorageEnabled)
            }
        }
        loaded("Interactive")
        ui.onNodeWithContentDescription("Run JavaScript").assertDoesNotExist()
        ui.onNodeWithText("JavaScript").assertDoesNotExist()
        ui.onNodeWithContentDescription("Reload page").assertDoesNotExist()
        ui.onNodeWithContentDescription("File details").performClick()
        ui.onNodeWithText("Reload page").performClick()
        loaded("Interactive")
        ui.onNodeWithContentDescription("View source").performClick()
        ui.onNodeWithText(text.source).assertIsDisplayed()
        ui.onNodeWithContentDescription("Show preview").performClick()
        loaded("Interactive")
        ui.runOnIdle {preferences.value=FileHandling(javaScript=false)}
        loaded("Static")
        ui.onNodeWithContentDescription("View source").performClick()
        ui.onNodeWithContentDescription("Show preview").performClick()
        loaded("Static")
    }

    @Test fun blockedLinkNoticeDoesNotResizeTheHtmlPage() {
        val target=FileDownloadTarget(server,"session","pane","/tmp/index.html")
        val text=indexedText("<a href='https://example.invalid/'>Outside</a>")
        ui.setContent {MaterialTheme {FileViewer(target,text,1f,64,64) {}}}
        ui.waitUntil(15_000) {
            ui.onAllNodes(hasContentDescription("Find on page") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        val page=onView(isAssignableFrom(WebView::class.java))
        var height=0
        page.check {view,error->
            if(error!=null) throw error
            height=view.height
            assertTrue(height>0)
            (view as WebView).evaluateJavascript("document.querySelector('a').click()",null)
        }
        val notice="Outside links are disabled in this offline preview."
        ui.waitUntil(10_000) {ui.onAllNodesWithText(notice).fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText(notice).assertIsDisplayed()
        page.check {view,error->
            if(error!=null) throw error
            assertEquals(height,view.height)
            assertTrue((view as WebView).url.orEmpty().startsWith("data:"))
        }
    }

    @Test fun sourceAndTableDefaultsApplyOnOpenAndLocalOverridesStayInTheFile() {
        val target=FileDownloadTarget(server,"session","pane","/tmp/data.csv")
        val text=indexedText("id,name\n42,Maple")
        val options=FileHandling(sourceFormats=setOf(SourceFormat.DELIMITED),wrapText=false,lineNumbers=false,
            codeSize=18,tableHeader=TableHeader.DATA)
        val session=mutableStateOf(1)
        ui.setContent {MaterialTheme {
            CompositionLocalProvider(LocalFileHandling provides options) {
                key(session.value) {FileViewer(target,text,1f,16,16) {}}
            }
        }}
        ui.onNodeWithText("id,name").assertIsDisplayed()
        ui.onNodeWithContentDescription("Select line 1").assertDoesNotExist()
        ui.onNodeWithContentDescription("Wrap long lines").performClick()
        ui.onNodeWithContentDescription("Reading options").performClick()
        ui.onNodeWithText("Text size · 18").assertIsDisplayed()
        ui.onNodeWithText("Go to start").performClick()
        fun preview() {
            ui.waitUntil(10_000) {ui.onAllNodesWithContentDescription("Show preview").fetchSemanticsNodes().isNotEmpty()}
            ui.onNodeWithContentDescription("Show preview").performClick()
        }
        preview()
        ui.waitUntil(10_000) {ui.onAllNodesWithText("Column 1").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("First row is a header").assertIsOff().performClick()
        ui.onNodeWithContentDescription("View source").performClick()
        ui.onNodeWithContentDescription("Turn off line wrapping").assertIsDisplayed()
        ui.runOnIdle {session.value++}
        ui.onNodeWithContentDescription("Wrap long lines").assertIsDisplayed()
        preview()
        ui.onNodeWithText("First row is a header").assertIsOff()
    }

    @Test fun jsonUsesOriginalNumbersPathsAndExpandableChildren() {
        val source="""{"samples":[{"test.name":12345678901234567890,"verified":true}]}"""
        val json=requireNotNull(parseJson(source))
        assertEquals("$.samples[0][\"test.name\"]",json.path(3))
        assertEquals("12345678901234567890",json.fields[3].value)
        assertEquals(listOf(1),json.visible(emptySet(),""))
        assertEquals(listOf(1,2,3,4),json.visible(setOf(1,2),""))
        assertEquals(listOf(4),json.visible(emptySet(),"true"))
        assertNull(parseJson("[1,2"))
        assertEquals(30_002,parseJson("["+"0,".repeat(30_000)+"1]")?.fields?.size)
        val target=FileDownloadTarget(server,"session","pane","/tmp/results.json")
        val text=indexedText(source)
        ui.setContent {MaterialTheme {FileViewer(target,text,1f,70L,70L,{})}}
        ui.waitUntil(10_000) {ui.onAllNodesWithText("[0]").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("[0]").performClick()
        ui.waitUntil(10_000) {ui.onAllNodesWithText("verified").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription("View source").performClick()
        ui.onNodeWithContentDescription("Show preview").performClick()
        ui.waitUntil(10_000) {ui.onAllNodesWithText("verified").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("verified").performClick()
        ui.onNodeWithText("$.samples[0].verified").assertIsDisplayed()
    }

    @Test fun gridAndSourceKeepSeparatePositionsWhenSwitchingViews() {
        val target=FileDownloadTarget(server,"session","pane","/tmp/plots.csv")
        val text=indexedText("id,plot\n"+(1..200).joinToString("\n") {"$it,Grove $it"})
        ui.setContent {MaterialTheme {FileViewer(target,text,1f,500L,500L,{})}}
        ui.waitUntil(15_000) {ui.onAllNodesWithText("id").fetchSemanticsNodes().isNotEmpty()}
        val filter=ui.onNodeWithContentDescription("Filter rows").fetchSemanticsNode().boundsInRoot.center
        ui.onNodeWithText("id").performClick()
        ui.onNodeWithText("id").performClick()
        ui.waitUntil(15_000) {ui.onAllNodesWithText("Grove 200").fetchSemanticsNodes().isNotEmpty()}
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(50)
        ui.onNodeWithText("Grove 150").assertIsDisplayed()
        ui.onNodeWithContentDescription("View source").performClick()
        assertEquals(filter,ui.onNodeWithContentDescription("Find in file").fetchSemanticsNode().boundsInRoot.center)
        ui.onNodeWithContentDescription("Turn off line wrapping").performClick()
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(100)
        ui.onNodeWithText("100,Grove 100").assertIsDisplayed()
        ui.onNodeWithContentDescription("Show preview").performClick()
        ui.waitUntil(15_000) {ui.onAllNodesWithText("id").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("id").assert(hasStateDescription("Descending"))
        ui.onNodeWithText("Grove 150").assertIsDisplayed()
        ui.onNodeWithContentDescription("View source").performClick()
        ui.onNodeWithContentDescription("Wrap long lines").assertIsDisplayed()
        ui.onNodeWithText("100,Grove 100").assertIsDisplayed()
    }

    @Test fun wideCsvPagesAndSortsByTheActualColumn() {
        val target=FileDownloadTarget(server,"session","pane","/tmp/wide.csv")
        val text=indexedText((1..40).joinToString(",") {"Field $it"}+"\n"+"0,".repeat(39)+"last")
        ui.setContent {MaterialTheme {FileViewer(target,text,1f,200L,200L,{})}}
        ui.waitUntil(10_000) {ui.onAllNodesWithContentDescription("Next columns").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription("Next columns").performClick()
        ui.onNodeWithText("Field 33").performClick().assert(hasStateDescription("Ascending"))
        ui.onNodeWithContentDescription("Go to column").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("40")
        ui.onNodeWithText("Go").performClick()
        ui.onNodeWithText("last").assertIsDisplayed()
    }

    @Test fun csvCanSortFilterAndOpenACompleteRow() {
        val target=FileDownloadTarget(server,"session","pane","/tmp/samples.csv")
        val text=indexedText("id,city\n10,Chicago\n2,Austin")
        ui.setContent {MaterialTheme {FileViewer(target,text,1f,30L,30L,{})}}
        ui.waitUntil(10_000) {ui.onAllNodesWithText("Chicago").fetchSemanticsNodes().isNotEmpty()}
        val header=ui.onNodeWithText("First row is a header")
        header.assertIsOn().performClick()
        header.assertIsOff().performClick()
        header.assertIsOn()
        ui.onNodeWithText("id").performClick()
        ui.onNodeWithText("id").assert(hasStateDescription("Ascending"))
        ui.onNodeWithContentDescription("Filter rows").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("aus")
        ui.waitUntil(10_000) {ui.onAllNodesWithText("Chicago").fetchSemanticsNodes().isEmpty()}
        ui.onNodeWithText("Austin").performClick()
        ui.onNodeWithContentDescription("Copy city").assertIsDisplayed()
        ui.onNodeWithText("Done").performClick()
    }

    @Test fun unlinkedArchiveOpensAnEntryAndReturnsToTheList() {
        val target=FileDownloadTarget(server,"session","pane","/tmp/archive.zip")
        val cache=InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file=java.io.File.createTempFile("archive-",".zip",cache)
        try {
            java.util.zip.ZipOutputStream(file.outputStream()).use {zip->
                zip.putNextEntry(java.util.zip.ZipEntry("docs/notes.txt"))
                zip.write("Inside a temporary ZIP".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("a.html"))
                zip.write("<title>Archive</title>".toByteArray())
                zip.closeEntry()
                zip.putNextEntry(java.util.zip.ZipEntry("data.bin"))
                zip.write("start\u0000end".toByteArray())
                zip.closeEntry()
            }
            val size=file.length()
            PreviewArchive.open(file).use {archive->
                assertTrue(file.delete())
                val options=FileHandling(sortArchive=true,sourceFormats=setOf(SourceFormat.HTML))
                ui.setContent {MaterialTheme {
                    CompositionLocalProvider(LocalFileHandling provides options) {FileViewer(target,archive,1f,size,size) {}}
                }}
                ui.waitUntil(10_000) {ui.onAllNodesWithText("notes.txt").fetchSemanticsNodes().isNotEmpty()}
                val html=ui.onNodeWithText("a.html")
                assertTrue(html.getUnclippedBoundsInRoot().top<ui.onNodeWithText("notes.txt").getUnclippedBoundsInRoot().top)
                html.performClick()
                ui.waitUntil(10_000) {ui.onAllNodesWithText("<title>Archive</title>").fetchSemanticsNodes().isNotEmpty()}
                ui.onAllNodesWithContentDescription("Close preview").onLast().performClick()
                ui.onNodeWithText("notes.txt").performClick()
                ui.waitUntil(15_000) {ui.onAllNodesWithText("Inside a temporary ZIP").fetchSemanticsNodes().isNotEmpty()}
                ui.onAllNodesWithContentDescription("Close preview").onLast().performClick()
                ui.onNodeWithText("Inside a temporary ZIP").assertDoesNotExist()
                ui.onNodeWithText("data.bin").performClick()
                ui.waitUntil(10_000) {ui.onAllNodesWithText("View as text").fetchSemanticsNodes().isNotEmpty()}
                ui.onNodeWithText("View as text").performClick()
                ui.waitUntil(10_000) {ui.onAllNodesWithText("start�end").fetchSemanticsNodes().isNotEmpty()}
                ui.onAllNodesWithContentDescription("Close preview").onLast().performClick()
                ui.onNodeWithText("notes.txt").assertIsDisplayed()
            }
        } finally {file.delete()}
    }

    @Test fun wordFooterFollowsTheCurrentSectionAndKeepsReadingControlsAvailable() {
        val target=FileDownloadTarget(server,"session","pane","/tmp/Report.docx")
        val cache=InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file=java.io.File.createTempFile("report-",".docx",cache)
        try {
            val xml=buildString {
                append("<document><body>")
                for(title in listOf("Overview","Findings")) {
                    append("""<p><pPr><pStyle val="Heading1"/></pPr><r><t>$title</t></r></p>""")
                    repeat(80) {append("<p><r><t>$title item $it</t></r></p>")}
                }
                append("</body></document>")
            }
            java.util.zip.ZipOutputStream(file.outputStream()).use {zip->
                zip.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
                zip.write(xml.toByteArray())
                zip.closeEntry()
            }
            val size=file.length()
            PreviewArchive.open(file).use {archive->
                assertTrue(file.delete())
                ui.setContent {MaterialTheme {FileViewer(target,archive,1f,size,size,{})}}
                val section=ui.onNodeWithContentDescription("Go to section")
                section.assertTextContains("Overview").performClick()
                ui.onNodeWithText("Findings").performClick()
                section.assertTextContains("Findings")
                ui.onNodeWithText("Findings item 0").assertIsDisplayed()
                ui.onNodeWithContentDescription("Reading options").performClick()
                ui.onNodeWithText("Go to start").performClick()
                section.assertTextContains("Overview")
                ui.onNodeWithText("Overview item 0").assertIsDisplayed()
            }
        } finally {file.delete()}
    }

    @Test fun aPresentationSupportsNamedSlidesAndSearchAfterUnlinking() {
        val target=FileDownloadTarget(server,"session","pane","/tmp/Slides.pptx")
        val cache=InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file=java.io.File.createTempFile("slides-",".pptx",cache)
        try {
            java.util.zip.ZipOutputStream(file.outputStream()).use {zip->
                fun part(name: String,xml: String) {
                    zip.putNextEntry(java.util.zip.ZipEntry(name))
                    zip.write(xml.toByteArray())
                    zip.closeEntry()
                }
                part("ppt/presentation.xml","""<presentation xmlns:r="urn:test/relationships">
                    <sldId r:id="s1"/><sldId r:id="s2"/></presentation>""")
                part("ppt/_rels/presentation.xml.rels","""<Relationships>
                    <Relationship Id="s1" Target="slides/slide1.xml"/>
                    <Relationship Id="s2" Target="slides/slide2.xml"/></Relationships>""")
                part("ppt/slides/slide1.xml","<sp><p><r><t>Survey</t></r></p></sp>")
                part("ppt/slides/slide2.xml","<sp><p><r><t>Readings</t></r></p></sp>")
            }
            val size=file.length()
            PreviewArchive.open(file).use {archive->
                assertTrue(file.delete())
                val settings=mutableStateOf(FileHandling())
                ui.setContent {MaterialTheme {
                    CompositionLocalProvider(LocalFileHandling provides settings.value,LocalChangeFileHandling provides {settings.value=it}) {
                        FileViewer(target,archive,1f,size,size) {}
                    }
                }}
                ui.onNodeWithText("Survey").assertIsDisplayed()
                val options=ui.onNodeWithContentDescription("Reading options")
                val center=options.fetchSemanticsNode().boundsInRoot.center
                assertEquals(ui.onNodeWithContentDescription("File details").fetchSemanticsNode().boundsInRoot.center.x,center.x,1f)
                assertEquals(ui.onNodeWithContentDescription("Go to slide").fetchSemanticsNode().boundsInRoot.center.y,center.y,1f)
                options.performClick()
                ui.onNodeWithContentDescription("Larger text").performClick()
                ui.onNodeWithText("Text size · 15").assertIsDisplayed()
                ui.runOnIdle {assertEquals(13,settings.value.readingSize)}
                ui.onNodeWithText("Go to end").performClick()
                ui.onNodeWithText("2 / 2").assertIsDisplayed()
                ui.onNodeWithContentDescription("Browse slides").performClick()
                ui.onNodeWithText("Survey").performClick()
                ui.onNodeWithContentDescription("Go to slide").performClick()
                ui.onNodeWithText("Readings").performClick()
                ui.onNodeWithText("2 / 2").assertIsDisplayed()
                ui.onNodeWithContentDescription("Find in document").performClick()
                ui.onNode(hasSetTextAction()).performTextInput("survey")
                ui.waitUntil(15_000) {ui.onAllNodesWithText("1 / 1").fetchSemanticsNodes().isNotEmpty()}
                ui.onNodeWithText("1 / 2").assertIsDisplayed()
                ui.onNodeWithText("Survey").assertIsDisplayed()
            }
        } finally {file.delete()}
    }
}
