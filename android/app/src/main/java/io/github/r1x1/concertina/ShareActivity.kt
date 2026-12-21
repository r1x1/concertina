package io.github.r1x1.concertina

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.IntentCompat

/**
 * Android starts a share target inside the task of the app that shares. Hand the content to the running
 * Concertina instead of opening a second copy with its own connections.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val open = Intent(intent).setClass(this, MainActivity::class.java)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        try {
            // Access to shared files ends with this activity unless it is passed on.
            startActivity(Intent(open).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: SecurityException) {
            // The sender never granted access. Any text still arrives, and an unreadable file reports its own error.
            startActivity(Intent(open).apply { clipData = null })
        }
        finish()
    }
}

internal data class SharedItems(val text: String, val files: List<DraftFile>) {
    val title: String get() = when {
        files.size > 1 -> "${files.size} files"
        files.size == 1 -> files.single().name
        else -> text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(120).orEmpty()
    }
}

internal fun Intent.isShare() = action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE

internal fun Intent.sharedText(): String = getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty().trim().take(MaxSharedText)

/** Another app must not be able to name Concertina's own private files. */
internal fun Intent.sharedFiles(packageName: String): List<Uri> {
    val named = if (action == Intent.ACTION_SEND_MULTIPLE)
        IntentCompat.getParcelableArrayListExtra(this, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
    else listOfNotNull(IntentCompat.getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java))
    return named.filter { acceptsSharedFile(it.scheme, it.authority, packageName) }.distinct().take(MaxSharedFiles)
}

internal fun acceptsSharedFile(scheme: String?, authority: String?, packageName: String): Boolean {
    val provider = authority?.substringAfterLast('@').orEmpty()
    return scheme == "content" && provider.isNotEmpty() && provider != packageName && !provider.startsWith("$packageName.")
}

private const val MaxSharedText = 50_000
private const val MaxSharedFiles = 20
