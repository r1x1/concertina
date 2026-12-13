package io.github.r1x1.concertina

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RemoteFilesTest {
    private val pane = RemotePane(ServerProfile("server", "Dev", "https://dev.example"), "session", "pane", false)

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
        files.load { encoded ->
            assertEquals("/repo", JSONObject(encoded).getString("path"))
            assertEquals("", JSONObject(encoded).getString("prefix"))
            """{"status":"ok","path":"/repo","entries":null}"""
        }
        assertFalse(files.canGoBack)
    }

    @Test fun unsupportedListingsCannotBeMistakenForEmptyFolders() {
        val result = RemoteListing.decode(JSONObject("""{"status":"unsupported"}"""), "")
        assertNotNull(result.failure)
        assertTrue(result.entries.isEmpty())
    }
}
