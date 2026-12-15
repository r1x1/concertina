package io.github.r1x1.concertina

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import org.json.JSONObject
import java.io.Closeable
import java.io.File

internal sealed interface TransferFile : Closeable {
    val length: Long

    class Staged(val file: File) : TransferFile {
        override val length get() = file.length()
        override fun close() { file.delete() }
    }

    class Document(val descriptor: ParcelFileDescriptor) : TransferFile {
        override val length get() = descriptor.statSize
        fun availableBytes(): Long {
            // A selected document can live on a different volume from the app cache.
            // Providers without filesystem statistics enforce their own quota on write.
            return runCatching {
                val fs = Os.fstatvfs(descriptor.fileDescriptor)
                Math.multiplyExact(fs.f_bavail, fs.f_frsize).takeIf { it >= 0 && fs.f_blocks > 0 && fs.f_frsize > 0 }
            }.getOrNull() ?: Long.MAX_VALUE
        }
        override fun close() = descriptor.close()
    }

    fun start(request: JSONObject, create: (String, Int) -> Long): Long = when (this) {
        is Staged -> create(request.put("path", file.absolutePath).toString(), -1)
        is Document -> create(request.toString(), descriptor.fd)
    }
}

// "rw" preserves an existing document. Only an empty, seekable file can be
// restored after cancellation. Other providers use the staged replacement path.
internal fun ContentResolver.emptyDownloadDocument(uri: Uri): TransferFile.Document? {
    val descriptor = try { openFileDescriptor(uri, "rw") } catch (_: Exception) { null } ?: return null
    val usable = runCatching {
        val fd = descriptor.fileDescriptor
        val stat = Os.fstat(fd)
        OsConstants.S_ISREG(stat.st_mode) && stat.st_size == 0L && Os.lseek(fd, 0, OsConstants.SEEK_END) == 0L
    }.getOrDefault(false)
    if (usable) return TransferFile.Document(descriptor)
    descriptor.close()
    return null
}
