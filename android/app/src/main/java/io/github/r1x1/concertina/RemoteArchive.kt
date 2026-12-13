package io.github.r1x1.concertina

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream

internal const val MAX_ARCHIVE_ENTRIES = 10_000
internal const val MAX_ARCHIVE_BYTES = 256L * 1024 * 1024

internal fun safeComponent(name: String) = name.isNotBlank() && name != "." && name != ".." &&
    name.none { it == '/' || it == '\\' || it == ':' || it.isISOControl() }

private fun checkArchivePath(path: String) {
    check(path.length <= 4096 && path.count { it == '/' } < 64 && path.split('/').all(::safeComponent)) {
        "This selection contains an unsafe or unsupported path."
    }
}

internal suspend fun InputStream.copyLimited(output: OutputStream, limit: Long): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = read(buffer)
        if (count < 0) return total
        total += count
        check(total <= limit) { "The selection is too large or a file changed during upload." }
        output.write(buffer, 0, count)
    }
}

internal data class ArchiveCounts(val roots: Int, val entries: Int, val bytes: Long)

internal class UploadArchive(private val output: TarArchiveOutputStream, private val budget: Long) {
    private val names = mutableSetOf<String>()
    private var bytes = 0L
    private var roots = 0
    val remaining get() = budget - bytes
    val counts get() = ArchiveCounts(roots, names.size, bytes)

    init {
        output.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
        output.setAddPaxHeadersForNonAsciiNames(true)
    }

    suspend fun add(path: String, size: Long = 0, input: InputStream? = null) {
        currentCoroutineContext().ensureActive()
        checkArchivePath(path)
        check(names.size < MAX_ARCHIVE_ENTRIES) { "Choose up to 10,000 files and folders." }
        check(names.add(path)) { "The selection contains duplicate names." }
        check(size in 0..remaining) { "The selection exceeds available space or the 256 MiB limit." }
        if ('/' !in path) roots++
        val entry = TarArchiveEntry(if (input == null) "$path/" else path)
        entry.size = size
        output.putArchiveEntry(entry)
        if (input != null) {
            check(input.copyLimited(output, size) == size) { "A file changed during upload." }
        }
        output.closeArchiveEntry()
        bytes += size
        check(output.bytesWritten + 1024 <= budget) { "The archive exceeds available space or the 256 MiB limit." }
    }
}

internal data class SavedEntry(val path: String, val directory: Boolean, val offset: Long, val size: Long)
internal data class ArchiveIndex(val entries: List<SavedEntry>, val skippedLinks: Int)

// Inspect the whole archive before creating anything in the chosen document tree.
// Only ordinary file byte ranges are copied. Never resolve archive links on Android.
internal suspend fun inspectDownload(file: File, expected: Map<String, Boolean>): ArchiveIndex {
    val entries = mutableListOf<SavedEntry>()
    val directories = mutableSetOf<String>()
    val names = mutableSetOf<String>()
    val roots = mutableMapOf<String, Boolean>()
    var links = 0
    val length = file.length()
    check(length in 1024..MAX_ARCHIVE_BYTES && length % 512 == 0L)
    TarArchiveInputStream(file.inputStream().buffered()).use { input ->
        while (true) {
            currentCoroutineContext().ensureActive()
            val entry = input.nextEntry ?: break
            val path = entry.name.removeSuffix("/")
            checkArchivePath(path)
            check(names.size < MAX_ARCHIVE_ENTRIES && names.add(path)) { "Too many items or duplicate paths in download." }
            check(entry.isCheckSumOK && !entry.isSparse && entry.size in 0..(length - input.bytesRead - 1024))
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
            entries += SavedEntry(path, entry.isDirectory, input.bytesRead, entry.size)
        }
    }
    check(roots == expected && roots.isNotEmpty()) { "Incomplete download." }
    return ArchiveIndex(entries, links)
}
