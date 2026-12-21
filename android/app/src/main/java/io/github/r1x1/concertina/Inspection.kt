package io.github.r1x1.concertina

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal enum class CaptureScope(val wire: String, val title: String, val area: Boolean = false) {
    RECENT("recent", "Recent output"),
    ALL("all", "Screen and scrollback"),
    SCREEN("screen", "Live screen", true),
    CURSOR("cursor", "Through the cursor", true),
    HISTORY("history", "Scrollback rows", true),
    RECTANGLE("rectangle", "Screen rectangle", true),
}

internal enum class CaptureFormat(val wire: String, val title: String) {
    TEXT("text", "Plain text"), HTML("html", "HTML source"), VT("vt", "VT escape sequences"),
}

internal data class CaptureOptions(
    val scope: CaptureScope = CaptureScope.RECENT,
    val format: CaptureFormat = CaptureFormat.TEXT,
    val firstRow: Int = 1, val lastRow: Int = 1,
    val firstColumn: Int = 1, val lastColumn: Int = 1,
) {
    fun valid(rows: Int, columns: Int): Boolean = when (scope) {
        CaptureScope.RECTANGLE -> firstRow in 1..lastRow && lastRow <= rows &&
            firstColumn in 1..lastColumn && lastColumn <= columns
        CaptureScope.HISTORY -> firstRow in 1..lastRow
        else -> true
    }

    fun request(server: ServerProfile, session: String, block: String): JSONObject =
        JSONObject().put("endpoint", server.endpoint).put("session", session).put("block", block)
            .put("scope", scope.wire).put("format", format.wire)
            .put("firstRow", firstRow).put("lastRow", lastRow)
            .put("firstColumn", firstColumn).put("lastColumn", lastColumn)
}

// Keep the export bytes separate from the inert preview. Neither VT nor HTML
// goes to a renderer capable of executing control sequences or loading URLs.
internal class OutputSnapshot(
    val session: String, val window: String, val block: String, val context: String,
    val route: RexHost, val owner: String, val ownerLabel: String,
    val rows: Int, val columns: Int, val areas: Boolean, val options: CaptureOptions,
    val raw: String, val text: FilePreview.Text,
) {
    val partial get() = text.truncated
    fun export(selection: LineSelection?): String {
        if (selection == null) return raw
        return raw.substring(text.index.characters(text.source, selection.lines))
    }

    companion object {
        fun decode(value: JSONObject, expected: String, options: CaptureOptions): OutputSnapshot {
            fun label(key: String) = if (value.isNull(key)) "" else value.optString(key).rexLabel()
            val id = value.getString("block")
            require(value.getString("status") == "ok" && id == expected && id.isNotBlank())
            val session = value.getString("session")
            val window = value.getString("window")
            require(session.isNotBlank() && window.isNotBlank())
            val areas = value.optBoolean("areas")
            require(!options.scope.area || areas)
            val raw = value.getString("content")
            val display = buildString(raw.length) {
                for (ch in raw) append(when {
                    ch == '\n' || ch == '\r' || ch == '\t' -> ch
                    ch == '\u001b' -> '␛'
                    ch.isISOControl() || ch in '\u202a'..'\u202e' || ch in '\u2066'..'\u2069' -> '�'
                    else -> ch
                })
            }
            val text = indexedText(display, truncated = value.optBoolean("partial"))
            val path = listOf(label("sessionLabel").ifBlank { session }, label("windowLabel"),
                label("blockLabel")).filter { it.isNotBlank() }.joinToString(" / ")
            return OutputSnapshot(session,window,id,path,RexHost(label("host"),label("hostLabel")),
                label("owner"),label("ownerLabel"),value.optInt("rows"),value.optInt("columns"),areas,
                options,raw.take(text.source.length),text)
        }
    }
}

internal fun inspectionError(status: String): String = when (status) {
    "gone" -> "This pane has closed or moved out of the workspace."
    "unsupported" -> "This pane can’t provide output right now."
    "noArea" -> "This terminal can’t capture a region. Choose recent output or the full transcript."
    "range" -> "Those rows or columns are unavailable. Check the range and try again."
    "tooLarge" -> "This capture exceeds 1 MiB. Choose plain text or a smaller area."
    else -> "Couldn’t refresh this pane. Check the server connection."
}

/** Session-local UI state. Hold a snapshot only while its read-only view is open. */
internal class PaneInspection(
    val server: ServerProfile, val session: String, val block: String,
    val report: ActivityRecord? = null, val alert: AlertDestination? = null,
    initial: OutputSnapshot? = null,
) {
    var snapshot by mutableStateOf(initial)
        private set
    var options by mutableStateOf(CaptureOptions())
        private set
    var refreshId by mutableIntStateOf(0)
        private set
    var loading by mutableStateOf(initial == null)
        private set
    var watching by mutableStateOf(false)
        private set
    var failure by mutableStateOf("")
    var takingControl by mutableStateOf(false)
    var controlError by mutableStateOf("")
    var acknowledged = false
    var navigation: NavigationRequest? = null

    fun refresh(next: CaptureOptions = options) {
        options = next
        failure = ""
        loading = true
        refreshId++
    }

    fun watch(start: Boolean) {
        if (watching == start) return
        watching = start
        if (start) refresh() else {
            // Invalidate any in-flight result before selection or export.
            refreshId++
            loading = false
        }
    }

    suspend fun read(
        fetch: (String) -> String = NativeBridge::inspectPane,
    ) {
        val token = refreshId
        val requested = options
        do {
            val request = requested.request(server, snapshot?.session ?: session, block).toString()
            val result = try {
                withContext(Dispatchers.IO) {
                    val response = JSONObject(fetch(request))
                    val status = response.optString("status")
                    if (status == "ok") OutputSnapshot.decode(response, block, requested) to ""
                    else null to inspectionError(status)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null to inspectionError("unavailable")
            }
            if (token != refreshId) return
            loading = false
            failure = result.second
            val output = result.first
            if (output == null) {
                watching = false
                return
            }
            snapshot = output
            if (!watching) return
            delay(4_000)
        } while (watching && token == refreshId)
    }
}
