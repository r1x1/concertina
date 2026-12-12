package io.github.r1x1.concertina

import java.io.File
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FilePreviewTest {
    @get:Rule val temp=TemporaryFolder()

    @Test fun missingFilesAndDirectoriesHaveReadableMessages() {
        val target=FileDownloadTarget(ServerProfile.create("Desktop","http://127.0.0.1"),"session","pane","/tmp/test.png",wsl=true)
        val missing=downloadError(target,IllegalStateException("com.superlogical.terminal.download_begin: not found (code=not_found, status=404)"))
        assertTrue(missing.contains("test.png") && missing.contains("Debian"))
        assertFalse(missing.contains("download_begin"))
        val folder=downloadError(target,IllegalStateException("not a regular file: path is a directory (code=bad_request)"))
        assertTrue(folder.contains("regular file"))
        val internal=downloadError(target,IllegalStateException("com.superlogical.terminal.download_chunk: denied"))
        assertFalse(internal.contains("download_chunk"))
        assertTrue(previewError(SecurityException()).contains("password"))
        assertTrue(previewError(java.util.zip.ZipException()).contains("archive"))
    }

    @Test fun boundedLayoutPreservesTextAndHandlesUnicode() {
        fun text(value: String)=value.toByteArray().let {previewText(it.inputStream(),it.size.toLong())}
        assertEquals(listOf("one","two",""),text("\uFEFFone\r\ntwo\n").rows)
        val long="x".repeat(4095)+"🍄"+"b".repeat(5000)
        val wrapped=text(long)
        assertEquals(long,wrapped.rows.joinToString(""))
        assertFalse(wrapped.rows.first().last().isHighSurrogate())
        assertThrows(IllegalStateException::class.java) {text("test\u0000data")}
        val cut=text("x".repeat(PREVIEW_TEXT_BYTES-2)+"🍄")
        assertTrue(cut.truncated)
        assertEquals(PREVIEW_TEXT_BYTES-2,cut.rows.sumOf {it.length})
        assertEquals(512 to 256,previewSize(512,256))
        assertEquals(4096 to 256,previewSize(16384,1024))
        assertTrue(previewSize(15000,15000).first<=2450)
    }

    @Test fun stagingCleansUpAfterSuccessFailureCancellationAndProcessRestart()=runBlocking {
        val cache=temp.root
        val orphan=File(cache,"terminal-downloads/old.part")
        orphan.parentFile!!.mkdirs()
        orphan.writeText("old")
        TemporaryDownloads.stage(cache) {file->
            assertFalse(orphan.exists())
            file.writeText("hello")
            assertTrue(file.exists())
            showTemporaryPreview(file) {preview->
                assertEquals(listOf("hello"),(preview as FilePreview.Text).rows)
                assertFalse(file.exists())
            }
        }
        assertTrue(runCatching {TemporaryDownloads.stage(cache) {error("interrupted")}}.isFailure)
        val job=launch(start=CoroutineStart.UNDISPATCHED) {
            TemporaryDownloads.stage(cache) {file->file.writeText("partial");awaitCancellation()}
        }
        job.cancelAndJoin()
        assertTrue(orphan.parentFile!!.listFiles()!!.isEmpty())
    }
}
