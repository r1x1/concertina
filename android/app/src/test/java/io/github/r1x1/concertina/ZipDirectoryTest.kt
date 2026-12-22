package io.github.r1x1.concertina

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.apache.commons.compress.archivers.zip.Zip64Mode
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ZipDirectoryTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun oversizedDirectoryIsRejectedEvenForOfficeFilesWithFewEntries() {
        val file = temp.newFile("large.docx")
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            val note = "x".repeat(60_000)
            repeat(70) { zip.putNextEntry(ZipEntry("item$it").apply { comment = note }) }
        }
        val error = assertThrows(ZipDirectoryTooLarge::class.java) { PreviewArchive.open(file).close() }
        assertTrue(previewError(error).contains("metadata"))
    }

    @Test fun directoryRecordsCountEvenWhenTheyWouldNotBeListed() {
        val file = temp.newFile()
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            repeat(20_001) { zip.putNextEntry(ZipEntry("folder$it/")) }
        }
        assertThrows(ZipDirectoryTooLarge::class.java) { PreviewArchive.open(file).close() }
    }

    @Test fun partialListingStillWorksWithAnArchiveComment() {
        val file = temp.newFile()
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            zip.setComment("x".repeat(65535))
            repeat(5001) { zip.putNextEntry(ZipEntry("item$it")) }
        }
        PreviewArchive.open(file).use {
            assertTrue(it.partial)
            assertEquals(5000, it.members.size)
        }
    }

    @Test fun directoryMustContainExactlyTheDeclaredRecords() {
        val file = temp.newFile()
        ZipOutputStream(file.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("first"))
            zip.putNextEntry(ZipEntry("second"))
        }
        val bytes = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val end = bytes.limit() - ZipFile.ENDHDR
        bytes.putShort(end + ZipFile.ENDSUB, 1)
        bytes.putShort(end + ZipFile.ENDTOT, 1)
        file.writeBytes(bytes.array())
        assertThrows(ZipException::class.java) { checkZipDirectory(file) }
    }

    @Test fun zip64DirectoryMustAgreeWithTheFooterAndRespectTheByteLimit() {
        val file = temp.newFile()
        ZipArchiveOutputStream(file).use { zip ->
            zip.setUseZip64(Zip64Mode.AlwaysWithCompatibility)
            zip.putArchiveEntry(ZipArchiveEntry("notes"))
            zip.closeArchiveEntry()
        }
        PreviewArchive.open(file).use { assertEquals("notes", it.members.single().name) }

        val bytes = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val end = bytes.limit() - ZipFile.ENDHDR
        val zip64 = bytes.getLong(end - 20 + 8).toInt()
        bytes.putInt(end + ZipFile.ENDSIZ, bytes.getLong(zip64 + 40).toInt() + 1)
        file.writeBytes(bytes.array())
        assertThrows(ZipException::class.java) { checkZipDirectory(file) }

        bytes.putInt(end + ZipFile.ENDSIZ, -1)
        bytes.putLong(zip64 + 40, 4L * 1024 * 1024 + 1)
        file.writeBytes(bytes.array())
        assertThrows(ZipDirectoryTooLarge::class.java) { checkZipDirectory(file) }
    }
}
