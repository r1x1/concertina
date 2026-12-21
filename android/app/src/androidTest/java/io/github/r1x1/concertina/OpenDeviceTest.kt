package io.github.r1x1.concertina

import android.app.Application
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.net.Socket
import java.net.URI

class OpenDeviceTest {
    @get:Rule val ui = createComposeRule()

    @Test fun signInShowsTheOriginAndPortWithoutRevealingTheQuery() {
        val open = RexOpen.parse(JSONObject("""{"action":"client.url.open","source":{"requester":"client:id",
            "name":"rex","kind":"cli","session":"s","window":"w","block":"b","host":"vm"},
            "args":{"url":"https://example.test/login?state=private","forward":{"host":"localhost","port":34567}}}"""))
        ui.setContent {
            ConcertinaTheme(false,SystemTheme.Light) {
                Surface(modifier=Modifier.verticalScroll(rememberScrollState())) { OpenDetails(open,"Studio · Build") }
            }
        }
        ui.onNodeWithText("https://example.test").assertExists()
        ui.onNodeWithText("Studio · Build").assertExists()
        ui.onNodeWithText("localhost:34567",substring=true).assertExists()
        ui.onNodeWithText("state=private",substring=true).assertDoesNotExist()
        ui.onNodeWithText("Show full link").performScrollTo().performClick()
        ui.onNodeWithText(open.url).assertExists()
        ui.onNodeWithText("Hide full link").performClick()
        ui.onNodeWithText(open.url).assertDoesNotExist()
    }

    // Every browser launch is intercepted. The only network traffic here is a
    // GET through each approved local listener and the disposable Rex fixture.
    @Test fun answerOpenOnTheSameConnectionAndKeepTheCallbackWhilePaused() =
        ui.withRequestClient("open_server") { model ->
            runBlocking(Dispatchers.Main) {
                val app = model.getApplication<Application>()
                val inbox = model.requests
                suspend fun next(): LiveRequest = withTimeout(90_000) {
                    while (inbox.available.none { !it.busy }) delay(50)
                    val entry = inbox.available.first { !it.busy }
                    assertNotNull(entry.opening)
                    assertNull(inbox.selected)
                    inbox.review(entry)
                    assertSame(entry,inbox.selected)
                    entry
                }
                suspend fun get(port: Int,path: String) = withContext(Dispatchers.IO) {
                    Socket("127.0.0.1",port).use { socket ->
                        socket.soTimeout=20_000
                        socket.getOutputStream().write("GET $path HTTP/1.1\r\nHost: localhost\r\n\r\n".toByteArray())
                        assertEquals("ok",socket.getInputStream().bufferedReader().readText().substringAfter("\r\n\r\n"))
                    }
                }
                val launched = mutableListOf<String>()
                try {
                    val declined = next()
                    assertTrue(declined.opening!!.url.endsWith("/decline"))
                    assertTrue(declined.send(refusal="refused"))
                    assertFalse(declined.send(refusal="refused"))
                    acceptOpen(model,next(),{true}) { false }
                    assertTrue(inbox.notice.contains("No browser"))
                    val web = next()
                    acceptOpen(model,web,{true},launched::add)
                    assertEquals(listOf("https://example.test/a%2Fb?state=1+2#frag"),launched)
                    acceptOpen(model,web,{true},launched::add)
                    assertEquals(1,launched.size)
                    val file = next()
                    val origin = requireNotNull(file.opening).source
                    inbox.notice = ""
                    acceptOpen(model,file,{true},launched::add)
                    assertTrue(inbox.notice,inbox.notice.isBlank())
                    withTimeout(20_000) {
                        while (model.downloads.preview==null && model.downloads.failure==null) delay(50)
                    }
                    val preview = model.downloads.preview as? FilePreview.Text
                    assertEquals("REX_OPEN_READY",preview?.source?.trim())
                    assertEquals(origin.block,model.downloads.viewing?.block)
                    assertEquals(origin.host,model.downloads.viewing?.route?.id)
                    model.downloads.cancel()
                    assertEquals(1,launched.size)
                    val local = next()
                    acceptOpen(model,local,{true},launched::add)
                    assertEquals(2,launched.size)
                    val link = URI(launched.last())
                    assertEquals("/hello%2Fworld",link.rawPath)
                    assertEquals("q=a%2Bb",link.rawQuery)
                    get(link.port,"${link.rawPath}?${link.rawQuery}")
                    val serverId = local.server.id
                    PortForwards.stopServer(app,serverId)
                    val callback = next()
                    val signIn = requireNotNull(callback.opening)
                    val port = requireNotNull(signIn.callback).port
                    acceptOpen(model,callback,{true}) { url ->
                        assertTrue(PortForwards.all.any { it.lifetime==ForwardLifetime.CALLBACK &&
                            it.phase=="active" && it.boundPort==port && it.route.id==origin.host })
                        launched.add(url)
                    }
                    assertEquals(3,launched.size)
                    assertEquals(signIn.url,launched.last())
                    model.pause()
                    get(port,"/callback")
                    withTimeout(20_000) { while (PortForwards.all.any { it.serverId==serverId }) delay(50) }
                    assertTrue(inbox.entries.isEmpty())
                } finally {
                    model.downloads.cancel()
                    PortForwards.stopServer(app,model.activeServer.id)
                }
            }
        }
}
