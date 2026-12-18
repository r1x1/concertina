package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class ForwardPolicyTest {
    @Test fun discoveryKeepsPartialResultsAndFormatsAddressesWithoutInventingAProcess() {
        val state = AppState.parse("""{"ports":{"state":"partial","items":[
            {"host":"::1","port":5173,"process":"vite"},
            {"host":"127.0.0.1","port":8000,"process":null},
            {"host":"127.0.0.1","port":0}
        ]}}""")
        val discovery = requireNotNull(state.ports)
        assertEquals("partial", discovery.state)
        assertEquals(listOf("[::1]:5173", "127.0.0.1:8000"), discovery.items.map { it.target })
        assertEquals(listOf("vite", ""), discovery.items.map { it.process })
        assertNull(AppState.parse("{}").ports)
    }

    @Test fun loopbackLinksPreservePathsQueriesAndFragmentsWithoutDoubleEncoding() {
        val link=LoopbackLink.parse("http://localhost:5173/a%2Fb?q=hello%20world#section")!!
        assertEquals("127.0.0.1",link.host);assertEquals(5173,link.port)
        assertEquals("http://127.0.0.1:45173/a%2Fb?q=hello%20world#section",link.forwarded("127.0.0.1:45173"))
        assertEquals(443,LoopbackLink.parse("https://127.0.0.1")!!.port)
        assertEquals("::1",LoopbackLink.parse("http://[::1]:8080/")!!.host)
    }
    @Test fun onlyLiteralLoopbackWebLinksAreForwarded() {
        for(url in listOf("http://localhost.evil.test:3000/","http://example.com/","http://192.168.1.1/","file://localhost/a","http://user:secret@localhost:3000/","http://localhost:0/","http://localhost:65536/")) assertNull(url,LoopbackLink.parse(url))
        assertEquals(PortConflictPolicy.ASK,PortConflictPolicy.decode(null))
        assertEquals(PortConflictPolicy.ASK,PortConflictPolicy.decode("unknown"))
    }
    @Test fun delayedForwardActionsRequireTheSameConnectedServerAndACurrentSession() {
        val original=ServerProfile.create("Original","https://original.example","server")
        val replacement=ServerProfile.create("Replacement","https://replacement.example","server")
        assertNotNull(connectedForwardServer(listOf(ForwardServer(original,"session",true)),original.id,original.endpoint))
        assertNull(connectedForwardServer(listOf(ForwardServer(original.copy(enabled=false),"session",true)),original.id,original.endpoint))
        assertNull(connectedForwardServer(listOf(ForwardServer(original,"session",false)),original.id,original.endpoint))
        assertNull(connectedForwardServer(listOf(ForwardServer(original,"",true)),original.id,original.endpoint))
        assertNull(connectedForwardServer(listOf(ForwardServer(replacement,"session",true)),original.id,original.endpoint))
    }
}
