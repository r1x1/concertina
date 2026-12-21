package io.github.r1x1.concertina

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

internal fun ComposeContentTestRule.withRequestClient(argument: String, test: (RexModel) -> Unit) {
    val args = InstrumentationRegistry.getArguments()
    assumeTrue("Requires a disposable Rex fixture",args.containsKey(argument))
    val server = ServerProfile.create("Studio",args.getString(argument)!!,"fixture")
    val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
    val preferenceName = "requests-test-${System.nanoTime()}"
    val prefs = app.getSharedPreferences(preferenceName,0)
    prefs.edit().putString("servers",SavedServers.encode(listOf(server))).putString("active_server",server.id)
        .putStringSet("connected_servers",setOf(server.id)).commit()
    val store = ViewModelStore()
    val model = runOnIdle { RexModel(app,preferenceName).also { store.put("test",it) } }
    try {
        test(model)
    } finally {
        runOnIdle { store.clear(); app.deleteSharedPreferences(preferenceName) }
    }
}

class PromptDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun cancellingRequiresConfirmationAndPickingReturnsAnId() {
        val call = requireNotNull(ClientRequest.parse(JSONObject("""{"kind":"prompt","callId":"1",
            "prompt":{"kind":"pick","title":"Select branch","items":[{"id":"dev","title":"Development"}]}}""")))
        val draft = PromptDraft(call.content as RexPrompt)
        var answer: JSONObject? = null
        ui.setContent {
            ConcertinaTheme(false,SystemTheme.Light) {
                Surface { PromptContent(draft,false,"") { answer = it } }
            }
        }
        ui.onNodeWithText("Cancel prompt").performClick()
        ui.onNodeWithText("Keep open").performClick()
        ui.runOnIdle { assertNull(answer) }
        ui.onNodeWithText("Development").performClick()
        ui.runOnIdle { assertEquals("dev",answer?.getJSONArray("ids")?.getString(0)) }
        ui.onNodeWithText("Cancel prompt").performClick()
        ui.onNodeWithText("Cancel for everyone").performClick()
        ui.runOnIdle { assertTrue(answer?.optBoolean("cancelled") == true) }
    }

    @Test fun answerLiveActionAcrossNoticeAndActivity() = ui.withRequestClient("prompt_server") { model ->
        ui.setContent {
            ConcertinaTheme(false,SystemTheme.Light) {
                FloatingNoticeLayer {
                    if (model.activityOpen) Column {
                        ActivityList(model.activitySources,"",{},inbox = model.requests) { _,_ -> }
                    }
                    ClientRequestUi(model) { action,_ -> action() }
                }
            }
        }
        fun waitFor(title: String) = ui.waitUntil(90_000) {
            model.requests.available.any { it.draft?.prompt?.title == title }
        }
        fun field() = ui.onNode(hasSetTextAction() and hasAnyAncestor(isDialog()))
        waitFor("New branch")
        ui.onNodeWithText("Review").performClick()
        field().performTextReplacement("  dev  ")
        ui.onNodeWithContentDescription("Keep prompt in Activity").performClick()
        ui.runOnIdle { model.showActivity(true) }
        ui.onNodeWithText("New branch").performClick()
        field().assertTextContains("  dev  ")
        ui.onNodeWithText("Create").performClick()
        waitFor("Select files")
        ui.onNodeWithText("Select files").performClick()
        field().performTextReplacement("b")
        ui.onNodeWithText("Alpha").assertDoesNotExist()
        ui.onNode(hasText("b") and isToggleable()).performClick()
        ui.onNodeWithText("Stage (2)").performClick()
        waitFor("What next?")
        ui.onNodeWithText("What next?").performClick()
        field().performTextReplacement(" custom ")
        ui.onNodeWithText("Use typed text").performClick()
        ui.waitUntil(30_000) { model.requests.entries.isEmpty() }
        ui.runOnIdle { assertNull(model.requests.selected) }
    }
}
