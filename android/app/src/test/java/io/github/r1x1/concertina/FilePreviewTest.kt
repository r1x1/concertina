package io.github.r1x1.concertina

import java.io.File
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FilePreviewTest {
    @get:Rule val temp=TemporaryFolder()

    @Test fun pdfCountsReachLaterPagesWithoutKeepingEachHighlight() {
        val hits=PdfHits()
        hits.add(0,1001)
        hits.add(1,0)
        hits.add(2,Int.MAX_VALUE)
        assertEquals(0 to 1000,hits.locate(1000))
        assertEquals(2 to 0,hits.locate(1001))
        assertEquals(2 to Int.MAX_VALUE-1,hits.locate(hits.size-1))
    }

    @Test fun missingFilesAndDirectoriesHaveReadableMessages() {
        val target=FileDownloadTarget(ServerProfile.create("Desktop","http://127.0.0.1"),"session","pane","/tmp/test.png",wsl=true)
        val missing=downloadError(target,IllegalStateException("com.superlogical.terminal.download_begin: not found (code=not_found, status=404)"))
        assertTrue(missing.contains("test.png") && missing.contains("Debian"))
        assertFalse(missing.contains("download_begin"))
        val folder=downloadError(target,IllegalStateException("not a regular file: path is a directory (code=bad_request)"))
        assertTrue(folder.contains("regular file"))
        val internal=downloadError(target,IllegalStateException("com.superlogical.terminal.download_chunk: denied"))
        assertFalse(internal.contains("download_chunk"))
        assertEquals("There isn’t enough temporary space for this file.",
            downloadError(target,IllegalStateException("Download exceeds the staging limit")))
        assertTrue(downloadError(target,IllegalStateException("code=too_large")).contains("server"))
        assertTrue(previewError(SecurityException()).contains("password"))
        assertTrue(previewError(java.util.zip.ZipException()).contains("archive"))
    }

    @Test fun stagingOnlyReservesFreeSpaceAndCopiesInBoundedChunks()=runBlocking {
        val mib=1024L*1024
        assertEquals(0L,stagingBudget(63*mib))
        assertEquals(1L,stagingBudget(64*mib+1))
        val size=5120*mib+1
        assertEquals(size,stagingBudget(size+64*mib))
        val input=object : java.io.InputStream() {
            var remaining=size
            override fun read(): Int=error("Expected a buffered read")
            override fun read(buffer: ByteArray,offset: Int,length: Int): Int {
                check(length in 1..64*1024)
                if(remaining==0L) return -1
                val count=minOf(length.toLong(),remaining).toInt()
                remaining-=count
                return count
            }
        }
        assertEquals(size,input.copyLimited(java.io.OutputStream.nullOutputStream(),size))
        val saved=java.io.ByteArrayOutputStream()
        assertTrue(runCatching {"abc".byteInputStream().copyLimited(saved,2)}.isFailure)
        assertEquals(0,saved.size())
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
        assertEquals(2449 to 2449,previewSize(15000,15000))
    }

    @Test fun unsupportedFilesCanBeReadAsTextAfterUnlinking()=runBlocking {
        val cases=listOf(
            "before\u0000after".toByteArray() to "before�after",
            ("café".toByteArray()+0xff.toByte()+"\nlast".toByteArray()) to "café�\nlast",
            ("\uFEFFfirst\u0000last".toByteArray(Charsets.UTF_16LE)+1.toByte()) to "first�last�",
        )
        for((bytes,expected) in cases) {
            val file=temp.newFile()
            file.writeBytes(bytes)
            showTemporaryPreview(file,"notes.html") {preview->
                assertFalse(file.exists())
                val text=(preview as TextFallback).decode()
                assertEquals(expected,text.source)
                assertFalse(text.truncated)
            }
        }
    }

    @Test fun binaryPagedFilesOfferABoundedPartialPreview()=runBlocking {
        val file=temp.newFile()
        file.writeBytes("start\n".toByteArray()+ByteArray(PREVIEW_TEXT_BYTES))
        showTemporaryPreview(file) {preview->
            val text=(preview as TextFallback).decode()
            assertTrue(text.truncated)
            assertEquals(PREVIEW_TEXT_BYTES,text.source.length)
            assertTrue(text.source.startsWith("start\n�"))
        }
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
        val failure=IllegalStateException("interrupted")
        assertSame(failure,runCatching {TemporaryDownloads.stage(cache) {throw failure}}.exceptionOrNull())
        assertTrue(orphan.parentFile!!.listFiles()!!.isEmpty())
        val job=launch(start=CoroutineStart.UNDISPATCHED) {
            TemporaryDownloads.stage(cache) {file->file.writeText("partial");awaitCancellation()}
        }
        job.cancelAndJoin()
        assertTrue(orphan.parentFile!!.listFiles()!!.isEmpty())
    }
}
