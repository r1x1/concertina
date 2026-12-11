package io.github.r1x1.concertina

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class ServerEditorCompactTest {
    @get:Rule val ui=createComposeRule()
    @Test fun interruptedServerEntryRestoresTheDraft() {
        val restoration=StateRestorationTester(ui)
        restoration.setContent {ServerEditor(null,{}) {null}}
        ui.onNodeWithText("Name (optional)").performTextInput("Work")
        ui.onNodeWithText("Server URL").performTextInput("ssh://user@")
        restoration.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("Work").assertIsDisplayed()
        ui.onNodeWithText("ssh://user@").assertIsDisplayed()
    }

    @Test fun addingAServerUsesTheHostWhenTheNameIsBlank() {
        var saved by mutableStateOf<Pair<String,String>?>(null)
        ui.setContent {ServerEditor(null,{}) {saved=it.label to it.endpoint;null}}
        ui.onNodeWithText("Name (optional)").assertIsDisplayed()
        ui.onNodeWithText("Server URL").performTextInput("https://studio.example")
        ui.onNodeWithText("Save & connect").performClick()
        ui.waitUntil(5_000) {saved==("studio" to "https://studio.example")}
    }

    @Test fun editingAServerShowsConnectionNetworkAboveServerUrl() {
        val server=ServerProfile.create("Studio","https://studio.example")
        ui.setContent {ServerEditor(server,{},status=ServerStatus("connected")) {null}}
        val network=ui.onNodeWithText("Connection network").getUnclippedBoundsInRoot()
        val url=ui.onNodeWithText("Server URL").getUnclippedBoundsInRoot()
        assertTrue(network.bottom<=url.top)
    }

    @Test fun disconnectRequiresConfirmationAndKeepsTheDraft() {
        val server=ServerProfile.create("Shipyard","https://shipyard.example")
        var connected by mutableStateOf(true)
        ui.setContent {
            ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
                ServerEditor(server,{},status=if(connected) ServerStatus("connected") else ServerStatus(),
                    onDisconnect=if(connected) ({connected=false}) else null,onRemove={}) {null}
            }
        }
        ui.onNodeWithText("Name").performTextReplacement("Unsaved")
        val disconnect=ui.onNodeWithText("Disconnect server")
        disconnect.performScrollTo().performClick()
        ui.onNodeWithText("Disconnect server?").assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle {assertTrue(connected)}
        disconnect.performScrollTo().performClick()
        ui.onNodeWithText("Disconnect").performClick()
        ui.runOnIdle {assertFalse(connected)}
        disconnect.assertDoesNotExist()
        ui.onNodeWithText("Unsaved").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Edit server").assertIsDisplayed()
    }

    @Test fun equivalentUrlAndEditsWithoutAtRiskItemsSaveDirectly() {
        val server=ServerProfile.create("Studio","https://studio.example")
        var impact by mutableStateOf(ServerUrlChangeImpact(removesForwards=true))
        var savedEndpoint by mutableStateOf("")
        ui.setContent {
            ServerEditor(server,{},urlChangeImpact={impact}) {savedEndpoint=it.endpoint;null}
        }
        val url=ui.onNodeWithText("Server URL")
        val save=ui.onNodeWithText("Save")
        url.performTextReplacement("HTTPS://STUDIO.EXAMPLE:443/")
        save.performClick()
        ui.waitUntil(5_000) {savedEndpoint==server.endpoint}
        ui.onNodeWithText("Change server URL?").assertDoesNotExist()

        ui.runOnIdle {impact=ServerUrlChangeImpact()}
        url.performTextReplacement("https://studio-new.example")
        ui.onNodeWithText("Changing the URL resets this server's expanded sections in Workspace.").assertIsDisplayed()
        save.performClick()
        ui.waitUntil(5_000) {savedEndpoint=="https://studio-new.example"}
        ui.onNodeWithText("Change server URL?").assertDoesNotExist()
    }

    @Test fun changingUrlWithCurrentEffectsRequiresConfirmationAndKeepsTheDraftOnCancel() {
        val server=ServerProfile.create("Studio","https://studio.example")
        val newEndpoint="https://studio-new.example"
        var impact=ServerUrlChangeImpact()
        var saved by mutableStateOf<Pair<String,String>?>(null)
        ui.setContent {
            ServerEditor(server,{},urlChangeImpact={impact}) {saved=it.label to it.endpoint;null}
        }
        ui.onNodeWithText("Name").performTextReplacement("Draft name")
        ui.onNodeWithText("Server URL").performTextReplacement(newEndpoint)
        ui.runOnIdle {impact=ServerUrlChangeImpact(removesForwards=true,cancelsDownload=true)}
        val save=ui.onNodeWithText("Save")
        save.performClick()
        ui.onNodeWithText("Change server URL?").assertIsDisplayed()
        ui.onAllNodesWithText("Changing the URL removes saved port forwards and cancels the current download.")
            .onFirst().assertIsDisplayed()
        ui.runOnIdle {assertNull(saved)}
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Draft name").assertIsDisplayed()
        ui.onNodeWithText(newEndpoint).assertIsDisplayed()
        ui.runOnIdle {assertNull(saved)}

        ui.runOnIdle {impact=ServerUrlChangeImpact(cancelsUpload=true)}
        save.performClick()
        ui.onNodeWithText("Change server URL?").assertIsDisplayed()
        ui.onAllNodesWithText("Changing the URL cancels the current upload.").onFirst().assertIsDisplayed()
        ui.onNodeWithText("Change URL").performClick()
        ui.waitUntil(5_000) {saved==("Draft name" to newEndpoint)}
        ui.onNodeWithText("Change server URL?").assertDoesNotExist()
    }

    @Test fun connectedWindowsDetailsAndShellChoiceAreShownAndSaved() {
        val server = ServerProfile.create("Workstation", "https://workstation.example")
        var saved by mutableStateOf<ServerProfile?>(null)
        ui.setContent {
            ServerEditor(server, {}, status = ServerStatus(
                phase = "connected",
                info = RexServerInfo("1.0.2", "windows_amd64", 37, "08104eed97bd", "2026-12-07T23:10:15Z"),
                identity = "Rex user",
            )) { saved = it; null }
        }
        ui.onNodeWithText("Windows · x86-64").assertIsDisplayed()
        ui.onNodeWithText("37").assertIsDisplayed()
        ui.onNodeWithText("08104eed97 · 2026-12-07").assertIsDisplayed()
        ui.onNodeWithText("Rex user").assertIsDisplayed()
        ui.onNodeWithText("Default shell").performScrollTo().performClick()
        ui.onNode(hasText("Windows PowerShell") and hasAnyAncestor(isPopup())).performClick()
        ui.onNodeWithText("Save").performClick()
        ui.waitUntil(5_000) { saved?.windowsShell == WindowsShell.WINDOWS_POWERSHELL }
        assertEquals(server.endpoint, saved?.endpoint)
    }

    @Test fun savedKeyActionsStayOnOneRowAndTheEditorFitsBothThemes() {
        val endpoint="ssh://compact-ui@127.0.0.1:2222"
        val pair=java.security.KeyPairGenerator.getInstance("RSA").apply {initialize(2048)}.generateKeyPair()
        val key="-----BEGIN PRIVATE KEY-----\n"+android.util.Base64.encodeToString(pair.private.encoded,android.util.Base64.NO_WRAP)+"\n-----END PRIVATE KEY-----\n"
        runBlocking {assertNull(NetworkSettings.importKey(endpoint,key,""))}
        var dark by mutableStateOf(false)
        try {
            ui.setContent {ConcertinaTheme(dark,ThemeCatalog.defaults[if(dark) 0 else 1]) {
                ServerEditor(ServerProfile.create("Shipyard 2",endpoint),{},onRemove={}) {null}
            }}
            for(value in listOf(false,true)) {
                ui.runOnIdle {dark=value}
                ui.onNodeWithText("Remove server").performScrollTo().assertIsDisplayed();ui.onNodeWithText("Save").assertIsDisplayed()
                val file=ui.onNodeWithText("Import new key").fetchSemanticsNode().boundsInRoot
                val paste=ui.onNodeWithText("Paste new key").fetchSemanticsNode().boundsInRoot
                assertEquals(file.center.y,paste.center.y,2f)
                assertTrue(file.left>=paste.right)
                ui.onNodeWithContentDescription("Choose server icon").performScrollTo().assertIsDisplayed()
                val instrumentation=InstrumentationRegistry.getInstrumentation();ui.waitForIdle();instrumentation.waitForIdleSync();Thread.sleep(300)
                File(instrumentation.targetContext.cacheDir,"server-editor-compact-${if(value) "dark" else "light"}.png").outputStream().use {
                    instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)
                }
            }
        } finally {runBlocking {NetworkSettings.removeKey(endpoint)}}
    }
}
