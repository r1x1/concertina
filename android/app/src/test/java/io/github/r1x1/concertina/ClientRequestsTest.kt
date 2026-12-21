package io.github.r1x1.concertina

import androidx.compose.ui.text.input.TextFieldValue
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ClientRequestsTest {
    private val choices = """[{"id":" 3 ","title":"Alpha","selected":true,"icon":"folder"},
        {"id":"2","title":"Beta","subtitle":"Workspace","detail":"Added"},{"id":"one","title":"First"}]"""

    private fun request(extra: String, kind: String = "pick") = requireNotNull(ClientRequest.parse(
        JSONObject("""{"callId":"10","action":"suggest","kind":"prompt","expiresAt":456,
            "prompt":{"title":"Select projects","kind":"$kind",$extra}}""")))

    @Test fun filterDoesNotDiscardSelectionsOrChangeTheirOrder() {
        val prompt = request(""""items":$choices,"multiple":true,"value":"wor"""").content as RexPrompt
        val draft = PromptDraft(prompt)
        assertEquals("wor",draft.field.text)
        assertEquals("folder",prompt.items[0].icon)
        assertEquals(setOf(" 3 "),draft.selected)
        assertEquals(listOf("2"),prompt.filter("ADDeD work").map { it.id })
        draft.toggle("one")
        draft.toggle("2")
        draft.toggle("unknown")
        assertEquals(listOf(" 3 ","2","one"),draft.choices().getJSONArray("ids").objects { it })
        draft.selected.toList().forEach(draft::toggle)
        assertEquals(0,draft.choices().getJSONArray("ids").length())
        assertThrows(IllegalArgumentException::class.java) { draft.text() }
    }

    @Test fun oneChoiceIsNotFreeTextEvenWhenTheTextMatches() {
        val draft = PromptDraft(request(""""items":$choices,"allow_other":true""").content as RexPrompt)
        assertTrue(draft.selected.isEmpty())
        draft.field = TextFieldValue("one")
        assertEquals("one",draft.text().getString("text"))
        assertFalse(draft.text().has("ids"))
        assertEquals("one",draft.choice("one").getJSONArray("ids").getString(0))
        assertThrows(IllegalArgumentException::class.java) { draft.choice("First") }
    }

    @Test fun editableAnswersPreserveWhitespaceUnicodeAndEmptyInput() {
        val prompt = request(""""value":"  café 🤖 ","confirm":"Run"""","input").content as RexPrompt
        val draft = PromptDraft(prompt)
        assertEquals("Run",prompt.confirm)
        assertEquals("  café 🤖 ",draft.text().getString("text"))
        draft.field = TextFieldValue("")
        assertEquals("",draft.text().getString("text"))
        assertFalse(draft.text().has("cancelled"))
    }

    @Test fun invalidPromptsRemainUnsupportedAndDoNotCrashTerminalUpdates() {
        assertSame(UnsupportedRequest,request(""""items":[{"id":"x"},{"id":"x"}]""").content)
        assertSame(UnsupportedRequest,request(""""multiple":true,"allow_other":true""").content)
        assertSame(UnsupportedRequest,request(""""items":[]""","approval").content)
        val reportsOnly = AppState.parse("""{"phase":"connected","activity":[{"type":"client_prompt_requested","callId":"10","title":"Select projects"}]}""")
        assertTrue(reportsOnly.requests.isEmpty())
    }

    @Test fun requestsAreRemovedOnClearOrDisconnectAndNeverPrintedInDiagnostics() {
        val state = AppState.parse("""{"phase":"connected","clientRequests":[{"kind":"prompt","callId":"2",
            "prompt":{"kind":"input","title":"Secret title","value":"Confidential"}}]}""")
        assertEquals(1,state.requests.size)
        assertFalse(state.toString().contains("Confidential"))
        assertFalse(state.toString().contains("Secret title"))
        fun next(metadata: String) = AppState.parse(metadata, previousRequests = state.requests)
        assertSame(state.requests,next("""{"phase":"connected"}""").requests)
        assertTrue(next("""{"phase":"connected","clientRequests":null}""").requests.isEmpty())
        assertTrue(next("""{"phase":"paused"}""").requests.isEmpty())
    }
}
