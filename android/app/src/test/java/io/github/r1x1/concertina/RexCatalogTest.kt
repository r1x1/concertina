package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class RexCatalogTest {
    private val mixed = AppState.parse("""{
        "phase":"connected","connectionEpoch":6,"selectedSession":"s","selectedBlock":"one",
        "serverInfo":{"platform":"windows_amd64"},
        "catalog":{"hosts":[{"id":"host:one","label":"Linux"}],
          "generation":3,"canRestart":true,"plugins":[{"name":"test","creators":["logs"]}],
          "actions":[{"id":0,"creator":"logs","title":"Refresh","method":"reload"}],
          "flavors":[{"flavor":"logs.stream","title":"Logs","fields":[
            {"name":"limit","type":["integer","null"],"required":true},
            {"name":"mode","type":"string","enum":["quiet","all"]},
            {"name":"follow","type":"boolean"}]}]},
        "windows":[{"id":"w","blocks":[
          {"id":"one","details":{"host":"host:one","creator":"logs","terminal":true}},
          {"id":"two","details":{"creator":"logs","terminal":true}},
          {"id":"three","details":{"creator":"logs","host":"host:other","windows":true,"terminal":true}}]}]
    }""")

    @Test fun theFileBrowserNeverAddsALaunchChoiceOrForcesThePicker() {
        val browser = RexFlavor(FileBrowserFlavor, "File browser")
        val shell = RexFlavor(ShellFlavor, "Shell", listOf(RexOption("cwd", "string")))
        val catalog = RexCatalog(flavors = listOf(browser, shell))
        assertEquals(listOf(shell), catalog.choices)
        assertFalse(catalog.customizable)
        assertTrue(catalog.copy(hosts = mixed.catalog.hosts).customizable)
        val plugins = catalog.copy(flavors = catalog.flavors + mixed.catalog.flavors)
        assertTrue(plugins.customizable)
        assertEquals(listOf(ShellFlavor, "logs.stream"), plugins.choices.map { it.id })
    }

    @Test fun newTabShellPickerFollowsTheLaunchHost() {
        val server = ServerProfile.Empty.copy(windowsShell = WindowsShell.WSL_ADMIN)
        assertNull(mixed.newTabWindowsShell(server))
        val local = mixed.copy(selectedBlock = "two")
        assertEquals(WindowsShell.WSL_ADMIN, local.newTabWindowsShell(server))
        assertTrue(local.usesWsl(server, "two"))
        assertEquals(WindowsShell.WSL_ADMIN, mixed.copy(selectedBlock = "three").newTabWindowsShell(server))
        val legacy = mixed.copy(serverInfo = mixed.serverInfo.copy(negotiatedRevision = 46L))
        assertEquals(WindowsShell.WSL_ADMIN, legacy.newTabWindowsShell(server))
    }

    @Test fun newTabsUseTheDefaultShellRegardlessOfTheAvailablePaneTypes() {
        for (revision in listOf(44L, 45L, 46L, 47L, 48L, 57L)) {
            val state = mixed.copy(serverInfo = RexServerInfo(negotiatedRevision = revision))
            val launch = state.newTabLaunch()
            if (revision in 45L..47L) {
                assertEquals(ShellFlavor, launch?.flavor)
                assertEquals("", launch?.host)
                assertEquals(0, launch?.options?.length())
                assertEquals(state.connectionEpoch, launch?.connectionEpoch)
            } else {
                assertNull(launch)
            }
        }
    }

    @Test fun launchOptionsKeepTheirSchemaTypesAndRejectInvalidValues() {
        val flavor = mixed.catalog.flavors.single()
        assertTrue(mixed.catalog.customizable)
        assertEquals(ShellFlavor, mixed.catalog.choices.first().id)
        assertTrue(runCatching { flavor.options(emptyMap()) }.isFailure)
        assertTrue(runCatching { flavor.options(mapOf("limit" to "1", "mode" to "bad")) }.isFailure)
        val parsed = flavor.options(mapOf("limit" to "3", "mode" to "all", "follow" to "false"))
        assertEquals(3L, parsed.get("limit"))
        assertEquals(false, parsed.get("follow"))
        val launch = BlockLaunch(mixed.connectionEpoch, "host:one", flavor.id, parsed).json()
        assertEquals("host:one", launch.getString("host"))
        assertEquals(6L, launch.getLong("connectionEpoch"))
    }

    @Test fun serverPlatformAndPluginRestartAreScopedToThePaneHost() {
        val block = mixed.activeBlock!!.details
        assertEquals("Linux", block.hostName)
        assertEquals(listOf("Refresh"), mixed.catalog.forBlock(block).map { it.title })
        assertEquals(listOf("Refresh", "Restart test"), mixed.catalog.forBlock(block.copy(host = "")).map { it.title })
        assertFalse(mixed.paneWindows("one"))
        assertTrue(mixed.paneWindows("two"))
        assertTrue(mixed.paneWindows("three"))
        assertFalse(mixed.usesWsl(ServerProfile.Empty, "one"))
    }

    @Test fun pendingUpdatesBelongToTheSessionServersLocalPluginOnly() {
        val root = org.json.JSONObject("""{"plugins":[{"name":"Logger","creators":["logs"],"updatePending":true}]}""")
        val catalog = RexCatalog.parse(root)
        val block = org.json.JSONObject("""{"creator":"logs","terminal":true}""")
        val local = BlockDetails.parse(block, catalog)
        assertEquals("Logger · Update pending", local.plugin?.description)
        assertEquals("Update pending", local.status)
        assertTrue(catalog.forBlock(local).isEmpty())
        val other = BlockDetails.parse(block.put("host", "host:build"), catalog)
        assertNull(other.plugin)
        assertEquals("", other.status)
        val eligible = RexCatalog.parse(root.put("canRestart", true))
        assertTrue(eligible.forBlock(local).single().description.contains("new version"))
        assertTrue(eligible.forBlock(other).isEmpty())
        assertEquals("Restarting",local.copy(state="starting",reason="plugin_restarting").status)
    }

    @Test fun launchNeverFollowsADifferentSessionOrConnection() {
        val target = CreationTarget(CreationKind.SPLIT, ServerProfile.Empty, 6, "s", "one")
        assertTrue(target.valid(mixed))
        assertFalse(target.valid(mixed.copy(windows = emptyList())))
        assertFalse(target.valid(mixed.copy(connectionEpoch = 7)))
        assertFalse(target.valid(mixed.copy(selectedSession = "t")))
        assertFalse(target.copy(anchor = "gone").valid(mixed))
    }
}
