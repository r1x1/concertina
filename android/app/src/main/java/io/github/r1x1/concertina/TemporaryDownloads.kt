package io.github.r1x1.concertina

import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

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
