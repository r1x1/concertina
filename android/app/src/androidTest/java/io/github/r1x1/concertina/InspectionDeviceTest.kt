package io.github.r1x1.concertina

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class InspectionDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun filtersReportsWithoutInferringApproval() {
        val server = ServerProfile("server","Lab","https://example.test")
        val record = ActivityRecord("s","Work","w","Checks","p","Terminal","child","Waiting for input",
            "Allow a change?",ActivityState.BLOCKED,"permission",null,"",ProgramIdentity.Terminal)
        val source = ActivitySource(server,true,false,"",true,listOf(record))
        var inspected: ActivityRecord? = null
        ui.setContent {
            ConcertinaTheme(false,SystemTheme.Light) {
                Surface { Column(Modifier.fillMaxSize()) {
                    WorkspaceTabs(true,1) {}
                    ActivityList(listOf(source),"",{}) { selected,item ->
                        assertEquals(server,selected)
                        inspected = item
                    }
                } }
            }
        }
        ui.onNodeWithText("Failed").performClick()
        ui.onNodeWithText("Waiting for input").assertDoesNotExist()
        ui.onNodeWithText("Unread").performClick()
        ui.onNodeWithText("Some tasks may be missing.").assertExists()
        ui.onNodeWithText("Allow").assertDoesNotExist()
        ui.onNodeWithText("Waiting for input").performClick()
        ui.runOnIdle { assertEquals(record,inspected) }
    }

    // The supplied fixture has a desktop-owned terminal, a root and a child
    // task, and a marker in the terminal. This test takes control at the end.
    @Test fun notificationViewsOneVersionThenExplicitlyOpensTheSamePane() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Requires a disposable Rex fixture",args.containsKey("inspection_server"))
        val server = ServerProfile.create("Studio",args.getString("inspection_server")!!,"fixture")
        val session = requireNotNull(args.getString("inspection_session"))
        val block = requireNotNull(args.getString("inspection_block"))
        val owner = requireNotNull(args.getString("inspection_owner"))
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val preferenceName = "inspection-test-${System.nanoTime()}"
        val prefs = app.getSharedPreferences(preferenceName,0)
        prefs.edit().putString("servers",SavedServers.encode(listOf(server))).putString("active_server",server.id)
            .putStringSet("connected_servers",setOf(server.id)).commit()
        val store = ViewModelStore()
        val model = ui.runOnIdle { RexModel(app,preferenceName).also { store.put("test",it) } }
        try {
            ui.setContent { ConcertinaTheme(false,model.theme(false)) { ConcertinaApp(model) } }
            val client = model.activeClient
            ui.waitUntil(25_000) { client.state.value.activity.any { it.block == block && it.id == "worker" } }
            val item = ui.runOnIdle { client.state.value.activity.first { it.block == block && it.id == "worker" } }
            val destination = AlertDestination(server.id,server.endpoint,session,block,item.attentionKey,item.attentionVersion)
            ui.runOnIdle { model.openAlert(destination) }
            ui.waitUntil(25_000) { model.inspection?.snapshot != null || model.inspection?.failure?.isNotBlank() == true }
            ui.runOnIdle {
                val view = requireNotNull(model.inspection)
                val read = requireNotNull(view.snapshot) { view.failure }
                assertTrue(read.raw.contains("ACTIVITY_READY"))
                assertEquals(owner,read.owner)
                assertEquals(94,read.columns)
                assertEquals(29,read.rows)
                assertFalse(client.state.value.controlled)
                assertFalse(client.isActivitySeen(client.state.value.activity.first { it.block==block && it.id.isBlank() }))
            }
            // The capture can finish before the dialog receives window focus.
            ui.onNodeWithContentDescription("Find in output").assertIsDisplayed()
            ui.waitUntil(5_000) { client.isActivitySeen(item) }
            ui.onNodeWithContentDescription("Find in output").performClick()
            ui.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextInput("ACTIVITY_READY")
            ui.waitUntil(5_000) { ui.onAllNodesWithText("1 / 1").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithContentDescription("Close search").performClick()
            ui.onNodeWithContentDescription("Close output").performClick()
            ui.onNodeWithText("Review this").performClick()
            ui.waitUntil(15_000) { model.inspection?.snapshot != null }
            ui.runOnIdle { assertEquals(owner,model.inspection?.snapshot?.owner) }
            ui.onNodeWithText("Take control").performClick()
            ui.waitUntil(25_000) { model.inspection == null && client.state.value.controlled }
            ui.runOnIdle {
                assertEquals(session,client.state.value.selectedSession)
                assertEquals(block,client.state.value.selectedBlock)
            }
        } finally {
            ui.runOnIdle { store.clear(); app.deleteSharedPreferences(preferenceName) }
        }
    }
}
