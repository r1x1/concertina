package io.github.r1x1.concertina

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemoteArchiveTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun roundTripsMoreThanTenThousandShortPaths() = runBlocking {
        val file = temp.newFile()
        TarArchiveOutputStream(file.outputStream().buffered()).use { tar ->
            val archive = UploadArchive(tar, 16L shl 20)
            archive.add("docs")
            repeat(10_001) { archive.add("docs/$it", 0, "".byteInputStream()) }
        }
        assertEquals(10_002, inspectDownload(file, mapOf("docs" to true)).entries.size)
        assertThrows(IllegalStateException::class.java) { ArchiveMetadata().reserve(Long.MAX_VALUE) }
        Unit
    }

    @Test fun preservesEmptyFoldersUnicodeFilesAndMultipleRoots() = runBlocking {
        val file = temp.newFile()
        val longPath = "docs/" + "Å".repeat(101) + ".txt"
        val text = "hello".toByteArray()
        val counts = TarArchiveOutputStream(file.outputStream()).use { tar ->
            val archive = UploadArchive(tar, 16 * 1024L)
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

    @Test fun largeEntryUsesPaxSizeAndPreservesFollowingOffsets() = runBlocking {
        val file = temp.newFile()
        val size = 9L * 1024 * 1024 * 1024
        // Keep the real upload headers, then use a sparse file for the payload.
        val headerWritten = java.io.IOException()
        val result = runCatching {
            TarArchiveOutputStream(file.outputStream()).use { tar ->
                UploadArchive(tar, size + 4096).add("large", size, object : InputStream() {
                    override fun read(): Int = throw headerWritten
                })
            }
        }
        assertSame(headerWritten, result.exceptionOrNull())
        val offset = file.length()
        RandomAccessFile(file, "rw").use {
            it.seek(offset + size)
            it.write(archive(TarArchiveEntry("last")).readBytes())
        }
        val index = inspectDownload(file, mapOf("large" to false, "last" to false))
        assertEquals(SavedEntry("large", false, offset, size), index.entries.first())
        assertEquals(SavedEntry("last", false, offset + size + 512, 0), index.entries.last())
    }

    @Test fun rejectsTruncatedPayloadsAndOversizedMetadataBeforeSkipping() = runBlocking {
        val file = temp.newFile()
        val expected = mapOf("large" to false)
        val header = ByteArray(512)
        TarArchiveEntry("large").apply { size = 1024 }.writeEntryHeader(header)
        file.writeBytes(header + ByteArray(1024))
        assertTrue(runCatching { inspectDownload(file, expected) }.isFailure)
        TarArchiveEntry("././@LongLink", 'L'.code.toByte()).apply { size = 128 * 1024L }.writeEntryHeader(header)
        file.writeBytes(header + ByteArray(1024))
        val result = runCatching { inspectDownload(file, expected) }
        assertEquals("Oversized archive metadata.", result.exceptionOrNull()?.message)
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
        for ((budget, length) in listOf(100L to 3L, 2047L to 3L, 4096L to 2L, 4096L to 4L)) {
            val result = runCatching {
                TarArchiveOutputStream(temp.newFile().outputStream()).use {
                    UploadArchive(it, budget).add("file", length, "abc".byteInputStream())
                }
            }
            assertTrue(result.isFailure)
        }
    }
}
