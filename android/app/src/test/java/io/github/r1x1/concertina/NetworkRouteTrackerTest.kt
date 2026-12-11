package io.github.r1x1.concertina
import org.junit.Assert.*
import org.junit.Test
class NetworkRouteTrackerTest {
    @Test fun initialAndDuplicateCallbacksDoNotRestartAHealthyConnection() {
        val tracker=NetworkRouteTracker();val route=NetworkRoute("wifi",1,true)
        assertFalse(tracker.update(route)!!.retry);assertNull(tracker.update(route))
    }
    @Test fun networkAndVpnUnderlyingTransportChangesTriggerRetry() {
        val tracker=NetworkRouteTracker();tracker.update(NetworkRoute("vpn",9,true))
        assertTrue(tracker.update(NetworkRoute("vpn",10,true))!!.reroute)
        assertTrue(tracker.update(NetworkRoute("cell",2,true))!!.retry)
    }
    @Test fun losingAndRecoveringConnectivityRetriesOnce() {
        val tracker=NetworkRouteTracker();tracker.update(NetworkRoute("wifi",1,true))
        assertFalse(tracker.update(NetworkRoute(null))!!.available)
        assertTrue(tracker.update(NetworkRoute("wifi2",1,true))!!.retry)
        assertNull(tracker.update(NetworkRoute("wifi2",1,true)))
    }
    @Test fun validationRecoveryCanRetryWithoutForcingAHealthyConnectionToMove() {
        val tracker=NetworkRouteTracker();tracker.update(NetworkRoute("wifi",1,false))
        val next=tracker.update(NetworkRoute("wifi",1,true))!!
        assertTrue(next.retry);assertFalse(next.reroute)
        assertNull(connectionMessage("connected",true))
        assertTrue(connectionMessage("reconnecting",false)!!.contains("Waiting for network"))
        assertTrue(connectionMessage("reconnecting",true)!!.contains("input paused"))
    }
}

class EndpointSettingsTest {
    @Test fun changesAffectOnlyTheBoundRouteOrSshHost() {
        val a="ssh://one@[::1]:2222"
        val b="ssh://two@example.org"
        val initial=org.json.JSONObject().put("routes",org.json.JSONObject().put(b,"builtin"))
        val updated=org.json.JSONObject(initial.toString()).put("hostname","new-phone")
        assertEquals(endpointSettings(initial,a), endpointSettings(updated,a))
        assertEquals(endpointSettings(initial,b), endpointSettings(updated,b))
        val moved=org.json.JSONObject(initial.toString()).put("control_url","https://other.example")
        assertNotEquals(endpointSettings(initial,b),endpointSettings(moved,b))
        val trust=org.json.JSONObject(initial.toString()).put("trusted",org.json.JSONObject().put("[::1]:2222","new"))
        assertNotEquals(endpointSettings(initial,a), endpointSettings(trust,a))
        assertEquals(endpointSettings(initial,b), endpointSettings(trust,b))
    }
}
