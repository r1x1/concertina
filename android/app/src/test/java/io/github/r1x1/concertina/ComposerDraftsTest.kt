package io.github.r1x1.concertina

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.*
import org.junit.Test

class ComposerDraftsTest {
    private val pane = DraftKey("server", "https://lab.example", "session", "block")

    @Test fun draftsStayWithTheirPane() {
        val drafts = ComposerDrafts()
        drafts.edit(pane).append("Fix the totals")
        assertNull(drafts.find(pane.copy(block = "other")))
        assertEquals("Fix the totals", drafts.find(pane)?.field?.text)
        drafts.forget("server")
        assertNull(drafts.find(pane))
    }

    @Test fun addedTextStartsOnItsOwnLine() {
        val draft = ComposerDraft()
        draft.append("Look at this")
        draft.append("https://example.com")
        assertEquals("Look at this\nhttps://example.com", draft.field.text)
        assertEquals(draft.field.text.length, draft.field.selection.start)
    }

    @Test fun unsentTextSurvivesARestartButNeverReplacesNewerText() {
        val saved = ComposerDrafts().apply { edit(pane).run { append("Older"); open = true } }.encode()
        val restarted = ComposerDrafts().apply { restore(saved) }
        assertEquals("Older", restarted.find(pane)?.field?.text)
        assertTrue(restarted.find(pane)!!.open)

        val live = ComposerDrafts().apply { edit(pane).append("Newer"); restore(saved) }
        assertEquals("Newer", live.find(pane)?.field?.text)
        ComposerDrafts().restore("broken")
    }

    @Test fun finishingCompositionAfterDeliveryCannotReviveTheDraft() {
        val drafts = ComposerDrafts()
        val draft = drafts.edit(pane)
        draft.show()
        val editor = draft.lastDeliveryId
        val composing = TextFieldValue("Run tests", TextRange(9), TextRange(4, 9))
        draft.updateField(editor, composing)
        assertEquals(composing, draft.field)
        draft.delivered(id = 1, now = 1_000)
        draft.updateField(editor, composing.copy(composition = null))
        assertFalse(draft.open)
        assertFalse(draft.wantsFocus)
        assertTrue(draft.isEmpty)
        assertEquals("[]", drafts.encode())

        draft.show()
        assertEquals(TextFieldValue(), draft.field)
        draft.updateField(draft.lastDeliveryId, TextFieldValue("New prompt"))
        draft.updateField(editor, composing.copy(composition = null))
        assertEquals("New prompt", draft.field.text)
    }

    @Test fun closingWithoutDeliveryKeepsTheFinalKeyboardEdit() {
        val draft = ComposerDraft().apply { show() }
        val editor = draft.lastDeliveryId
        draft.updateField(editor, TextFieldValue("typing", composition = TextRange(0, 6)))
        draft.open = false
        draft.updateField(editor, TextFieldValue("Typing"))
        draft.show()
        assertEquals(TextFieldValue("Typing"), draft.field)
    }

    @Test fun onlyTheMatchingRejectionCanRestoreTheLatestPrompt() {
        val draft = ComposerDraft().apply { append("First") }
        draft.delivered(id = 1, now = 1_000)
        draft.append("Second")
        draft.delivered(id = 2, now = 1_200)
        draft.restoreRejected(id = 0, now = 1_300)
        draft.restoreRejected(id = 1, now = 1_400)
        assertTrue(draft.isEmpty)
        assertFalse(draft.open)
        draft.restoreRejected(id = 2, now = 1_500)
        assertEquals("Second", draft.field.text)
        assertTrue(draft.open)
    }

    @Test fun refusedTextComesBackUnlessYouStartedWritingAgain() {
        val draft = ComposerDraft().apply { append("Deploy") }
        draft.delivered(id = 1, now = 1_000)
        assertTrue(draft.isEmpty)
        draft.restoreRejected(id = 1, now = 1_500)
        assertEquals("Deploy", draft.field.text)
        assertTrue(draft.open)

        draft.delivered(id = 2, now = 2_000)
        draft.field = TextFieldValue("Something else")
        draft.restoreRejected(id = 2, now = 2_100)
        assertEquals("Something else", draft.field.text)

        val late = ComposerDraft().apply { append("Deploy"); delivered(id = 3, now = 0) }
        late.restoreRejected(id = 3, now = 60_000)
        assertTrue(late.isEmpty)
    }

    @Test fun onlyCodingAgentsTakePrompts() {
        for (name in listOf("claude", "codex", "pi", "opencode")) assertTrue(name, ProgramIdentity.resolve(listOf(name)).takesPrompts)
        for (name in listOf("zsh", "vim", "htop")) assertFalse(name, ProgramIdentity.resolve(listOf(name)).takesPrompts)
    }
}
