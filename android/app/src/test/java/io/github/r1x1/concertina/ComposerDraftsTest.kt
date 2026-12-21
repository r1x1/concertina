package io.github.r1x1.concertina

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

    @Test fun refusedTextComesBackUnlessYouStartedWritingAgain() {
        val draft = ComposerDraft().apply { append("Deploy") }
        draft.delivered(now = 1_000)
        assertTrue(draft.isEmpty)
        draft.restoreRejected(now = 1_500)
        assertEquals("Deploy", draft.field.text)
        assertTrue(draft.open)

        draft.delivered(now = 2_000)
        draft.field = TextFieldValue("Something else")
        draft.restoreRejected(now = 2_100)
        assertEquals("Something else", draft.field.text)

        val late = ComposerDraft().apply { append("Deploy"); delivered(now = 0) }
        late.restoreRejected(now = 60_000)
        assertTrue(late.isEmpty)
    }

    @Test fun answerKeysSendExactlyWhatTheyShow() {
        assertEquals(listOf("1", "2", "3"), listOf(ComposerKey.ONE, ComposerKey.TWO, ComposerKey.THREE).map { it.input })
        assertEquals("\u001b", ComposerKey.ESCAPE.input)
        assertEquals("\r", ComposerKey.ENTER.input)
    }

    @Test fun onlyCodingAgentsTakePrompts() {
        for (name in listOf("claude", "codex", "pi", "opencode")) assertTrue(name, ProgramIdentity.resolve(listOf(name)).takesPrompts)
        for (name in listOf("zsh", "vim", "htop")) assertFalse(name, ProgramIdentity.resolve(listOf(name)).takesPrompts)
    }
}
