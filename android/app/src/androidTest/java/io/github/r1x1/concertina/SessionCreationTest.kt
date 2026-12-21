package io.github.r1x1.concertina

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionCreationTest {
    @get:Rule val ui=createComposeRule()
    @Test fun creationKeepsTheNameWhenRejectedAndAcceptsAnAutomaticName() {
        val visible=mutableStateOf(true);val enabled=mutableStateOf(true)
        var accepted=false;val names=mutableListOf<String>();var dismissed=0
        ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
            if(visible.value) NewSessionDialog("Test Mac",enabled.value,{name->names+=name;accepted}) {dismissed++;visible.value=false}
        }}
        ui.onNodeWithText("On Test Mac").assertIsDisplayed()
        ui.onNode(hasSetTextAction()).performTextInput("  New project  ")
        ui.onNodeWithText("Create").performClick()
        ui.onNode(hasSetTextAction()).assertTextContains("  New project  ")
        ui.runOnIdle {assertEquals(listOf("New project"),names);assertEquals(0,dismissed);enabled.value=false}
        ui.onNodeWithText("Couldn’t create the session. Reconnect and try again.").assertIsDisplayed()
        ui.onNodeWithText("Create").assertIsNotEnabled()
        ui.runOnIdle {enabled.value=true;accepted=true}
        ui.onNode(hasSetTextAction()).performTextClearance()
        ui.onNodeWithText("Create").performClick()
        ui.runOnIdle {assertEquals(listOf("New project",""),names);assertEquals(1,dismissed)}
        ui.onNodeWithText("New session").assertDoesNotExist()
    }
    @Test fun aPluginSplitOmitsTheBrowserAndClearsTheDirectoryWhenHostsChange() {
        val server = ServerProfile("one", "Studio", "https://studio.test")
        val target = CreationTarget(CreationKind.SPLIT, server, 7, "session", "pane", "host:one")
        val options = listOf(RexOption("working_dir", "string"))
        val catalog = RexCatalog(hosts = listOf(RexHost("host:one", "Build"), RexHost("host:two", "Lab")),
            flavors = listOf(RexFlavor(FileBrowserFlavor, "File browser", options),
                RexFlavor("logs.stream", "Logs", options)))
        val block = BlockItem("pane", "Task", BlockDetails(host = "host:one"))
        val state = mutableStateOf(AppState(phase = "connected", connectionEpoch = 7, catalog = catalog,
            selectedSession = "session", windows = listOf(WindowItem("window", "Tab", listOf(block)))))
        val launches = mutableListOf<BlockLaunch>()
        ui.setContent {
            ConcertinaTheme(false, ThemeCatalog.defaults[1]) {
                BlockLaunchDialog(target, state.value, { _, launch -> launches.add(launch) }) {}
            }
        }
        ui.onNodeWithText("Build").assertIsDisplayed()
        ui.onNodeWithText("Shell").performClick()
        ui.onNodeWithText("File browser").assertDoesNotExist()
        ui.onNodeWithText("Logs").performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement("/build")
        ui.onNodeWithText("Build").performClick()
        ui.onNodeWithText("Lab").performClick()
        ui.onNodeWithText("/build").assertDoesNotExist()
        ui.onNode(hasSetTextAction()).performTextReplacement("/lab")
        ui.runOnIdle { state.value = state.value.copy(catalog = catalog.copy(hosts = catalog.hosts.take(1))) }
        ui.onNodeWithText("Create").assertIsNotEnabled()
        ui.runOnIdle { state.value = state.value.copy(catalog = catalog) }
        ui.onNodeWithText("Create").performClick()
        ui.runOnIdle {
            val launch = launches.single()
            assertEquals("host:two", launch.host)
            assertEquals(7L, launch.connectionEpoch)
            assertEquals("logs.stream", launch.flavor)
            assertEquals("/lab", launch.options.getString("working_dir"))
        }
    }

    @Test fun creationRejectsInvalidOptionalNamesBeforeCallingTheServer() {
        var calls=0
        ui.setContent {ConcertinaTheme(true,ThemeCatalog.defaults[0]) {
            NewSessionDialog("Ubuntu",true,{calls++;true},{})
        }}
        ui.onNode(hasSetTextAction()).performTextReplacement("x".repeat(129))
        ui.onNodeWithText("Use at most 128 characters").assertIsDisplayed()
        ui.onNodeWithText("Create").assertIsNotEnabled()
        ui.runOnIdle {assertEquals(0,calls)}
    }
}
