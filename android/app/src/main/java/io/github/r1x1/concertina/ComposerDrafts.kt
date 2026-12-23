package io.github.r1x1.concertina

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

internal data class DraftKey(val server: String, val endpoint: String, val session: String, val block: String)
internal data class DraftFile(val uri: Uri, val name: String, val image: Boolean = false)

/** A prompt being written for one pane. It stays here until the terminal accepts it. */
internal class ComposerDraft {
    var open by mutableStateOf(false)
    var field by mutableStateOf(TextFieldValue())
    val files = mutableStateListOf<DraftFile>()
    var sending by mutableStateOf(false)
    /** Set when you open the text box, not when you return to a pane where it was left open. */
    var wantsFocus by mutableStateOf(false)
    var lastDeliveryId by mutableLongStateOf(0L)
        private set
    private var delivered = ""
    private var deliveredAt = 0L
    val isEmpty: Boolean get() = this.field.text.isBlank() && files.isEmpty()

    fun show() {
        open = true
        wantsFocus = true
    }

    fun append(text: String) {
        if (text.isEmpty()) return
        val before = field.text
        val joined = if (before.isBlank() || before.last().isWhitespace()) before + text else "$before\n$text"
        field = TextFieldValue(joined, TextRange(joined.length))
    }

    fun add(added: List<DraftFile>) {
        files += added.filter { file -> files.none { it.uri == file.uri } }
    }

    /** Losing focus can commit the last composing word after the editor has closed. */
    fun updateField(previousDeliveryId: Long, value: TextFieldValue) {
        if (previousDeliveryId == lastDeliveryId) field = value
    }

    fun delivered(id: Long, now: Long) {
        lastDeliveryId = id
        delivered = field.text
        deliveredAt = now
        field = TextFieldValue()
        open = false
        wantsFocus = false
    }

    /** The server can refuse a paste shortly after it was handed over. Put the text back. */
    fun restoreRejected(id: Long, now: Long) {
        if (id != lastDeliveryId) return
        if (delivered.isNotBlank() && field.text.isEmpty() && files.isEmpty() && now - deliveredAt in 0..RejectionWindow) {
            field = TextFieldValue(delivered, TextRange(delivered.length))
            open = true
        }
        delivered = ""
    }

    private companion object { const val RejectionWindow = 10_000L }
}

internal class ComposerDrafts {
    private val drafts = mutableStateMapOf<DraftKey, ComposerDraft>()

    fun find(key: DraftKey?): ComposerDraft? = key?.let(drafts::get)
    fun edit(key: DraftKey): ComposerDraft = drafts.getOrPut(key) { ComposerDraft() }
    fun forget(server: String) { drafts.keys.filter { it.server == server }.forEach(drafts::remove) }

    /** Text only. Android revokes access to picked files when the process ends. */
    fun encode(): String {
        var budget = MaxSavedText
        return JSONArray().apply {
            for ((key, draft) in drafts) {
                val text = draft.field.text
                if (text.isBlank() || text.length > budget) continue
                budget -= text.length
                put(JSONObject().put("server", key.server).put("endpoint", key.endpoint).put("session", key.session)
                    .put("block", key.block).put("text", text).put("open", draft.open))
            }
        }.toString()
    }

    fun restore(saved: String) {
        val items = runCatching { JSONArray(saved) }.getOrNull() ?: return
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val key = DraftKey(item.optString("server"), item.optString("endpoint"), item.optString("session"), item.optString("block"))
            // A configuration change keeps the live draft, which may be newer.
            if (key in drafts) continue
            val text = item.optString("text")
            drafts[key] = ComposerDraft().apply { field = TextFieldValue(text, TextRange(text.length)); open = item.optBoolean("open") }
        }
    }

    private companion object { const val MaxSavedText = 60_000 }
}

/** Unsent text survives Android ending the process in the background, without being written to preferences. */
@Composable internal fun SaveComposerDrafts(drafts: ComposerDrafts) {
    val registry = LocalSaveableStateRegistry.current ?: return
    DisposableEffect(registry, drafts) {
        (registry.consumeRestored(DraftsKey) as? String)?.let(drafts::restore)
        val entry = registry.registerProvider(DraftsKey) { drafts.encode() }
        onDispose { entry.unregister() }
    }
}

private const val DraftsKey = "composer-drafts"

internal fun draftFile(context: Context, uri: Uri): DraftFile {
    val name = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()
    val image = runCatching { context.contentResolver.getType(uri) }.getOrNull()?.startsWith("image/") == true
    return DraftFile(uri, name?.takeIf { it.isNotBlank() } ?: "File", image)
}

/** A small copy that covers a square of [side] pixels, or null when Android can't decode the image. */
internal fun draftThumbnail(context: Context, uri: Uri, side: Int): Bitmap? = runCatching {
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
        val scale = side.toFloat() / minOf(info.size.width, info.size.height)
        if (scale < 1f) decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1),
            (info.size.height * scale).roundToInt().coerceAtLeast(1))
    }
}.getOrNull()
