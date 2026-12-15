package io.github.r1x1.concertina

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun stagingBudget(usableSpace: Long) =
    (usableSpace - 64L * 1024 * 1024).coerceAtLeast(0L)

internal suspend fun InputStream.copyLimited(output: OutputStream, limit: Long, staged: File? = null): Long {
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    var nextCheck = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = read(buffer)
        if (count < 0) return total
        check(count <= limit - total) { "Not enough temporary space or a file changed during upload." }
        if (staged != null && total + count >= nextCheck) {
            val interval = 1024L * 1024
            check(stagingBudget(staged.usableSpace) >= count + minOf(interval, limit - total - count)) {
                "Not enough temporary space for this upload."
            }
            nextCheck = total + count + interval
        }
        output.write(buffer, 0, count)
        total += count
    }
}

/** Only call on an IO dispatcher. The first use in a new process clears
 * interrupted transfers. A second activity must never clear a live transfer.
 */
internal object TemporaryDownloads {
    private var directory: File?=null

    @Synchronized fun prepare(cache: File): File {
        val dir=File(cache,"terminal-downloads")
        if(dir!=directory) {
            dir.listFiles()?.forEach {it.delete()}
            directory=dir
        }
        return dir
    }

    suspend fun <T> stage(cache: File,read: suspend (File)->T): T {
        val dir=prepare(cache)
        check(dir.isDirectory || dir.mkdirs() || dir.isDirectory) {"Could not prepare temporary storage."}
        val file=File.createTempFile("download-",".part",dir)
        try {
            currentCoroutineContext().ensureActive()
            return read(file)
        } finally {
            file.delete()
        }
    }
}
