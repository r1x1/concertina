package io.github.r1x1.concertina

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import java.io.File
import java.io.RandomAccessFile

private data class LocalItem(val uri: Uri, val name: String, val directory: Boolean, val size: Long?)

private fun treeRoot(tree: Uri): Uri =
    DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

private suspend fun ContentResolver.items(uri: Uri, children: Boolean, metadata: ArchiveMetadata): List<LocalItem> {
    val queryUri = if (children) DocumentsContract.buildChildDocumentsUriUsingTree(uri,
        DocumentsContract.getDocumentId(uri)) else uri
    val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
    val cursor = query(queryUri, columns, null, null, null) ?: error("Android couldn’t read the selection.")
    val context = currentCoroutineContext()
    return cursor.use {
        buildList {
            while (it.moveToNext()) {
                context.ensureActive()
                val source = if (children) DocumentsContract.buildDocumentUriUsingTree(uri, it.getString(0)) else uri
                val name = it.getString(1)
                check(name != null && safeComponent(name)) { "This selection contains an unsupported name." }
                metadata.reserve(256L + 2L * name.length + 4L * source.toString().length)
                add(LocalItem(source, name, it.getString(2) == Document.MIME_TYPE_DIR,
                    if (it.isNull(3)) null else it.getLong(3).takeIf { bytes -> bytes >= 0 }))
            }
            check(!it.extras.getBoolean(DocumentsContract.EXTRA_LOADING)) { "The folder is still loading. Try again shortly." }
        }
    }
}

internal suspend fun Context.packDocuments(uris: List<Uri>, folder: Boolean, staged: File): ArchiveCounts {
    check(uris.isNotEmpty() && uris.all { it.scheme == "content" })
    val seenDirectories = mutableSetOf<Uri>()
    return TarArchiveOutputStream(staged.outputStream().buffered(64 * 1024)).use { output ->
        val archive = UploadArchive(output, stagingBudget(staged.usableSpace), staged)
        suspend fun append(item: LocalItem, parent: String) {
            currentCoroutineContext().ensureActive()
            val path = parent + item.name
            if (item.directory) {
                check(seenDirectories.add(item.uri)) { "This folder contains a repeated directory." }
                archive.add(path)
                for (child in contentResolver.items(item.uri, true, archive.metadata)) append(child, "$path/")
            } else {
                val asset = contentResolver.openAssetFileDescriptor(item.uri, "r") ?: error("Android couldn’t read ${item.name}.")
                asset.use {
                    // Some providers omit COLUMN_SIZE even when the open document has a known length.
                    val length = item.size ?: asset.length.takeIf { it > 0 }
                    asset.createInputStream().use { input ->
                        if (length != null) archive.add(path, length, input)
                        else TemporaryDownloads.stage(cacheDir) { part ->
                            val size = part.outputStream().use { input.copyLimited(it, archive.remaining, part) }
                            check(size <= stagingBudget(staged.usableSpace)) { "Not enough temporary space for this upload." }
                            part.inputStream().use { archive.add(path, size, it) }
                        }
                    }
                }
            }
        }
        for (uri in uris) {
            val item = contentResolver.items(if (folder) treeRoot(uri) else uri, false, archive.metadata).single()
            check(item.directory == folder) { "Choose files or a folder." }
            append(item, "")
        }
        archive.counts
    }
}

internal suspend fun ContentResolver.saveDocuments(tree: Uri, staged: File, expected: Map<String, Boolean>): Int {
    val index = inspectDownload(staged, expected)
    val parents = mutableMapOf("" to treeRoot(tree))
    val created = mutableListOf<Uri>()
    val buffer = ByteArray(64 * 1024)
    try {
        RandomAccessFile(staged, "r").use { source ->
            for (entry in index.entries) {
                currentCoroutineContext().ensureActive()
                val name = entry.path.substringAfterLast('/')
                val parent = entry.path.substringBeforeLast('/', "")
                val mime = if (entry.directory) Document.MIME_TYPE_DIR else
                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                        ?: "application/octet-stream"
                // Always request a new document. Never open an existing child for replacement.
                val uri = DocumentsContract.createDocument(this, parents.getValue(parent), mime, name)
                    ?: error("Android couldn’t create $name.")
                if (parent.isEmpty()) created += uri
                if (entry.directory) parents[entry.path] = uri
                else {
                    source.seek(entry.offset)
                    val stream = openOutputStream(uri, "w") ?: error("Android couldn’t write $name.")
                    stream.use { output ->
                        var remaining = entry.size
                        while (remaining > 0) {
                            currentCoroutineContext().ensureActive()
                            val count = minOf(remaining, buffer.size.toLong()).toInt()
                            source.readFully(buffer, 0, count)
                            output.write(buffer, 0, count)
                            remaining -= count
                        }
                    }
                }
            }
        }
    } catch (error: Exception) {
        for (root in created) runCatching { DocumentsContract.deleteDocument(this, root) }
        throw error
    }
    return index.skippedLinks
}
