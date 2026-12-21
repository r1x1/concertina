package io.github.r1x1.concertina

import android.net.Uri
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class RemoteItem(val name: String, val directory: Boolean, val link: Boolean = false)
internal data class Crumb(val title: String, val path: String)

internal fun remoteCrumbs(path: String): List<Crumb> {
    require(path.length <= 32768 && path.count { it == '/' || it == '\\' } <= 512)
    val drive = path.length >= 3 && path[0].isLetter() && path[1] == ':' && path[2] in "/\\"
    val unc = path.startsWith("\\\\")
    val separator = if (drive) path[2] else if (unc) '\\' else '/'
    val root = when {
        unc -> {
            val parts = path.drop(2).split(separator)
            require(parts.size >= 2 && parts.take(2).all(::safeComponent))
            "\\\\${parts[0]}\\${parts[1]}\\"
        }
        drive -> path.take(3)
        path.startsWith('/') -> "/"
        else -> return emptyList()
    }
    return buildList {
        add(Crumb(root, root))
        var current = root
        for (name in path.drop(root.length).split(separator).filter { it.isNotEmpty() }) {
            require(name != ".." && name != ".")
            current += name
            add(Crumb(name, current))
            current += separator
        }
    }
}

internal data class RemoteListing(val path: String, val entries: List<RemoteItem>, val truncated: Boolean = false,
    val failure: String? = null) {
    val crumbs = remoteCrumbs(path)
    val directory = if (crumbs.isEmpty()) "" else {
        val separator = crumbs.first().path.last()
        if (path.endsWith(separator)) path else path + separator
    }

    fun visible(prefix: String, hidden: Boolean) = entries.filter {
        (hidden || prefix.startsWith('.') || !it.name.startsWith('.')) && it.name.startsWith(prefix, ignoreCase = true)
    }

    companion object {
        fun decode(json: JSONObject, requested: String): RemoteListing {
            val path = json.optString("path", requested)
            val failure = when (json.optString("status")) {
                "ok" -> null
                "denied" -> "Rex doesn’t have permission to read this folder."
                "not_dir", "missing" -> "This folder no longer exists."
                "unsupported" -> "Update Rex to browse files on this server."
                else -> "Couldn’t load this folder. Check the terminal and connection."
            }
            if (failure != null) return RemoteListing(path, emptyList(), failure = failure)
            require(remoteCrumbs(path).isNotEmpty())
            val array = json.optJSONArray("entries") ?: org.json.JSONArray()
            val entries = List(array.length()) { index ->
                val item = array.getJSONObject(index)
                RemoteItem(item.getString("name"), !item.optBoolean("file"), item.optBoolean("symlink"))
            }.filter { safeComponent(it.name) }.distinctBy { it.name }
                .sortedWith(compareByDescending<RemoteItem> { it.directory }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
            return RemoteListing(path, entries, json.optBoolean("truncated"))
        }
    }
}

internal data class PendingUpload(val directory: String, val uris: List<Uri>, val folder: Boolean)
internal data class PendingDownload(val directory: String, val items: Map<String, Boolean>)

// Keep a position per visit, without retaining the lazy layout or its composition.
internal class FolderVisit(val path: String) {
    var index = 0
    var offset = 0
}

// Keep picker results, navigation and preview returns bound to the pane that opened Files.
internal class RemoteBrowser(val pane: RemotePane, initial: RemoteListing? = null) {
    var listing by mutableStateOf(initial)
        private set
    var prefix by mutableStateOf("")
        private set
    var hidden by mutableStateOf(false)
    val visibleEntries by derivedStateOf { listing?.visible(prefix, hidden).orEmpty() }
    var selecting by mutableStateOf(false)
    var selected by mutableStateOf(setOf<RemoteItem>())
    var upload by mutableStateOf<PendingUpload?>(null)
    var download: PendingDownload? = null
    var uploadDirectory: String? = null
    private val history = mutableStateListOf<FolderVisit>()
    var visit by mutableStateOf(FolderVisit(initial?.path.orEmpty()))
        private set
    var direction by mutableIntStateOf(0)
        private set
    private var previousListing: RemoteListing? = null
    val canGoBack get() = history.isNotEmpty() || selecting || prefix.isNotEmpty()
    var revision by mutableIntStateOf(0)
        private set
    var loading by mutableStateOf(initial == null)
        private set
    private var remoteFilter = initial?.truncated == true

    fun clearSelection() {
        selecting = false
        selected = emptySet()
    }

    fun toggle(item: RemoteItem) {
        selected = if (item in selected) selected - item else selected + item
        selecting = selected.isNotEmpty()
    }

    fun filter(text: String) {
        prefix = text
        clearSelection()
        if (remoteFilter) refresh()
    }

    fun back(close: () -> Unit) {
        when {
            selecting -> clearSelection()
            prefix.isNotEmpty() -> filter("")
            history.isNotEmpty() -> {
                val previous = history.removeAt(history.lastIndex)
                open(previous, -1, previousListing)
                previousListing = null
            }
            else -> close()
        }
    }

    fun navigate(path: String) {
        if (path == visit.path) return refresh()
        if (visit.path.isNotEmpty()) {
            history.add(visit)
            // Give Back an immediate first frame. Never reuse a server-filtered subset as a full list.
            previousListing = listing?.takeIf { it.failure == null && !remoteFilter }
        }
        val step = when {
            path.isEmpty() || path == "~" -> 0
            listing?.crumbs?.any { it.path == path } == true -> -1
            else -> 1
        }
        open(FolderVisit(path), step, null)
    }

    private fun open(destination: FolderVisit, step: Int, snapshot: RemoteListing?) {
        clearSelection()
        visit = destination
        direction = step
        prefix = ""
        remoteFilter = false
        listing = snapshot
        refresh()
    }

    fun refresh() {
        loading = true
        revision++
    }

    suspend fun load(fetch: (String) -> String = NativeBridge::listDirectory) {
        val path = visit.path
        val filter = if (remoteFilter) prefix else ""
        val version = revision
        if (filter.isNotEmpty()) delay(220)
        val result = withContext(Dispatchers.IO) {
            try {
                val request = pane.request().put("path", path).put("prefix", filter)
                if (pane.wsl && path.isEmpty()) request.put("wslRoot", wslFilePath("/", pane.server.wslDistribution))
                RemoteListing.decode(JSONObject(fetch(request.toString())), path)
            } catch (_: Exception) {
                RemoteListing("", emptyList(), failure = "Couldn’t read this folder.")
            }
        }
        if (version != revision) return
        if (result.crumbs.isNotEmpty() && result.path != path) {
            clearSelection()
            visit = FolderVisit(result.path)
        }
        if (result.failure == null) remoteFilter = filter.isNotEmpty() || result.truncated
        listing = result
        if (selecting) {
            selected = selected.intersect(result.entries.toSet())
            if (selected.isEmpty()) clearSelection()
        }
        // A refresh can discover a newly truncated folder while the user is filtering locally.
        if (result.truncated && filter != prefix) refresh() else loading = false
    }

    fun target(item: RemoteItem): FileDownloadTarget {
        val path = checkNotNull(listing).directory + item.name
        return FileDownloadTarget(pane.server, pane.session, pane.block, path, route = pane.route)
    }
}
