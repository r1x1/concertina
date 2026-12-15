package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class TerminalClipboardDeliveryTest {
    private fun state(serial: Long=1,text: String="hello\n🦀")=AppState(phase="connected",selectedBlock="pane-a",connectionEpoch=2,navigationId=3,
        clipboardWrite=TerminalClipboardWrite(serial,text,"pane-a",2,3))
    @Test fun copiesOnceAndAllowsIdenticalTextFromANewRequest() {
        val copies=mutableListOf<String>();val delivery=TerminalClipboardDelivery {copies+=it}
        delivery.deliver(state(),true,true);delivery.deliver(state(),true,true);delivery.deliver(state(2),true,true)
        assertEquals(listOf("hello\n🦀","hello\n🦀"),copies)
    }
    @Test fun remoteWritesRequireConsentAndDeniedWritesAreConsumed() {
        val copies=mutableListOf<String>();val delivery=TerminalClipboardDelivery {copies+=it}
        delivery.deliver(state(),true)
        delivery.deliver(state(),true,true)
        assertTrue(copies.isEmpty())
    }
    @Test fun explicitCopyCanUseRetainedHistoryWhileOffline() {
        val copies=mutableListOf<String>();val delivery=TerminalClipboardDelivery {copies+=it}
        val original=state()
        delivery.deliver(original.copy(phase="reconnecting",clipboardWrite=original.clipboardWrite!!.copy(local=true)),true)
        assertEquals(listOf("hello\n🦀"),copies)
    }
    @Test fun largerCopiesRequireExplicitLocalRequestsAndAreAcknowledgedOnce() {
        val copies=mutableListOf<String>()
        val delivery=TerminalClipboardDelivery {copies+=it}
        val text="x".repeat(300_000)
        val local=state(2,text)
        val request=local.copy(clipboardWrite=local.clipboardWrite!!.copy(local=true))
        assertEquals(1L,delivery.deliver(state(1,text),true,true))
        assertEquals(2L,delivery.deliver(request,true))
        assertNull(delivery.deliver(request,true))
        assertEquals(listOf(text),copies)
    }

    @Test fun remoteLimitCountsUtf8Bytes() {
        val copies=mutableListOf<String>()
        val delivery=TerminalClipboardDelivery {copies+=it}
        val limit="🦀".repeat(65536)
        delivery.deliver(state(1,limit+"x"),true,true)
        delivery.deliver(state(2,limit),true,true)
        assertEquals(listOf(limit),copies)
    }
    @Test fun backgroundAndStalePaneRequestsNeverReplayLater() {
        val copies=mutableListOf<String>();val delivery=TerminalClipboardDelivery {copies+=it}
        val requests=listOf(state(1),state(2).copy(selectedBlock="pane-b"),state(3).copy(connectionEpoch=4),
            state(4).copy(navigationId=5),state(5).copy(phase="disconnected"))
        requests.forEachIndexed {index,request->
            delivery.deliver(request,index!=0,true)
            delivery.deliver(state().copy(clipboardWrite=request.clipboardWrite),true,true)
            assertTrue("Replayed rejected request ${index+1}",copies.isEmpty())
        }
        delivery.deliver(state(6,"valid"),true,true);assertEquals(listOf("valid"),copies)
    }
}
