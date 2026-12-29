package io.github.r1x1.concertina

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RemoteFilesTest {
    private val pane = RemotePane(ServerProfile("server", "Dev", "https://dev.example"), "session", "pane", false)

    @Test fun hostedBrowsersRouteByRecordAndCheckUploadConflictsByFilesystem() {
        val details = BlockDetails(host = "host:one", hostLabel = "Build", hostId = "fs")
        val remote = pane.copy(route = details.route, filesystem = details.hostId)
        assertEquals("host:one", remote.request().getString("route"))
        val files = RemoteBrowser(remote, RemoteListing("/work", emptyList()))
        val target = files.target(RemoteItem("log", false))
        assertEquals(remote.route, target.route)
        assertEquals("Dev · Build", target.location)
        fun upload(from: RemotePane) = FolderTransfer(from, true, "/dir", "/dir")
        val alias = remote.copy(route = RexHost("host:two", "Alias"))
        assertTrue(upload(remote).conflicts(upload(alias)))
        assertFalse(upload(remote).conflicts(upload(alias.copy(filesystem = "different"))))
    }

    @Test fun simultaneousFolderJobsProtectTheirOwnDestinations() {
        fun upload(dir: String) = FolderTransfer(pane, true, dir, dir)
        fun save(tree: String) = FolderTransfer(pane, false, "/", tree)
        val first = upload("/docs")
        assertTrue(first.conflicts(upload("/docs/")))
        assertTrue(first.conflicts(upload("/docs/a/")))
        assertTrue(first.conflicts(upload("/")))
        assertFalse(first.conflicts(upload("/docs2")))
        assertFalse(first.conflicts(save("/docs")))
        assertTrue(save("one").conflicts(save("one")))
        assertFalse(save("one").conflicts(save("two")))
    }

    @Test fun handlesDriveUncAndUnixRoots() {
        assertEquals(listOf("/", "/home", "/home/me"), remoteCrumbs("/home/me/").map { it.path })
        assertEquals(listOf("C:\\", "C:\\src"), remoteCrumbs("C:\\src").map { it.path })
        val root = "\\\\wsl.localhost\\Debian\\"
        assertEquals(listOf(root, root + "home", root + "home\\me"),
            remoteCrumbs(root + "home\\me").map { it.path })
        assertEquals("test.md", RemoteBrowser(pane, RemoteListing(root, emptyList())).target(RemoteItem("test.md", false)).name)
        assertEquals("/", RemoteListing("/", emptyList()).directory)
        assertEquals("C:\\", RemoteListing("C:\\", emptyList()).directory)
    }

    @Test fun sortsFoldersFirstAndFiltersHiddenAndInvalidNames() {
        val folder = RemoteListing.decode(JSONObject("""{"status":"ok","path":"/dir","entries":[
            {"name":"README","file":true},{"name":".git"},{"name":"src","symlink":true},
            {"name":"../outside"},{"name":"file","file":true},{"name":"src"},{"name":".."}]}"""), "")
        assertEquals(listOf("src", "file", "README"), folder.visible("", false).map { it.name })
        assertTrue(folder.visible("S", false).single().link)
        assertEquals(".git", folder.visible(".", false).single().name)
        assertEquals(4, folder.visible("", true).size)
        assertEquals("README", folder.visible("read", false).single().name)
    }

    @Test fun startsInOriginalPaneAndPinsAbsoluteDirectoryForTruncatedSearchAndBack() = runBlocking {
        val files = RemoteBrowser(pane.copy(wsl = true))
        files.load { encoded ->
            val request = JSONObject(encoded)
            assertEquals("session", request.getString("session"))
            assertEquals("pane", request.getString("block"))
            assertEquals("", request.getString("path"))
            assertEquals("\\\\wsl.localhost\\Debian\\", request.getString("wslRoot"))
            """{"status":"ok","path":"/repo","entries":null,"truncated":true}"""
        }
        files.filter("abc")
        files.load { encoded ->
            assertEquals("/repo", JSONObject(encoded).getString("path"))
            assertEquals("abc", JSONObject(encoded).getString("prefix"))
            """{"status":"ok","path":"/repo","entries":[{"name":"abc"}]}"""
        }
        val entry = files.listing!!.entries.single()
        assertEquals("/repo/abc", files.target(entry).source)
        files.toggle(entry)
        files.back { fail() }
        assertFalse(files.selecting)
        files.navigate(files.target(entry).source)
        files.load { """{"status":"denied","path":"/repo/abc"}""" }
        assertNotNull(files.listing?.failure)
        files.back { fail() }
        assertNull(files.listing)
        files.load { encoded ->
            assertEquals("/repo", JSONObject(encoded).getString("path"))
            assertEquals("", JSONObject(encoded).getString("prefix"))
            """{"status":"ok","path":"/repo","entries":null}"""
        }
        assertFalse(files.canGoBack)
    }

    @Test fun backRestoresTheParentImmediatelyAndIgnoresLateChildResults() = runBlocking {
        val parent = RemoteListing("/repo", listOf(RemoteItem("src", true)))
        val files = RemoteBrowser(pane, parent)
        val position = files.visit
        files.navigate("/repo/src")
        assertEquals("/repo/src", files.visit.path)
        assertEquals(1, files.direction)
        assertNull(files.listing)
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val child = launch {
            files.load {
                started.complete(Unit)
                runBlocking { finish.await() }
                """{"status":"ok","path":"/repo/src","entries":[{"name":"late"}]}"""
            }
        }
        started.await()
        files.back { fail() }
        finish.complete(Unit)
        assertSame(position, files.visit)
        assertSame(parent, files.listing)
        assertEquals(-1, files.direction)
        assertTrue(files.loading)
        child.join()
        assertSame(parent, files.listing)
        assertTrue(files.loading)
        files.load { """{"status":"ok","path":"/repo","entries":[{"name":"new"}]}""" }
        assertEquals("new", files.listing!!.entries.single().name)
        assertFalse(files.loading)
    }

    @Test fun refreshingKeepsContentAndDropsSelectionsThatDisappear() = runBlocking {
        val folder = RemoteListing("/repo", listOf(RemoteItem("src", true), RemoteItem("old", false)))
        val files = RemoteBrowser(pane, folder)
        folder.entries.forEach(files::toggle)
        files.refresh()
        assertSame(folder, files.listing)
        assertEquals(2, files.selected.size)
        files.load { """{"status":"ok","path":"/repo","entries":[{"name":"src"}]}""" }
        assertEquals(setOf(folder.entries.first()), files.selected)
        files.load { """{"status":"denied"}""" }
        assertFalse(files.selecting)
        assertTrue(files.selected.isEmpty())
    }

    @Test fun filterEnteredDuringRefreshIsAppliedIfTheFolderHasGrown() = runBlocking {
        val files = RemoteBrowser(pane, RemoteListing("/repo", listOf(RemoteItem("logs", true))))
        files.refresh()
        files.filter("lo")
        assertEquals("logs", files.visibleEntries.single().name)
        val revision = files.revision
        files.load { """{"status":"ok","path":"/repo","truncated":true,"entries":[{"name":"archive"}]}""" }
        assertTrue(files.loading)
        assertTrue(files.revision > revision)
        files.load {
            assertEquals("lo", JSONObject(it).getString("prefix"))
            """{"status":"ok","path":"/repo","entries":[{"name":"logs"}]}"""
        }
        assertEquals("logs", files.visibleEntries.single().name)
        assertFalse(files.loading)
    }

    @Test fun failedRemoteFilterCanBeCorrectedWithoutLosingThePath() = runBlocking {
        val files = RemoteBrowser(pane, RemoteListing("/repo", emptyList(), truncated = true))
        files.filter("ab")
        files.load { error("disconnected") }
        assertNotNull(files.listing!!.failure)
        assertEquals("/repo", files.visit.path)
        files.filter("abc")
        assertTrue(files.loading)
        files.load {
            assertEquals("abc", JSONObject(it).getString("prefix"))
            """{"status":"ok","path":"/repo","entries":[{"name":"abc"}]}"""
        }
        assertFalse(files.loading)
    }

    @Test fun unsupportedListingsCannotBeMistakenForEmptyFolders() {
        val result = RemoteListing.decode(JSONObject("""{"status":"unsupported"}"""), "")
        assertNotNull(result.failure)
        assertTrue(result.entries.isEmpty())
    }

    @Test fun ordersKeepFoldersFirstAndPutUndatedItemsLast() = runBlocking {
        val files = RemoteBrowser(pane)
        files.sortBy(FileSort.NEWEST)
        files.load { encoded ->
            assertTrue(JSONObject(encoded).getBoolean("modified"))
            """{"status":"ok","path":"/dir","entries":[{"name":"b.txt","file":true,"modified":20},
                {"name":"a.txt","file":true,"modified":10},{"name":"gone","file":true},
                {"name":"old"  ,"modified":1},{"name":"new","modified":30}]}"""
        }
        fun names() = files.visibleEntries.map { it.name }
        assertEquals(listOf("new", "old", "b.txt", "a.txt", "gone"), names())
        val revision = files.revision
        files.sortBy(FileSort.OLDEST)
        assertEquals(listOf("old", "new", "a.txt", "b.txt", "gone"), names())
        files.sortBy(FileSort.NAME_REVERSED)
        assertEquals(listOf("old", "new", "gone", "b.txt", "a.txt"), names())
        assertEquals("Dates already read are reused", revision, files.revision)
    }

    @Test fun choosingADateOrderReadsDatesAndFallsBackToNames() = runBlocking {
        val entries = listOf(RemoteItem("a", false), RemoteItem("b", false))
        val files = RemoteBrowser(pane, RemoteListing("/dir", entries))
        files.toggle(entries.last())
        files.sortBy(FileSort.NEWEST)
        assertTrue(files.loading)
        files.load { """{"status":"ok","path":"/dir","entries":[{"name":"a","file":true,"modified":1},{"name":"b","file":true,"modified":2}]}""" }
        assertEquals("A date keeps the selection", listOf("b"), files.selected.map { it.name })
        files.refresh()
        files.load { """{"status":"ok","path":"/dir","undated":true,"entries":[{"name":"b","file":true},{"name":"a","file":true}]}""" }
        assertTrue(files.listing!!.undated)
        assertEquals(listOf("a", "b"), files.visibleEntries.map { it.name })
    }

    @Test fun favoritesStayOnTheirServerAndHost() {
        val settings = RemoteFilesSettings()
        val other = pane.copy(server = ServerProfile("other", "Other", "https://other.example"))
        val hosted = pane.copy(route = RexHost("host:one", "Build"))
        val files = RemoteBrowser(pane, RemoteListing("/repo", emptyList()), settings)
        files.toggleFavorite()
        assertEquals(listOf("/repo"), files.favorites)
        assertEquals(emptyList<String>(), settings.favorites(other))
        assertEquals(emptyList<String>(), settings.favorites(hosted))
        settings.toggleFavorite(hosted, "/build")
        files.navigate("/repo/src")
        files.toggleFavorite()
        assertEquals(listOf("/repo", "/repo/src"), files.favorites)
        files.toggleFavorite()
        assertEquals(listOf("/repo"), files.favorites)
        files.navigate("~")
        files.toggleFavorite()
        assertEquals("An unresolved folder cannot be saved", listOf("/repo"), files.favorites)
        settings.forget(pane.server.id)
        assertTrue(files.favorites.isEmpty() && settings.favorites(hosted).isEmpty())
    }

    @Test fun damagedFavoritesAreIgnored() {
        assertEquals(mapOf("" to listOf("/a", "C:\\src")), decodeFavorites("""{"":["/a","relative","C:\\src"]}"""))
        assertTrue(decodeFavorites("nope").isEmpty())
        assertTrue(decodeFavorites(null).isEmpty())
    }

    @Test fun galleryHoldsPicturesAndVideosInTheOrderShown() {
        val entries = listOf(RemoteItem("folder.png", true), RemoteItem("a.JPG", false, modified = 1),
            RemoteItem("b.txt", false, modified = 5), RemoteItem("c.mp4", false, modified = 3),
            RemoteItem("d.svg", false, modified = 4), RemoteItem("e.webp", false, modified = 2))
        val files = RemoteBrowser(pane, RemoteListing("/dir", entries))
        files.sortBy(FileSort.NEWEST)
        assertEquals(listOf("/dir/c.mp4", "/dir/e.webp", "/dir/a.JPG"), files.gallery(entries[1]).map { it.path })
        assertTrue(files.gallery(entries[2]).isEmpty())
    }
}
