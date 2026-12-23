package io.github.r1x1.concertina

import android.net.Uri
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PromptComposerTest {
    @get:Rule val ui = createComposeRule()

    @Test fun aRejectedPromptDoesNotGetAddedToANewAttachment() {
        val draft = ComposerDraft().apply { append("Earlier text") }
        draft.delivered(id = 1, now = 1_000)
        val file = DraftFile(Uri.parse("content://example/file"), "file.txt")
        draft.add(listOf(file))
        draft.restoreRejected(id = 1, now = 1_200)
        assertEquals("", draft.field.text)
        assertEquals(listOf(file), draft.files.toList())
    }

    @OptIn(ExperimentalComposeUiApi::class, ExperimentalTestApi::class)
    @Test fun sendingWhileTheKeyboardIsComposingLeavesTheNextEditorEmpty() {
        val draft = ComposerDraft().apply { show() }
        val sent = mutableListOf<Pair<String, Boolean>>()
        var input: InputConnection? = null
        val keyboard = PlatformTextInputInterceptor { request, _ ->
            input = request.createInputConnection(EditorInfo())
            try { awaitCancellation() } finally { input = null }
        }
        ui.setContent {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                InterceptPlatformTextInput(keyboard) {
                    if (draft.open) PromptComposer(draft, ProgramIdentity.Terminal, true, true, {}, {}, {}, { submit ->
                        sent += draft.field.text to submit
                        draft.delivered(id = sent.size.toLong(), now = 1_000)
                    })
                }
            }
        }
        for (action in listOf("Send", "Insert without Enter", "Ctrl+Enter")) {
            ui.waitUntil { ui.runOnUiThread { input != null } }
            ui.runOnIdle { input!!.setComposingText("Run tests", 1) }
            ui.runOnIdle { assertTrue(draft.field.composition != null) }
            if (action == "Ctrl+Enter") ui.onNode(hasSetTextAction()).performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) }
            } else ui.onNodeWithContentDescription(action).performClick()
            ui.onNode(hasSetTextAction()).assertDoesNotExist()
            ui.runOnIdle { draft.show() }
            ui.onNodeWithContentDescription("Send").assertIsNotEnabled()
            ui.runOnIdle { assertEquals("", draft.field.text) }
        }
        assertEquals(listOf("Run tests" to true, "Run tests" to false, "Run tests" to true), sent)
    }

    @Test fun iconActionsDeliverAttachAndClose() {
        val draft = ComposerDraft()
        val calls = mutableListOf<String>()
        ui.setContent {
            ConcertinaTheme(true, ThemeCatalog.defaults[0]) {
                PromptComposer(draft, ProgramIdentity.resolve(listOf("claude")), enabled = true, canAttach = true,
                    onAttachImage = { calls += "image" }, onAttachFile = { calls += "file" }, onClose = { calls += "close" },
                    onDeliver = { submit -> calls += if (submit) "send" else "insert" })
            }
        }
        fun button(name: String) = ui.onNodeWithContentDescription(name)
        button("Send").assertIsNotEnabled()
        button("Insert without Enter").assertDoesNotExist()
        ui.runOnIdle { draft.field = TextFieldValue("Run the tests") }
        listOf("Send", "Insert without Enter", "Attach file", "Attach image", "Close prompt editor").forEach { button(it).performClick() }
        ui.runOnIdle { assertEquals(listOf("send", "insert", "file", "image", "close"), calls) }

        button("Insert without Enter").performTouchInput { longClick() }
        ui.onNodeWithText("Insert without Enter").assertIsDisplayed()
        ui.runOnIdle { assertEquals(5, calls.size) }

        ui.runOnIdle { draft.add(listOf(DraftFile(Uri.parse("content://missing/a"), "a.png", image = true))) }
        button("Remove a.png").performClick()
        ui.runOnIdle { assertTrue(draft.files.isEmpty()) }
        ui.runOnIdle { draft.sending = true }
        listOf("Sending", "Insert without Enter", "Attach file", "Attach image").forEach { button(it).assertIsNotEnabled() }
    }
}
