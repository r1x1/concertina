package io.github.r1x1.concertina

import android.content.ContentValues
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.mockwebserver.*
import okio.ByteString
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class NativeImageUploadTest {
    private val instrumentation=InstrumentationRegistry.getInstrumentation()
    private fun main(action: ()->Unit)=instrumentation.runOnMainSync(action)
    private fun await(predicate: ()->Boolean) {
        val deadline=android.os.SystemClock.uptimeMillis()+10000
        while(android.os.SystemClock.uptimeMillis()<deadline) {var done=false;main {done=predicate()};if(done) return;Thread.sleep(20)}
        error("Upload did not settle")
    }
    private class Peer(val welcome: Boolean=true,val chunkDelayMs: Long=0,val download: ByteArray?=null): AutoCloseable {
        val server=MockWebServer();val eof=CountDownLatch(1);val hello=CountDownLatch(1);val dataClosed=CountDownLatch(1)
        val bytes=ByteArrayOutputStream();@Volatile var data:WebSocket?=null;@Volatile var target:JSONObject?=null
        init {
            server.dispatcher=object:okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request:RecordedRequest):MockResponse {
                    val protocol=if(request.path=="/api/control") "rex.control.v1" else "rex.data.bytes.v1"
                    return MockResponse().setHeader("Sec-WebSocket-Protocol",protocol).withWebSocketUpgrade(object:WebSocketListener() {
                        override fun onOpen(ws:WebSocket,response:Response) {if(protocol!="rex.control.v1") data=ws}
                        override fun onMessage(ws:WebSocket,text:String) {
                            val value=JSONObject(text)
                            if(value.optString("type")=="hello") {
                                val revision = if (download == null) 11 else 19
                                assertEquals(revision,value.getInt("api_revision"))
                                ws.send("""{"type":"welcome","protocol":"rex.control.v1","api_revision":$revision,"limits":{"max_message_bytes":65536}}""")
                            } else {
                                val method=value.getString("method")
                                val payload=if(method=="session.attach") """{"view":{}}""" else if(download!=null) {
                                    assertEquals("com.superlogical.terminal.download_begin",method)
                                    """{"ticket":"AAAAAAAAAAAAAAAAAAAAAA","size":${download.size}}"""
                                } else {
                                    assertEquals("com.superlogical.terminal.upload_begin",method);target=value.getJSONObject("payload")
                                    """{"ticket":"AAAAAAAAAAAAAAAAAAAAAA","expires_in_ms":60000}"""
                                }
                                ws.send("""{"type":"response","id":"${value.getString("id")}","payload":$payload}""")
                            }
                        }
                        override fun onMessage(ws:WebSocket,value:ByteString) {
                            if(hello.count>0) {
                                assertArrayEquals(byteArrayOf(1)+ByteArray(16),value.toByteArray())
                                hello.countDown()
                                if(welcome) {val reply=ByteArray(32);reply[0]=0x81.toByte();reply[24]=1;ws.send(ByteString.of(*reply))}
                                if (download != null) {
                                    ws.send(ByteString.of(*download))
                                    ws.send(ByteString.EMPTY)
                                    ws.close(1000, "")
                                }
                            } else if(value.size==0) eof.countDown() else {
                                synchronized(bytes) {bytes.write(value.toByteArray())}
                                if(chunkDelayMs>0) Thread.sleep(chunkDelayMs)
                            }
                        }
                        override fun onClosing(ws:WebSocket,code:Int,reason:String) {
                            ws.close(code,reason)
                            if(ws===data && code==1000) dataClosed.countDown()
                        }
                    })
                }
            }
            server.start(InetAddress.getByName("127.0.0.1"),0)
        }
        fun target()=ImageTarget("fixture","http://127.0.0.1:${server.port}","session:original","block:original",1,1,ProgramKind.CODEX,"Original pane")
        override fun close() {server.shutdown()}
    }
    @Test @SdkSuppress(minSdkVersion = 29)
    fun savesToANewDocumentAndUploadsItWithoutACacheCopy() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val context = instrumentation.targetContext
        val resolver = context.contentResolver
        val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "concertina-transfer-${System.nanoTime()}.png")
            put(MediaStore.Downloads.MIME_TYPE, "image/png")
        }))
        try {
            assertEquals(0L, requireNotNull(resolver.emptyDownloadDocument(uri)).use { it.length })
            Peer(download = TestImageProvider.png).use { peer ->
                val downloads = FileDownloads(context, scope)
                val target = FileDownloadTarget(ServerProfile.create("Local", peer.target().endpoint), "s", "b", "/test.png")
                main { downloads.start(target, uri) }
                await { downloads.active == null }
                assertEquals(downloads.notice, TestImageProvider.png.size.toLong(), downloads.completed?.bytesTotal)
            }
            // Replacements must go through staging without modifying the existing contents.
            assertNull(resolver.emptyDownloadDocument(uri))
            assertArrayEquals(TestImageProvider.png, resolver.openInputStream(uri)!!.use { it.readBytes() })
            Peer().use { peer ->
                var direct = false
                val uploads = ImageUploads(context, scope, RexUploadBackend { target, image, progress ->
                    direct = image.source is TransferFile.Document
                    RexImageUpload().upload(target, image, progress)
                })
                main { assertTrue(uploads.start(uri, peer.target())) }
                assertTrue(peer.eof.await(10, TimeUnit.SECONDS))
                assertTrue(direct)
                assertArrayEquals(TestImageProvider.png, synchronized(peer.bytes) { peer.bytes.toByteArray() })
                peer.data!!.close(1000, "")
                await { uploads.state?.phase == ImagePhase.SUCCESS }
                main { uploads.close() }
            }
        } finally {
            scope.cancel()
            resolver.delete(uri, null, null)
        }
    }

    @Test fun onlyUploadsTheGrantedAssetRange() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val uri = TestImageProvider.uri.buildUpon().appendPath("range").build()
        val target = ImageTarget("fixture", "https://fixture", "s", "b", 1, 1, ProgramKind.CODEX, "Fixture")
        var contents: ByteArray? = null
        val uploads = ImageUploads(instrumentation.targetContext, scope, RexUploadBackend { _, image, _ ->
            contents = (image.source as TransferFile.Staged).file.readBytes()
            RexUploadResult("done", "")
        })
        try {
            main { assertTrue(uploads.start(uri, target)) }
            await { uploads.state?.phase == ImagePhase.SUCCESS }
            assertArrayEquals(byteArrayOf(1, 2, 3), contents)
        } finally { main { uploads.close(); scope.cancel() } }
    }

    @Test fun nativePickerUploadWaitsForConfirmationShowsSuccessThenDisappearsWithoutNotice() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate);lateinit var uploads:ImageUploads;var released=0
        Peer().use {peer->try {
            main {uploads=ImageUploads(instrumentation.targetContext,scope);assertTrue(uploads.start(TestImageProvider.uri,peer.target()) {released++})}
            assertTrue(peer.eof.await(10,TimeUnit.SECONDS));await {uploads.state?.phase==ImagePhase.FINISHING}
            assertArrayEquals(TestImageProvider.png,synchronized(peer.bytes) {peer.bytes.toByteArray()})
            assertEquals("session:original",peer.target!!.getString("session_id"));assertEquals("block:original",peer.target!!.getString("block_id"))
            assertEquals(TestImageProvider.png.size.toLong(),peer.target!!.getJSONObject("args").getLong("size"))
            peer.data!!.close(1000,"")
            await {uploads.state?.phase==ImagePhase.SUCCESS}
            main {assertEquals("",uploads.notice)}
            await {uploads.state==null}
            main {
                assertEquals(1,released);assertEquals("",uploads.notice);assertFalse(uploads.retryable)
                assertTrue(uploads.start(TestImageProvider.uri,peer.target()))
                uploads.cancel()
            }
        } finally {main {uploads.close();scope.cancel()}}}
    }
    @Test fun lostFinalConfirmationDisablesRetry() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate);lateinit var uploads:ImageUploads
        Peer().use {peer->try {
            main {uploads=ImageUploads(instrumentation.targetContext,scope);uploads.start(TestImageProvider.uri,peer.target())}
            assertTrue(peer.eof.await(10,TimeUnit.SECONDS));peer.server.shutdown();await {uploads.state?.phase==ImagePhase.FAILED}
            main {assertFalse(uploads.retryable);assertTrue(uploads.state!!.error.contains("Check the original terminal"))}
        } finally {main {uploads.close();scope.cancel()}}}
    }
    @Test fun cancelClosesNativeUploadWhileWaitingForHandshake() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate);lateinit var uploads:ImageUploads
        Peer(welcome=false).use {peer->try {
            main {uploads=ImageUploads(instrumentation.targetContext,scope);uploads.start(TestImageProvider.uri,peer.target())}
            assertTrue(peer.hello.await(10,TimeUnit.SECONDS));main {assertEquals(ImagePhase.PREPARING,uploads.state?.phase);uploads.cancel();assertNull(uploads.state)}
            assertTrue(peer.dataClosed.await(5,TimeUnit.SECONDS));assertEquals(1L,peer.eof.count)
        } finally {main {uploads.close();scope.cancel()}}}
    }
    @Test fun unsupportedServerExplainsUpgradeWithoutAnotherUploadBackend() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate);lateinit var uploads:ImageUploads
        try {
            main {
                uploads=ImageUploads(instrumentation.targetContext,scope,RexUploadBackend {_,_,_->RexUploadResult("unsupported","")})
                uploads.start(TestImageProvider.uri,ImageTarget("fixture","https://fixture","s","b",1,1,ProgramKind.CODEX,"Fixture"))
            }
            await {uploads.state?.phase==ImagePhase.FAILED}
            main {assertTrue(uploads.state!!.error.contains("Update the Rex server"))}
        } finally {main {uploads.close();scope.cancel()}}
    }

    @Test fun aCanceledBackendDoesNotLeaveTheNextUploadBlocked() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        val target=ImageTarget("fixture","https://fixture","s","b",1,1,ProgramKind.CODEX,"Fixture")
        val uploads=ImageUploads(instrumentation.targetContext,scope,RexUploadBackend {_,_,_->RexUploadResult("canceled","")})
        try {
            main {assertTrue(uploads.start(TestImageProvider.uri,target))}
            await {uploads.state==null}
            main {assertTrue(uploads.start(TestImageProvider.uri,target))}
        } finally {main {uploads.close();scope.cancel()}}
    }

    @Test fun retryResumesTheBatchAtTheFailedFileInTheOriginalPane() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val target = ImageTarget("fixture", "https://fixture", "s", "b", 1, 1, ProgramKind.CODEX, "Fixture")
        val first = TestImageProvider.uri
        val second = first.buildUpon().appendPath("bad").build()
        val third = first.buildUpon().appendPath("last.png").build()
        val calls = mutableListOf<Pair<ImageTarget, List<Byte>>>()
        val uploads = ImageUploads(instrumentation.targetContext, scope, RexUploadBackend { destination, image, _ ->
            calls.add(destination to (image.source as TransferFile.Staged).file.readBytes().toList())
            if (calls.size == 2) RexUploadResult("failed", "Connection closed") else RexUploadResult("done", "")
        })
        try {
            main { assertTrue(uploads.start(listOf(first, second, third), target)) }
            await { uploads.state?.phase == ImagePhase.FAILED }
            main {
                assertEquals(2, calls.size)
                assertEquals(2, uploads.state?.fileNumber)
                assertEquals(3, uploads.state?.totalFiles)
                assertTrue(uploads.retryable)
                uploads.retry()
            }
            await { uploads.state?.phase == ImagePhase.SUCCESS }
            main {
                assertEquals(3, uploads.state?.fileNumber)
                assertEquals(List(4) { target }, calls.map { it.first })
                val png = TestImageProvider.png.toList()
                val file = byteArrayOf(1, 2, 3).toList()
                assertEquals(listOf(png, file, file, png), calls.map { it.second })
            }
        } finally { main { uploads.close(); scope.cancel() } }
    }

    @Test fun cancelDiscardsTheRemainingFilesAndAllowsAnotherUpload() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val target = ImageTarget("fixture", "https://fixture", "s", "b", 1, 1, ProgramKind.CODEX, "Fixture")
        val first = TestImageProvider.uri
        val second = first.buildUpon().appendPath("bad").build()
        val calls = mutableListOf<String>()
        val uploads = ImageUploads(instrumentation.targetContext, scope, RexUploadBackend { _, image, _ ->
            calls.add(image.name)
            if (calls.size == 1) awaitCancellation()
            RexUploadResult("done", "")
        })
        try {
            main { assertTrue(uploads.start(listOf(first, second), target)) }
            await { calls.size == 1 }
            main {
                uploads.cancel()
                assertNull(uploads.state)
                assertTrue(uploads.start(first, target))
            }
            await { uploads.state?.phase == ImagePhase.SUCCESS }
            main { assertEquals(listOf("image.png", "image.png"), calls) }
        } finally { main { uploads.close(); scope.cancel() } }
    }

    @Test fun throttledNativeReceiverProducesIntermediateAndroidProgress() {
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        val file=File(instrumentation.targetContext.cacheDir,"progress-fixture.png")
        file.writeBytes(TestImageProvider.png+ByteArray(1536*1024))
        val updates=mutableListOf<Pair<String,Float>>();var result:RexUploadResult?=null
        Peer(chunkDelayMs=15).use {peer->try {
            val image = PreparedUpload(TransferFile.Staged(file), "fixture.png")
            main {scope.launch {result=RexImageUpload().upload(peer.target(),image) {phase,sent,total->
                updates+=phase to if(total>0) sent.toFloat()/total else 0f
            }}}
            assertTrue(peer.eof.await(10,TimeUnit.SECONDS))
            await {updates.any {it.first=="finishing"}}
            main {
                val intermediate=updates.filter {it.first=="sending" && it.second>0f && it.second<1f}
                assertTrue("Expected visible intermediate progress: $updates",intermediate.map {it.second}.distinct().size>=3)
                assertTrue(intermediate.zipWithNext().all {(a,b)->b.second>=a.second})
            }
            peer.data!!.close(1000,"");await {result!=null}
            main {assertEquals("done",result!!.phase)}
        } finally {main {scope.cancel()};file.delete()}}
    }

}
