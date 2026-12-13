package io.github.r1x1.concertina

import android.app.Application
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import kotlinx.coroutines.flow.first
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class MultiServerTest {
    @Test fun twoHostsKeepIndependentStateAndRejectInputFromHiddenViews() {
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val args=InstrumentationRegistry.getArguments()
        assumeTrue("Explicit owned-server fixtures required",args.containsKey("server_a") && args.containsKey("server_b"))
        val sessionA=requireNotNull(args.getString("session_a")?.takeIf {it.isNotBlank()}) {"Missing session_a"}
        val sessionB=requireNotNull(args.getString("session_b")?.takeIf {it.isNotBlank()}) {"Missing session_b"}
        val application=instrumentation.targetContext.applicationContext as Application
        val preferenceName="concertina-multi-test-${System.nanoTime()}"
        val prefs=application.getSharedPreferences(preferenceName,0)
        val servers=listOf(ServerProfile.create("Linux test",args.getString("server_a")!!,"a"),ServerProfile.create("Mac test",args.getString("server_b")!!,"b"))
        require(servers[0].endpoint!=servers[1].endpoint) {"Use two distinct servers"}
        prefs.edit().putString("servers",SavedServers.encode(servers)).putString("active_server","a")
            .putString("current_session:${servers[0].endpoint}",sessionA)
            .putString("current_session:${servers[1].endpoint}",sessionB).commit()
        fun <T> main(block: ()->T): T {
            val value=AtomicReference<T>();instrumentation.runOnMainSync {value.set(block())};return value.get()
        }
        fun waitFor(description: String,predicate: ()->Boolean) {
            val deadline=android.os.SystemClock.elapsedRealtime()+20000
            while(!main(predicate)) {
                assertTrue(description,android.os.SystemClock.elapsedRealtime()<deadline);Thread.sleep(30)
            }
        }
        val store=ViewModelStore()
        val model=main {RexModel(application,preferenceName).also {store.put("multi",it)}}
        try {
            main {model.connectServer("a")}
            val a=main {model.activeClient}
            waitFor("Linux fixture ready") {a.state.value.connected && a.state.value.selectedSession==sessionA && a.state.value.screen!=null}
            main {a.resize(40,30)};waitFor("Visible Linux pane automatically owned") {a.state.value.controlled}
            main {model.connectServer("b")}
            waitFor("Leaving Linux explicitly releases its pane") {!a.state.value.controlled}
            val b=main {model.activeClient}
            waitFor("Mac fixture ready") {b.state.value.connected && b.state.value.selectedSession==sessionB && b.state.value.screen!=null}
            assertTrue(main {a.state.value.connected})
            waitFor("Mac initial metadata loaded") {b.state.value.programs.containsKey(b.state.value.selectedBlock)}
            main {b.resize(42,31)};waitFor("Mac automatically owns its active pane") {b.state.value.controlled}
            main {b.releaseControl()};waitFor("Explicit viewing mode") {!b.state.value.controlled}
            Thread.sleep(350);assertFalse(main {b.state.value.controlled})
            main {b.openPane(b.state.value.selectedSession,b.state.value.selectedBlock)}
            waitFor("Activity navigation automatically takes its exact pane") {b.state.value.controlled && !b.navigationRequest.pending}
            waitFor("Activity takeover metadata settled") {b.state.value.notice=="You control this terminal" && b.state.value.programs.containsKey(b.state.value.selectedBlock)}
            val chromeBeforeOutput=main {b.chromeState.value}
            val run=System.nanoTime().toString(36)
            val markerB="B_$run"
            val markerA="A_$run"
            val hidden="H_$run"
            val checkB="CHECK_$run"
            val survives="LIVE_$run"
            main {b.type("$markerB\n")};waitFor("Mac received input") {b.state.value.screen?.plainText()?.contains(markerB)==true}
            assertSame("Terminal output must not republish surrounding UI",chromeBeforeOutput,main {b.chromeState.value})
            val keyA=sessionKey("a",sessionA)
            val keyB=sessionKey("b",sessionB)
            waitFor("Both hosts in shared session strip") {model.sessionTargets.any {it.key==keyA} && model.sessionTargets.any {it.key==keyB}}
            val latency=mutableListOf<Double>()
            repeat(10) {index->
                val marker="L_${run}_$index"
                val start=System.nanoTime()
                main {b.type(marker+"\n")}
                kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeout(5000) {b.terminal.first {it?.plainText()?.contains(marker)==true}}
                }
                latency+=(System.nanoTime()-start)/1e6
            }
            val sorted=latency.sorted()
            instrumentation.sendStatus(0,android.os.Bundle().apply {putString("concertina_input_delivery",
                org.json.JSONObject().put("samples",sorted.size).put("median_ms",(sorted[4]+sorted[5])/2).put("p95_ms",sorted.last())
                    .put("metric","input dispatch to Android terminal state, includes network").toString())})
            main {model.selectSessionTarget(keyA)}
            waitFor("Cross-server session selected") {model.activeServerId=="a" && a.state.value.selectedSession==sessionA}
            assertEquals(keyB,main {model.lastSessionKey})
            main {model.jumpLastSession()}
            assertSame(b,main {model.activeClient})
            waitFor("Returning to Mac automatically claims its pane") {b.state.value.controlled}
            assertEquals(keyA,main {model.lastSessionKey})
            main {model.jumpLastSession()}
            assertSame(a,main {model.activeClient})
            assertTrue(main {b.state.value.connected})
            main {b.type("$hidden\n");a.takeControl()}
            waitFor("Linux owns its own pane") {a.state.value.controlled}
            main {a.type("$markerA\n")};waitFor("Linux received input") {a.state.value.screen?.plainText()?.contains(markerA)==true}
            assertFalse(main {a.state.value.screen?.plainText()?.contains(markerB)==true})
            main {model.selectSessionTarget(keyB);b.takeControl()};waitFor("Mac control restored") {b.state.value.controlled}
            main {b.type("$checkB\n")};waitFor("Mac channel advanced") {b.state.value.screen?.plainText()?.contains(checkB)==true}
            assertFalse(main {b.state.value.screen?.plainText()?.contains(hidden)==true})
            main {model.disconnectServer("a")};waitFor("Only Linux disconnected") {a.state.value.phase=="disconnected" && model.sessionTargets.none {it.server.id=="a"}}
            main {model.selectSessionTarget(keyA)}
            assertSame(b,main {model.activeClient})
            main {b.type("$survives\n")};waitFor("Mac connection survived") {b.state.value.connected && b.state.value.screen?.plainText()?.contains(survives)==true}
            main {model.pause()};waitFor("Mac lifecycle paused") {b.state.value.phase=="paused"}
            main {model.resume()};waitFor("Mac lifecycle resumed") {b.state.value.connected && b.state.value.selectedSession==sessionB}
            assertSame(b,main {model.activeClient})
            waitFor("Foreground resume claims the active pane") {b.state.value.controlled}
            assertEquals(setOf("b"),prefs.getStringSet("connected_servers",emptySet()))
        } finally {
            main {store.clear()};application.deleteSharedPreferences(preferenceName)
        }
    }
}
