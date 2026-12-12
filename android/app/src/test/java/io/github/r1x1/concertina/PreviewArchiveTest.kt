package io.github.r1x1.concertina

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PreviewArchiveTest {
    @get:Rule val temp=TemporaryFolder()

    private fun archive(file: File) {
        ZipOutputStream(file.outputStream()).use {zip->
            for(name in listOf("docs/notes.md","../outside.txt","empty.txt","docs/data.json")) {
                zip.putNextEntry(ZipEntry(name))
                if(name!="empty.txt") zip.write("value: $name".toByteArray())
                zip.closeEntry()
            }
        }
    }

    @Test fun unlinkBeforeOpeningMembersAndNeverUseArchiveNamesOnDisk()=runBlocking {
        val cache=temp.root
        TemporaryDownloads.stage(cache) {file->
            archive(file)
            showTemporaryPreview(file) {content->
                assertFalse(file.exists())
                val zip=content as PreviewArchive
                assertTrue(zip.partial)
                assertEquals(listOf("docs/data.json","docs/notes.md","empty.txt"),zip.members.map {it.path})
                zip.preview(cache,zip.members[1]) {child->
                    assertEquals("value: docs/notes.md",(child as FilePreview.Text).source)
                    assertFalse(File(cache,"docs").exists())
                    assertFalse(File(cache,"outside.txt").exists())
                    assertTrue(TemporaryDownloads.prepare(cache).listFiles()!!.isEmpty())
                }
                zip.preview(cache,zip.members[2]) {assertEquals("",(it as FilePreview.Text).source)}
                val job=launch(start=CoroutineStart.UNDISPATCHED) {
                    zip.preview(cache,zip.members.first()) {awaitCancellation()}
                }
                job.cancelAndJoin()
                assertTrue(TemporaryDownloads.prepare(cache).listFiles()!!.isEmpty())
            }
        }
    }

    @Test fun nestedZipIsRejectedWithoutLeavingFilesBehind()=runBlocking {
        val cache=temp.root
        val result=runCatching {
            TemporaryDownloads.stage(cache) {file->
                archive(file)
                showTemporaryPreview(file,insideArchive=true) {fail("Unexpected nested preview")}
            }
        }
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("Nested archives"))
        assertTrue(TemporaryDownloads.prepare(cache).listFiles()!!.isEmpty())
    }
}
