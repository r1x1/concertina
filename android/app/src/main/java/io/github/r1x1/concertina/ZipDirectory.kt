package io.github.r1x1.concertina

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipException
import java.util.zip.ZipFile

internal class ZipDirectoryTooLarge : ZipException()

private const val MAX_DIRECTORY_BYTES = 4 * 1024 * 1024
private const val MAX_RECORDS = 20_000
private const val ZIP64_LOCATOR = 20
private const val ZIP64_END = 56

private fun valid(condition: Boolean) {
    if (!condition) throw ZipException("Invalid or unsupported ZIP directory")
}

private fun ByteBuffer.u16(offset: Int) = getShort(offset).toInt() and 0xffff
private fun ByteBuffer.u32(offset: Int) = getInt(offset).toLong() and 0xffffffffL

private fun RandomAccessFile.readAt(offset: Long, size: Int): ByteBuffer {
    seek(offset)
    return ByteBuffer.wrap(ByteArray(size).also { readFully(it) }).order(ByteOrder.LITTLE_ENDIAN)
}

// ZipFile indexes the entire directory in its constructor, before the viewer can
// limit its listing. Inspect the staged file first, without opening any entries.
internal fun checkZipDirectory(file: File) = RandomAccessFile(file, "r").use { input ->
    val length = input.length()
    val tailSize = minOf(length, 65535L + ZipFile.ENDHDR + ZIP64_LOCATOR + ZIP64_END).toInt()
    val tail = input.readAt(length - tailSize, tailSize)
    val end = (tailSize - ZipFile.ENDHDR downTo 0).firstOrNull { tail.u32(it) == ZipFile.ENDSIG }
        ?: throw ZipException("Missing ZIP directory")
    valid(end + ZipFile.ENDHDR + tail.u16(end + ZipFile.ENDCOM) == tailSize)
    valid(tail.getInt(end + 4) == 0) // Single disk only.
    var count = tail.u16(end + ZipFile.ENDTOT).toLong()
    valid(tail.u16(end + ZipFile.ENDSUB).toLong() == count)
    var size = tail.u32(end + ZipFile.ENDSIZ)
    var offset = tail.u32(end + ZipFile.ENDOFF)
    var directoryEnd = length - tailSize + end

    // A ZIP64 locator can override even non-sentinel fields. Accept the standard
    // fixed-size record only, and require both sets of values to agree.
    val locator = end - ZIP64_LOCATOR
    if (locator >= 0 && tail.getInt(locator) == 0x07064b50) {
        val record = locator - ZIP64_END
        directoryEnd -= ZIP64_LOCATOR + ZIP64_END
        valid(record >= 0 && tail.getLong(locator + 8) == directoryEnd)
        valid(tail.getInt(locator + 4) == 0 && tail.getInt(locator + 16) == 1)
        valid(tail.getInt(record) == 0x06064b50 && tail.getLong(record + 4) == 44L)
        valid(tail.getLong(record + 16) == 0L)
        fun field(position: Int, original: Long, sentinel: Long): Long {
            val value = tail.getLong(record + position)
            valid(value >= 0 && (original == sentinel || original == value))
            return value
        }
        count = field(32, count, 0xffff)
        valid(tail.getLong(record + 24) == count)
        size = field(40, size, 0xffffffffL)
        offset = field(48, offset, 0xffffffffL)
    }

    if (size > MAX_DIRECTORY_BYTES || count > MAX_RECORDS) throw ZipDirectoryTooLarge()
    valid(offset == directoryEnd - size)
    val directory = input.readAt(offset, size.toInt())
    // Count actual records, including folders and names the viewer will skip.
    // A forged small count must not let ZipFile rebuild a much larger index.
    var pos = 0
    repeat(count.toInt()) {
        valid(pos + ZipFile.CENHDR <= size && directory.u32(pos) == ZipFile.CENSIG)
        pos += ZipFile.CENHDR + directory.u16(pos + ZipFile.CENNAM) +
            directory.u16(pos + ZipFile.CENEXT) + directory.u16(pos + ZipFile.CENCOM)
    }
    valid(pos.toLong() == size)
}
