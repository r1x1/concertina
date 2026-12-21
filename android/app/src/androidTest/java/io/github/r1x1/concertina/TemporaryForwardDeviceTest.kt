package io.github.r1x1.concertina

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

class TemporaryForwardDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun exactCallbackSurvivesAPreconnectAndClosesAfterOneExchange() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Requires a disposable Rex fixture",args.containsKey("callback_server"))
        val server = ServerProfile.create("Studio",args.getString("callback_server")!!,"fixture")
        val session = requireNotNull(args.getString("callback_session"))
        val port = requireNotNull(args.getString("callback_port")).toInt()
        val route = args.getString("callback_route")?.let { RexHost(it,"Build") } ?: RexHost.Local
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        val saved = ui.runOnIdle { PortForwards.items.toList() }
        val preferences = app.getSharedPreferences("forwards",0)
        val original = preferences.getString("saved","[]")
        fun reserve() = runBlocking {
            withTimeout(60_000) {
                withContext(Dispatchers.Main) {
                    PortForwards.reserve(server,session,route,"127.0.0.1",port,ForwardLifetime.CALLBACK)
                }
            }
        }
        try {
            ServerSocket(port,1,InetAddress.getByName("127.0.0.1")).use {
                val error = assertThrows(IllegalStateException::class.java) { reserve() }
                assertTrue(error.message.orEmpty().contains("port $port"))
            }
            val active = reserve()
            assertEquals(port,active.boundPort)
            assertTrue(active.temporary)
            ui.runOnIdle { assertEquals(active,PortForwards.current(active.id)) }
            assertEquals(saved,PortForwards.items.toList())
            Socket("127.0.0.1",port).close()
            Socket("127.0.0.1",port).use { socket ->
                socket.soTimeout = 30_000
                socket.getOutputStream().write("GET /callback HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
                assertEquals("ok",socket.getInputStream().bufferedReader().readText().substringAfter("\r\n\r\n"))
            }
            ui.waitUntil(30_000) { PortForwards.current(active.id)==null }
            assertEquals(saved,PortForwards.items.toList())
            assertEquals(original,preferences.getString("saved","[]"))
        } finally {
            ui.runOnIdle { PortForwards.stopServer(app,server.id) }
        }
    }
}
