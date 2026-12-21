package io.github.r1x1.concertina

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TailscaleSetupTest {
    @Test fun notNowSurvivesAutomaticRetriesButDoesNotHideOtherKeysOrExplicitRetries() {
        val host = requireNotNull(sshHostIdentity("ssh://me@HOST"))
        assertEquals("host:22", host)
        assertEquals("[::1]:2222", sshHostIdentity("ssh://user@[::1]:2222"))
        val deferred = mapOf(host to DeferredHostKey("key", "old"))
        fun prompt(id: Int, name: String = host, key: String = "key", previous: String = "old") =
            """{"id":$id,"host":"$name","fingerprint":"$key","previous":"$previous"}"""
        fun status(vararg hosts: String) = JSONObject("""{"hosts":[${hosts.joinToString()}]}""")
        assertNull(sshPrompts(status(prompt(1)), deferred).host)
        assertNull(sshPrompts(status(prompt(2)), deferred).host)
        val next = sshPrompts(status(prompt(3), prompt(4, "other:22")), deferred)
        assertEquals("other:22", JSONObject(next.host!!).getString("host"))
        assertNotNull(sshPrompts(status(prompt(5, key = "changed")), deferred).host)
        assertNotNull(sshPrompts(status(prompt(6, previous = "different")), deferred).host)
        assertNotNull(sshPrompts(status(prompt(7)), deferred - host).host)
    }

    @Test fun concurrentHostReviewsStayOnTheSameFingerprintWhenPollOrderChanges() {
        val first="""{"id":2,"host":"a","fingerprint":"first"}"""
        val later="""{"id":3,"host":"b","fingerprint":"later"}"""
        fun status(hosts: String)=JSONObject("""{"hosts":[$hosts],"banners":{"b":"Sign in","a":"Sign in"}}""")
        val prompts=sshPrompts(status("$later,$first"))
        assertEquals(prompts,sshPrompts(status("$first,$later")))
        assertEquals("first",JSONObject(prompts.host!!).getString("fingerprint"))
        assertEquals(listOf("a","b"),prompts.banners.keys.toList())
    }
    @Test fun loginWaitsForTheBrowserLinkInsteadOfReturningSilently()=runBlocking {
        val link="https://login.tailscale.com/a/test"
        fun state(url:String)=JSONObject().put("tailscale",JSONObject().put("BackendState","NeedsLogin").put("AuthURL",url))
        assertEquals(link,awaitTailscaleAuth(kotlinx.coroutines.flow.flowOf(state(""),state(link))))
    }
    @Test fun loginReportsNativeErrorsAndRecognizesAnExistingLogin()=runBlocking {
        val running=JSONObject().put("tailscale",JSONObject().put("BackendState","Running").put("AuthURL","old"))
        assertEquals("",awaitTailscaleAuth(kotlinx.coroutines.flow.flowOf(running)))
        assertTrue(runCatching {awaitTailscaleAuth(kotlinx.coroutines.flow.flowOf(JSONObject().put("error","Offline")))}.exceptionOrNull()?.message=="Offline")
    }
    @Test fun serverSetupListsDevicesThatCanRunRexWithOnlineFirst() {
        val status=JSONObject("""{"Peer":{
            "a":{"DNSName":"attic.tail.ts.net.","OS":"linux"},
            "b":{"DNSName":"studio.tail.ts.net.","OS":"macOS","Online":true},
            "c":{"DNSName":"phone.tail.ts.net.","OS":"iOS","Online":true},
            "d":{"DNSName":"se-got-wg-001.mullvad.ts.net.","Online":true},
            "e":{"HostName":"unnamed","Online":true}}}""")
        assertEquals(listOf(TailscaleDevice("studio","studio.tail.ts.net",true),TailscaleDevice("attic","attic.tail.ts.net",false)),tailscaleDevices(status))
        assertTrue(tailscaleDevices(null).isEmpty())
    }
    @Test fun activePeersAreGroupedWithReadableRoutesAndStableNames() {
        val status=JSONObject("""{"Peer":{"a":{"Active":true,"HostName":"shipyard-rex","CurAddr":"10.0.0.2:1"},"b":{"Active":true,"HostName":"mac","PeerRelay":"relay"},"c":{"Active":false,"HostName":"idle"},"d":{"Active":true,"DNSName":"ubuntu.ts.net."}}}""")
        assertEquals(listOf(TailscalePeerStatus("mac","Peer relay"),TailscalePeerStatus("shipyard-rex","Direct"),TailscalePeerStatus("ubuntu.ts.net","Tailscale relay")),tailscalePeers(status))
    }
    @Test fun migrationPreservesEachExistingRouteWithoutAGlobalDefault() {
        val before=JSONObject("""{"https://phone":"phone","ssh://me@host":"default"}""")
        val migrated=migratedServerRoutes(before,listOf("https://phone","ssh://me@host","https://legacy"),true)
        assertEquals("phone",migrated.getString("https://phone"))
        assertEquals("builtin",migrated.getString("ssh://me@host"))
        assertEquals("builtin",migrated.getString("https://legacy"))
        assertEquals("phone",migratedServerRoutes(JSONObject(),listOf("https://old"),false).getString("https://old"))
    }
    @Test fun networkLabelsAndMigrationDefaultsAreReadable() {
        assertEquals("Sign-in required",tailscaleStatusLabel("NeedsLogin"))
        assertEquals("Not set up",tailscaleStatusLabel("Off"))
        assertEquals("Not connected",tailscaleStatusLabel(""))
        assertEquals("Device approval required",tailscaleStatusLabel("NeedsMachineAuth"))
        assertEquals(ServerNetworkRoute.PHONE,ServerNetworkRoute.decode(null))
        assertEquals(ServerNetworkRoute.PHONE,ServerNetworkRoute.decode("future"))
        assertEquals(ServerNetworkRoute.BUILTIN,ServerNetworkRoute.decode("builtin"))
    }
}
