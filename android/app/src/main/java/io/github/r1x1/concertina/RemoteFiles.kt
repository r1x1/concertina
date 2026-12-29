package io.github.r1x1.concertina

import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.*
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** [modified] is in Unix seconds and known only for listings requested with dates. */
internal data class RemoteItem(val name: String, val directory: Boolean, val link: Boolean = false, val modified: Long? = null)

private val byName = compareBy(String.CASE_INSENSITIVE_ORDER, RemoteItem::name)

/** Folders stay above files in every order. Items without a date go last. */
internal enum class FileSort(val label: String, val dated: Boolean, order: Comparator<RemoteItem>) {
    NAME("Name, A to Z", false, byName),
    NAME_REVERSED("Name, Z to A", false, byName.reversed()),
    NEWEST("Newest first", true, compareBy<RemoteItem, Long?>(nullsLast(reverseOrder())) { it.modified }.then(byName)),
    OLDEST("Oldest first", true, compareBy<RemoteItem, Long?>(nullsLast(naturalOrder())) { it.modified }.then(byName));

    val comparator: Comparator<RemoteItem> = compareByDescending<RemoteItem> { it.directory }.then(order)
}

/** The sort order applies everywhere. Favorites belong to a server and the host whose folders they name. */
internal class RemoteFilesSettings(private val preferences: SharedPreferences? = null) {
    var sort by mutableStateOf(FileSort.entries.find { it.name == preferences?.getString("file_sort", null) } ?: FileSort.NAME)
        private set
    private val favorites = mutableStateMapOf<String, Map<String, List<String>>>()

    fun changeSort(value: FileSort) {
        sort = value
        preferences?.edit { putString("file_sort", value.name) }
    }

    private fun key(server: String) = "file_favorites:$server"
    private fun hosts(server: String) = favorites[server] ?: decodeFavorites(preferences?.getString(key(server), null))

    fun favorites(pane: RemotePane): List<String> = hosts(pane.server.id)[pane.route.id].orEmpty()

    fun toggleFavorite(pane: RemotePane, path: String) {
        val current = favorites(pane)
        val hosts = hosts(pane.server.id) + (pane.route.id to if (path in current) current - path else current + path)
        favorites[pane.server.id] = hosts
        preferences?.edit {
            putString(key(pane.server.id), JSONObject(hosts.mapValues { JSONArray(it.value) }).toString())
        }
    }

    fun forget(server: String) {
        favorites.remove(server)
        preferences?.edit { remove(key(server)) }
    }
}

internal fun decodeFavorites(saved: String?): Map<String, List<String>> = try {
    val json = JSONObject(saved ?: "{}")
    json.keys().asSequence().associateWith { host ->
        val paths = json.getJSONArray(host)
        List(paths.length()) { paths.getString(it) }.filter { remoteCrumbs(it).isNotEmpty() }
    }
} catch (_: Exception) {
    emptyMap()
}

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
    val failure: String? = null, val undated: Boolean = false) {
    val crumbs = remoteCrumbs(path)
    val directory = if (crumbs.isEmpty()) "" else {
        val separator = crumbs.first().path.last()
        if (path.endsWith(separator)) path else path + separator
    }

    val dated = entries.any { it.modified != null }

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
                RemoteItem(item.getString("name"), !item.optBoolean("file"), item.optBoolean("symlink"),
                    if (item.has("modified")) item.getLong("modified") else null)
            }.filter { safeComponent(it.name) }.distinctBy { it.name }.sortedWith(FileSort.NAME.comparator)
            return RemoteListing(path, entries, json.optBoolean("truncated"), undated = json.optBoolean("undated"))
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
internal class RemoteBrowser(
    val pane: RemotePane, initial: RemoteListing? = null, private val settings: RemoteFilesSettings = RemoteFilesSettings(),
) {
    var listing by mutableStateOf(initial)
        private set
    var prefix by mutableStateOf("")
        private set
    var hidden by mutableStateOf(false)
    val sort get() = settings.sort
    val visibleEntries by derivedStateOf {
        val entries = listing?.visible(prefix, hidden).orEmpty()
        if (sort == FileSort.NAME) entries else entries.sortedWith(sort.comparator)
    }
    val favorites get() = settings.favorites(pane)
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

    fun sortBy(value: FileSort) {
        if (value == sort) return
        settings.changeSort(value)
        if (value.dated && listing?.dated != true) refresh()
    }

    // The terminal folder and ~ have no absolute path until Rex answers.
    val canFavorite get() = visit.path.isNotEmpty() && visit.path != "~"

    fun toggleFavorite() {
        if (canFavorite) settings.toggleFavorite(pane, visit.path)
    }

    fun refresh() {
        loading = true
        revision++
    }

    suspend fun load(fetch: (String) -> String = NativeBridge::listDirectory) {
        val path = visit.path
        val filter = if (remoteFilter) prefix else ""
        val version = revision
        val dated = sort.dated
        if (filter.isNotEmpty()) delay(220)
        val result = withContext(Dispatchers.IO) {
            try {
                val request = pane.request().put("path", path).put("prefix", filter)
                    .put("modified", dated)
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
            // A new date does not make it a different item.
            val kept = selected.mapTo(mutableSetOf()) { it.name to it.directory }
            selected = result.entries.filterTo(mutableSetOf()) { (it.name to it.directory) in kept }
            if (selected.isEmpty()) clearSelection()
        }
        // A refresh can discover a newly truncated folder while the user is filtering locally.
        if (result.truncated && filter != prefix) refresh() else loading = false
    }

    fun target(item: RemoteItem): FileDownloadTarget {
        val path = checkNotNull(listing).directory + item.name
        return FileDownloadTarget(pane.server, pane.session, pane.block, path, route = pane.route)
    }

    /** Pictures and videos to swipe between from [item], in the order on screen. */
    fun gallery(item: RemoteItem): List<FileDownloadTarget> =
        if (!isGalleryFile(item.name)) emptyList()
        else visibleEntries.filter { !it.directory && isGalleryFile(it.name) }.map(::target)
}
