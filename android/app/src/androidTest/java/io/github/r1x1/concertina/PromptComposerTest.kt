package io.github.r1x1.concertina

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PromptComposerTest {
    @get:Rule val ui = createComposeRule()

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
