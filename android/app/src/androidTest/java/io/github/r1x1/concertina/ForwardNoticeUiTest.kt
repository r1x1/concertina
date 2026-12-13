package io.github.r1x1.concertina

import android.content.ClipboardManager
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class ForwardNoticeUiTest {
    @get:Rule val ui=createComposeRule()

    @Test fun tappedLinkOpensOnceWhenReadyAndReusesTheActiveForward() {
        val server=ServerProfile.create("Test","https://forward.example","link-test")
        val launches=mutableListOf<Intent>()
        val generation=mutableStateOf(0)
        val original=PortForwards.items.toList()
        try {
            ui.setContent {
                val parent=LocalContext.current
                val context=remember(parent) {
                    object : ContextWrapper(parent) {
                        override fun startActivity(intent: Intent) { launches+=intent }
                        override fun startForegroundService(intent: Intent)=ComponentName(packageName,"FakeForwardService")
                    }
                }
                CompositionLocalProvider(LocalContext provides context) {
                    key(generation.value) { MaterialTheme { ForwardLinkUi() } }
                }
            }
            ui.runOnIdle {
                PortForwards.items.clear()
                PortForwards.openLink(server,"s",LoopbackLink.parse("https://localhost:4321/a%2Fb?q=a%20b#part")!!)
            }
            ui.onNodeWithText("Open port").performClick()
            val active=ui.runOnIdle {
                assertTrue(launches.isEmpty())
                val forward=PortForwards.items.single()
                assertEquals("connecting",forward.phase)
                forward.copy(phase="active",address="127.0.0.1:50432").also {
                    PortForwards.update(it)
                    PortForwards.ready(it)
                }
            }
            ui.runOnIdle {
                assertEquals(Intent.ACTION_VIEW,launches.single().action)
                assertEquals("https://127.0.0.1:50432/a%2Fb?q=a%20b#part",launches.single().dataString)
                PortForwards.ready(active)
                generation.value++
            }
            ui.runOnIdle {
                assertEquals(1,launches.size)
                PortForwards.openLink(server,"s",LoopbackLink.parse("http://localhost:4321/next")!!)
            }
            ui.runOnIdle {
                assertEquals(2,launches.size)
                assertEquals("http://127.0.0.1:50432/next",launches.last().dataString)
            }
        } finally {
            ui.runOnIdle {
                PortForwards.cancelApproval()
                PortForwards.dismissLinkNotice()
                PortForwards.items.clear()
                PortForwards.items.addAll(original)
                PortForwards.persist()
            }
        }
    }

    @Test fun portConflictActionsHaveSeparateTouchTargets() {
        val owner=PortForward("dialog-owner","Studio Mac","127.0.0.1",4321,"active",localPort=4321)
        val target=PortForward("dialog-target","Test Server","127.0.0.1",4321,"stopped",localPort=4321)
        val original=PortForwards.conflict
        try {
            ui.runOnIdle {
                PortForwards.items.addAll(listOf(owner,target))
                PortForwards.conflict=ForwardConflict(target.id,owner.id)
            }
            ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {ForwardLinkUi()}}
            val actions=listOf("Choose another port","Stop forward and reuse port","Cancel").map {label->
                ui.onNode(hasText(label) and hasClickAction()).assertIsDisplayed()
            }
            val bounds=actions.map {it.getUnclippedBoundsInRoot()}
            assertTrue(bounds.all {it.bottom-it.top>=48.dp})
            assertTrue(bounds.zipWithNext().all {(above,below)->above.bottom<=below.top})
            actions.last().performClick()
            ui.runOnIdle {
                assertNull(PortForwards.conflict)
                assertTrue(PortForwards.items.single {it.id==owner.id}.running)
            }
        } finally {
            ui.runOnIdle {
                PortForwards.conflict=original
                PortForwards.items.removeAll {it.id==owner.id || it.id==target.id}
            }
        }
    }

    @Test fun readyNoticeOpensAndCopiesTheLinkAndDismissKeepsTheForwardRunning() {
        val original=PortForwards.linkNotice
        val forward=PortForward("preview","Shipyard","127.0.0.1",4321,"active",localPort=4321)
        val url="http://127.0.0.1:4321/status"
        val launches=mutableListOf<Intent>()
        val clipboard=InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(ClipboardManager::class.java)
        var originalClip: android.content.ClipData? = null
        var copied = false
        try {
            ui.runOnIdle {
                PortForwards.items.add(forward)
                PortForwards.linkNotice=ForwardLinkNotice(forward.id,"Shipyard · 4321 → 4321",url)
            }
            ui.setContent {
                val parent=LocalContext.current
                val context=remember(parent) {
                    object : ContextWrapper(parent) {
                        override fun startActivity(intent: Intent) { launches+=intent }
                    }
                }
                CompositionLocalProvider(LocalContext provides context) {
                    ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
                        Surface(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize()) { ForwardLinkUi(Modifier.align(Alignment.BottomEnd)) }
                        }
                    }
                }
            }
            ui.onNodeWithText(forward.target).assertIsDisplayed()
            val actions=listOf("Dismiss forwarding notice","Copy forwarded link","Open forwarded link")
                .map { ui.onNodeWithContentDescription(it).assertIsDisplayed().assertHasClickAction() }
            val bounds=actions.map { it.getUnclippedBoundsInRoot() }
            assertTrue(bounds.all { it.bottom-it.top >= 47.5.dp })
            assertTrue(bounds.zipWithNext().all { (left,right) -> left.right<=right.left })
            actions.last().performClick()
            ui.runOnIdle {
                assertEquals(url, launches.single().dataString)
                originalClip=clipboard.primaryClip
            }
            actions[1].performClick()
            copied=true
            ui.runOnIdle { assertEquals(url, clipboard.primaryClip?.getItemAt(0)?.text?.toString()) }
            ui.waitForIdle()
            val instrumentation=InstrumentationRegistry.getInstrumentation()
            Thread.sleep(300)
            File(instrumentation.targetContext.cacheDir,"forward-notice.png").outputStream().use {instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}
            actions.first().performClick()
            ui.runOnIdle {
                assertNull(PortForwards.linkNotice)
                assertTrue(PortForwards.items.single { it.id==forward.id }.running)
            }
        } finally {
            ui.runOnIdle {
                PortForwards.linkNotice=original
                PortForwards.items.removeAll { it.id==forward.id }
                if (copied) {
                    val clip=originalClip
                    if (clip==null) clipboard.clearPrimaryClip() else clipboard.setPrimaryClip(clip)
                }
            }
        }
    }

    @Test fun failureWrapsAtLargeTextAndKeepsDismissAtTheTrailingEdge() {
        val original=PortForwards.linkNotice
        val error="Could not reach the remote service. Check that it is running on the server before opening the forwarded link."
        val layout=mutableListOf<TextLayoutResult>()
        try {
            ui.runOnIdle { PortForwards.linkNotice=ForwardLinkNotice("unreachable","Shipyard",error=error) }
            ui.setContent {
                val density=LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, fontScale=2f),
                    LocalNoticeFillsWidth provides true,
                ) {
                    MaterialTheme { Box(Modifier.widthIn(max=326.dp)) { ForwardLinkUi() } }
                }
            }
            val title=ui.onNodeWithText("Forwarding failed").assertIsDisplayed().getUnclippedBoundsInRoot()
            val message=ui.onNodeWithText(error).assertIsDisplayed()
            val messageBounds=message.getUnclippedBoundsInRoot()
            message.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layout) }
            assertTrue(layout.single().lineCount>1)
            assertFalse(layout.single().hasVisualOverflow)
            assertEquals(title.left.value,messageBounds.left.value,.6f)
            ui.onNodeWithContentDescription("Open forwarded link").assertDoesNotExist()
            ui.onNodeWithContentDescription("Copy forwarded link").assertDoesNotExist()
            val card=ui.onNodeWithContentDescription("Port forwarding").getUnclippedBoundsInRoot()
            val dismiss=ui.onNodeWithText("Dismiss").assertIsDisplayed().assertHasClickAction().getUnclippedBoundsInRoot()
            assertEquals(8f,(dismiss.top-messageBounds.bottom).value,.6f)
            assertEquals(14f,(card.right-dismiss.right).value,.6f)
            assertEquals(10f,(card.bottom-dismiss.bottom).value,.6f)
            assertTrue(dismiss.bottom-dismiss.top>=47.5.dp)
        } finally {
            ui.runOnIdle { PortForwards.linkNotice=original }
        }
    }
}
