package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class ServersTest {
    @Test fun onlyTheNegotiatedRevisionDeterminesWhetherPaneHostsCanBeIdentified() {
        for (revision in listOf(7L,31L,44L,45L,46L,47L,48L,57L)) {
            val info=RexServerInfo(apiRevision=57,negotiatedRevision=revision)
            assertEquals(revision !in 45L..47L,info.paneHostsKnown)
        }
    }

    @Test fun disabledProfilesKeepTheirPlaceButSuspendRememberedConnections() {
        val old = SavedServers.decode("""[{"id":"a","endpoint":"https://a"}]""", "").single()
        assertTrue(old.enabled)
        val disabled = ServerProfile.create("Studio", "ssh://me@studio", "b", enabled = false)
        val offline = ServerProfile.create("Offline", "https://c", "c")
        val servers = listOf(old, disabled, offline)
        val restored = SavedServers.decode(SavedServers.encode(servers), "")
        assertEquals(servers, restored)
        val remembered = setOf("a", "b")
        assertEquals(listOf(old), SavedServers.requested(restored, remembered))
        val enabled = restored.map { it.copy(enabled = true) }
        assertEquals(enabled.take(2), SavedServers.requested(enabled, remembered))
    }

    @Test fun windowsRexUsesTheShellsFilesystem() {
        val server=ServerProfile.create("Desktop","http://127.0.0.1")
        val windows=AppState(serverInfo=RexServerInfo(platform="windows_amd64"),directories=mapOf("pane" to "/home/anon"))
        fun source(path: String,state: AppState=windows)=FileDownloadTarget(server,"session","pane",path,state.usesWsl(server,"pane")).source
        assertEquals("""\\wsl.localhost\Debian\tmp\file-links.iHuuUUtg\example.txt""",source("/tmp/file-links.iHuuUUtg/example.txt"))
        assertEquals("""D:\some folder\test.png""",source("/mnt/d/some folder/test.png"))
        assertEquals("/C:/work/file.png",source("/C:/work/file.png"))
        assertEquals("/tmp/a.png",source("/tmp/a.png",AppState()))
        assertEquals("/tmp/a.png",source("/tmp/a.png",windows.copy(directories=mapOf("pane" to "C:\\work"))))
        assertEquals("""\\wsl.localhost\Ubuntu-24.04\home\user\file.pdf""",wslFilePath("/home/user/file.pdf","Ubuntu-24.04"))
        for(path in listOf("//other/hidden","/mnt/c/../x","/home/..\\x")) {
            assertThrows(IllegalArgumentException::class.java) {source(path)}
        }
        val profile=server.copy(wslDistribution="Ubuntu-24.04")
        assertEquals(profile,SavedServers.decode(SavedServers.encode(listOf(profile)),"").single())
        assertThrows(IllegalArgumentException::class.java) {wslFilePath("/tmp/a.txt","..")}
    }


    @Test fun sshURLsKeepUserAndOptionalSocketWithoutAllowingPasswords() {
        assertEquals("ssh://alice@host:2222/tmp/rex%20socket",ServerProfile.normalizeEndpoint("ssh://alice@HOST:2222/tmp/rex%20socket"))
        assertEquals("ssh://alice@host",ServerProfile.normalizeEndpoint("ssh://alice@host"))
        for(url in listOf("ssh://host","ssh://user:password@host","ssh://user@host?secret=x")) assertThrows(url,IllegalArgumentException::class.java) {ServerProfile.normalizeEndpoint(url)}
    }

    @Test fun serverURLsNormalizeWithoutDroppingPortsOrTransportChoice() {
        assertEquals("https://rex.example.ts.net",ServerProfile.normalizeEndpoint(" HTTPS://REX.EXAMPLE.TS.NET:443/ "))
        assertEquals("wss://host",ServerProfile.normalizeEndpoint("wss://host/"))
        assertEquals("http://[::1]:9000",ServerProfile.normalizeEndpoint("http://[::1]:9000/"))
    }
    @Test fun invalidOrCredentialBearingURLsCannotBecomeSavedProfiles() {
        for(url in listOf("host","unix:///tmp/rex.sock","https://user:pass@host","https://host/api/control","https://host/?secret=x","https://host/#x","http://HOST:9080/", "https://host:0", "https://host:65536")) {
            assertThrows(url,IllegalArgumentException::class.java) {ServerProfile.create("Test",url)}
        }
    }
    @Test fun migrationPreservesTheExistingServerAndAnExplicitEmptyListStaysEmpty() {
        assertEquals("https://legacy",SavedServers.decode(null,"https://legacy/").single().endpoint)
        assertEquals("legacy",SavedServers.decode(null,"https://legacy").single().id)
        assertTrue(SavedServers.decode("[]","https://legacy").isEmpty())
        assertEquals("https://legacy",SavedServers.decode("not json","https://legacy").single().endpoint)
    }
    @Test fun corruptEntriesDoNotDiscardOtherSavedHosts() {
        val decoded=SavedServers.decode("""[{"id":"a","label":"Mac","endpoint":"https://mac"},{"id":"bad","endpoint":"file:///x"},{"id":"b","label":"Linux","endpoint":"https://linux"}]""","https://legacy")
        assertEquals(listOf("a","b"),decoded.map {it.id})
    }
    @Test fun freshInstallsHaveNoPresetPersonalServer() {
        assertTrue(SavedServers.decode(null,"").isEmpty())
        assertTrue(SavedServers.decode("not json","").isEmpty())
        assertTrue(SavedServers.decode(null,"invalid").isEmpty())
    }

    @Test fun serverIconsPersistWithoutChangingIdentityOrEndpoint() {
        val profiles=ServerIcon.entries.mapIndexed {index,icon->ServerProfile.create("Host $index","https://host$index","id$index",icon)}
        assertEquals(profiles,SavedServers.decode(SavedServers.encode(profiles),"https://legacy"))
    }
    @Test fun oldAndUnknownIconValuesKeepTheServerAndDefaultToGlobe() {
        val json="""[{"id":"old","label":"Old","endpoint":"https://old"},{"id":"new","label":"New","endpoint":"https://new","icon":"future-icon"}]"""
        val decoded=SavedServers.decode(json,"")
        assertEquals(listOf("old","new"),decoded.map {it.id})
        assertTrue(decoded.all {it.icon==ServerIcon.GLOBE})
    }

    @Test fun preferredShellsAreSavedPerServerAndOldProfilesKeepWsl() {
        val profiles = WindowsShell.entries.mapIndexed { index, shell ->
            ServerProfile.create("Windows $index", "https://win$index", windowsShell = shell)
        }
        assertEquals(profiles, SavedServers.decode(SavedServers.encode(profiles), ""))
        val json = """[
            {"id":"old","label":"Old","endpoint":"https://old"},
            {"id":"new","label":"New","endpoint":"https://new","windowsShell":"future-shell"}
        ]"""
        assertEquals(listOf(WindowsShell.WSL, WindowsShell.WSL), SavedServers.decode(json, "").map { it.windowsShell })
    }

    @Test fun serverMetadataIsParsedFromLiveStateAndAbsentFieldsStayOptional() {
        val metadata = """{"version":"1.0.2","platform":"windows_amd64","apiRevision":57,"negotiatedRevision":37,"commit":"08104eed97bd","builtAt":"2026-12-07T23:10:15Z"}"""
        val info = AppState.parse("""{"serverInfo":$metadata}""").serverInfo
        assertEquals(RexServerInfo("1.0.2","windows_amd64",57L,"08104eed97bd","2026-12-07T23:10:15Z",37L), info)
        assertTrue(info.windows)
        assertEquals("Windows · x86-64", info.platformLabel)
        assertEquals("08104eed97 · 2026-12-07", info.buildLabel)
        val old = AppState.parse("""{"serverVersion":"0.1.0"}""").serverInfo
        assertEquals("0.1.0", old.version)
        assertNull(old.apiRevision)
        assertNull(old.negotiatedRevision)
        assertFalse(old.windows)
        assertFalse(RexServerInfo(platform = "darwin_arm64").windows)
    }
}
