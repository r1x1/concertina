package io.github.r1x1.concertina

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

// Account for the path sets, provider objects and directory metadata held while
// walking a selection. File contents are streamed independently of this budget.
internal class ArchiveMetadata {
    private val budget = PreviewBudget(PreviewBudget.capacity / 2)
    fun reserve(bytes: Long) {
        check(budget.reserve(bytes)) { "Too much folder metadata. Choose a smaller selection." }
    }
}
private fun tarPadding(size: Long) = (512 - size % 512) % 512

internal fun safeComponent(name: String) = name.isNotBlank() && name != "." && name != ".." &&
    name.none { it == '/' || it == '\\' || it == ':' || it.isISOControl() }

private fun checkArchivePath(path: String) {
    check(path.length <= 4096 && path.count { it == '/' } < 64 && path.split('/').all(::safeComponent)) {
        "This selection contains an unsafe or unsupported path."
    }
}

internal data class ArchiveCounts(val roots: Int, val entries: Int, val bytes: Long)

internal class UploadArchive(private val output: TarArchiveOutputStream, private val budget: Long,
    private val staged: File? = null) {
    val metadata = ArchiveMetadata()
    private val names = mutableSetOf<String>()
    private var bytes = 0L
    private var roots = 0
    // Reserve the two end records and count all headers and padding already written.
    val remaining get() = budget - output.bytesWritten - 1024
    val counts get() = ArchiveCounts(roots, names.size, bytes)

    init {
        output.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
        output.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
        output.setAddPaxHeadersForNonAsciiNames(true)
    }

    suspend fun add(path: String, size: Long = 0, input: InputStream? = null) {
        currentCoroutineContext().ensureActive()
        checkArchivePath(path)
        metadata.reserve(128L + 2L * path.length)
        check(names.add(path)) { "The selection contains duplicate names." }
        check(size in 0..remaining) { "Not enough temporary space for this upload." }
        if (staged != null && names.size % 256 == 0) {
            check(stagingBudget(staged.usableSpace) >= 1024) { "Not enough temporary space for this upload." }
        }
        if ('/' !in path) roots++
        val entry = TarArchiveEntry(if (input == null) "$path/" else path)
        entry.size = size
        output.putArchiveEntry(entry)
        check(size <= remaining - tarPadding(size)) { "Not enough temporary space for this upload." }
        if (input != null) {
            check(input.copyLimited(output, size, staged) == size) { "A file changed during upload." }
        }
        output.closeArchiveEntry()
        bytes += size
    }
}

internal data class SavedEntry(val path: String, val directory: Boolean, val offset: Long, val size: Long)
internal data class ArchiveIndex(val entries: List<SavedEntry>, val skippedLinks: Int)

// Commons Compress normally reads through each payload to reach the next header.
// The staged tar is seekable. Only metadata needs to pass through the parser.
private class ArchiveHeaders(private val file: FileInputStream) : TarArchiveInputStream(file) {
    private var records = 0

    override fun readRecord(): ByteArray? {
        check(++records <= 16) { "Too many extended headers in download." }
        return super.readRecord()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        // PAX and GNU long names are materialized in memory before nextEntry returns.
        check(currentEntry.size <= 64 * 1024) { "Oversized archive metadata." }
        return super.read(buffer, offset, length)
    }

    fun skipPayload(size: Long) {
        val padded = size + tarPadding(size)
        file.channel.position(bytesRead + padded)
        count(padded)
        setCurrentEntry(null)
        records = 0
    }
}

// Inspect the whole archive before creating anything in the chosen document tree.
// Only ordinary file byte ranges are copied. Never resolve archive links on Android.
internal suspend fun inspectDownload(file: File, expected: Map<String, Boolean>): ArchiveIndex {
    val metadata = ArchiveMetadata()
    val entries = mutableListOf<SavedEntry>()
    val directories = mutableSetOf<String>()
    val names = mutableSetOf<String>()
    val roots = mutableMapOf<String, Boolean>()
    var links = 0
    val length = file.length()
    check(length >= 1024 && length % 512 == 0L)
    ArchiveHeaders(file.inputStream()).use { input ->
        while (true) {
            currentCoroutineContext().ensureActive()
            val entry = input.nextEntry ?: break
            val path = entry.name.removeSuffix("/")
            checkArchivePath(path)
            metadata.reserve((if (entry.isDirectory) 512L else 256L) + 6L * path.length)
            check(names.add(path)) { "Duplicate paths in download." }
            val offset = input.bytesRead
            check(entry.isCheckSumOK && !entry.isSparse && entry.size in 0..(length - offset - 1024))
            input.skipPayload(entry.size)
            val parent = path.substringBeforeLast('/', "")
            if (parent.isEmpty()) {
                check(expected[path] == entry.isDirectory) { "Rex returned an unexpected item." }
                roots[path] = entry.isDirectory
            } else check(parent in directories) { "Missing parent folder in download." }
            if (entry.isSymbolicLink && parent.isNotEmpty()) {
                links++
                continue
            }
            check(entry.linkFlag.toInt() in listOf(0, '0'.code, '5'.code)) { "Unsupported item in download." }
            if (entry.isDirectory) {
                check(entry.size == 0L)
                directories += path
            }
            entries += SavedEntry(path, entry.isDirectory, offset, entry.size)
        }
    }
    check(roots == expected && roots.isNotEmpty()) { "Incomplete download." }
    return ArchiveIndex(entries, links)
}
