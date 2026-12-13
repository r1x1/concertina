package io.github.r1x1.concertina

import java.io.File
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteArchiveTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun preservesEmptyFoldersUnicodeFilesAndMultipleRoots() = runBlocking {
        val file = temp.newFile()
        val longPath = "docs/" + "Å".repeat(101) + ".txt"
        val text = "hello".toByteArray()
        val counts = TarArchiveOutputStream(file.outputStream()).use { tar ->
            val archive = UploadArchive(tar, MAX_ARCHIVE_BYTES)
            archive.add("docs")
            archive.add("docs/empty")
            archive.add(longPath, text.size.toLong(), text.inputStream())
            archive.add("empty.txt", 0, "".byteInputStream())
            archive.counts
        }
        assertEquals(ArchiveCounts(2, 4, 5L), counts)
        val index = inspectDownload(file, mapOf("docs" to true, "empty.txt" to false))
        assertEquals(listOf("docs", "docs/empty", longPath, "empty.txt"), index.entries.map { it.path })
        val entry = index.entries[2]
        assertEquals(5L, entry.size)
        assertArrayEquals(text, file.readBytes().copyOfRange(entry.offset.toInt(), entry.offset.toInt() + 5))
    }

    private fun archive(vararg entries: TarArchiveEntry): File = temp.newFile().also { file ->
        TarArchiveOutputStream(file.outputStream()).use { out ->
            entries.forEach { out.putArchiveEntry(it); out.closeArchiveEntry() }
        }
    }

    @Test fun neverFollowsLinksOrUnselectedPaths() = runBlocking {
        val root = TarArchiveEntry("docs/")
        val link = TarArchiveEntry("docs/link", '2'.code.toByte()).apply { linkName = "../outside" }
        val expected = mapOf("docs" to true)
        val index = inspectDownload(archive(root, link), expected)
        assertEquals(1, index.skippedLinks)
        assertEquals("docs", index.entries.single().path)
        for (bad in listOf("other", "docs/../escape", "docs/link/foo", "docs/dir\\bad", "docs//hidden", "docs/")) {
            val file = archive(root, link, TarArchiveEntry(bad))
            assertTrue(bad, runCatching { inspectDownload(file, expected) }.isFailure)
        }
        assertTrue(runCatching { inspectDownload(archive(root), expected + ("missing" to false)) }.isFailure)
    }

    @Test fun rejectsOverBudgetAndChangedSources() = runBlocking {
        for ((budget, length) in listOf(100L to 3L, 4096L to 2L, 4096L to 4L)) {
            val result = runCatching {
                TarArchiveOutputStream(temp.newFile().outputStream()).use {
                    UploadArchive(it, budget).add("file", length, "abc".byteInputStream())
                }
            }
            assertTrue(result.isFailure)
        }
    }
}
