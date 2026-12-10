package io.github.r1x1.concertina

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class ForwardNoticeUiTest {
    @get:Rule val ui=createComposeRule()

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

    @Test fun readyNoticeKeepsActionsCompactAndDismisses() {
        val original=PortForwards.linkNotice
        try {
            ui.runOnIdle {PortForwards.linkNotice=ForwardLinkNotice("preview","Shipyard · 4321 → 4321","http://127.0.0.1:4321/")}
            ui.setContent {ConcertinaTheme(false,ThemeCatalog.defaults[1]) {Surface(Modifier.fillMaxSize()) {Box(Modifier.fillMaxSize()) {ForwardLinkUi(Modifier.align(Alignment.BottomEnd))}}}}
            ui.onNodeWithContentDescription("Open forwarded link").assertIsDisplayed()
            ui.onNodeWithContentDescription("Copy forwarded link").assertIsDisplayed()
            val bounds=ui.onNodeWithContentDescription("Open forwarded link").getUnclippedBoundsInRoot()
            val open=ui.onNodeWithContentDescription("Copy forwarded link").getUnclippedBoundsInRoot()
            assertTrue("Notice fits in two compact rows",open.bottom.value-bounds.top.value<72f)
            ui.waitForIdle()
            val instrumentation=InstrumentationRegistry.getInstrumentation()
            Thread.sleep(300)
            File(instrumentation.targetContext.cacheDir,"forward-notice.png").outputStream().use {instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}
            ui.onNodeWithContentDescription("Dismiss forwarding notice").performClick()
            ui.runOnIdle {assertNull(PortForwards.linkNotice)}
        } finally {ui.runOnIdle {PortForwards.linkNotice=original}}
    }
}
