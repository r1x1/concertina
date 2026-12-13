package io.github.r1x1.concertina

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ActivityCatalogTest {
    private fun record(state: String,id: String=""): ActivityRecord = ActivityRecord.parse(JSONObject().put("session","s").put("block","b")
        .put("state",state).put("id",id).put("app","codex").put("title","Task").put("message","Details"))!!
    @Test fun recordKeysPreserveExactPaneTargets() {
        val item=record("working","agent")
        assertNotEquals(item.key,item.copy(session="other").key)
        assertNotEquals(item.key,item.copy(block="other").key)
        assertNotEquals(item.key,item.copy(id="child").key)
        assertEquals(item.key,record("done","agent").key)
    }
    @Test fun malformedStateAndUnsafePresentationAreHandled() {
        assertNull(ActivityRecord.parse(JSONObject("""{"session":"s","block":"b","state":"future"}""")))
        assertNull(ActivityRecord.parse(JSONObject("""{"state":"working"}""")))
        val parsed=ActivityRecord.parse(JSONObject("""{"session":"s","block":"b","state":"blocked","kind":"permission","title":"Title\u202e\n","progress":255,"updatedAt":"invalid"}"""))!!
        assertEquals("Title",parsed.title);assertEquals("Approval",parsed.stateLabel);assertNull(parsed.progress);assertEquals(0L,parsed.timestamp)
    }
    @Test fun activityMetadataParsesAndUnknownRecordsDoNotBecomeIdle() {
        val state=AppState.parse("""{"activity":[{"session":"s","block":"b","state":"working","progress":42},{"session":"s","block":"other","state":"future"}],"activityLoading":true,"activityPartial":true}""")
        assertEquals(1,state.activity.size);assertEquals(42,state.activity.single().progress)
        assertTrue(state.activityLoading);assertTrue(state.activityPartial)
    }
    @Test fun generatedWindowLabelsDoNotLeakIntoDescriptionsOrChangeTargets() {
        val item=record("done").copy(sessionLabel="Concertina development")
        for(label in listOf("Window e4617c1d","window-0123456789abcdef","Window 01234567-89ab-cdef-0123-456789abcdef")) {
            val generated=item.copy(windowLabel=label)
            assertEquals("Concertina development",generated.context)
            assertEquals(item.key,generated.key)
        }
        for(label in listOf("shell","Build logs","Window layouts","Window deadbeef notes")) {
            assertEquals("Concertina development · $label",item.copy(windowLabel=label).context)
        }
    }

}
