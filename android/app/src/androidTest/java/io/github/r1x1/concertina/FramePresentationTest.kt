package io.github.r1x1.concertina

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class FramePresentationTest {
    @get:Rule val ui = createComposeRule()

    @Test fun accessibilityReadsOnlyVisibleTerminalCells() {
        val application=ApplicationProvider.getApplicationContext<Application>()
        ui.runOnIdle {
            val cells=listOf(TerminalCell(0,0,"a",-1,0,0,1),TerminalCell(1,0,"🦖",-1,0,16,2),
                TerminalCell(3,0,"b",-1,0,0,1))
            val view=TerminalView(application).apply {screen=TerminalScreen(4,1,null,null,-1,0,cells)}
            assertEquals("a  b",view.createAccessibilityNodeInfo().text.toString())
        }
    }

    @Test fun previewMountsOneRendererAndChromeUpdatesKeepItsFrame() {
        val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
        val application = ApplicationProvider.getApplicationContext<Application>()
        val client = ui.runOnIdle { RexConnection(application, scope, "") }
        val fontSize = mutableStateOf(10f)
        var mounted: TerminalView? = null
        try {
            ui.runOnIdle { client.preview() }
            ui.setContent {
                MaterialTheme {
                    FocusedPane(client, AppState(phase = "preview"), "preview", fontSize.value, false, false, false,
                        { _, _ -> false }, { false }, {}, { mounted = it }, {})
                }
            }
            ui.waitUntil(5000) { mounted?.screen != null }
            val firstView = ui.runOnIdle { mounted!! }
            val frame = ui.runOnIdle { firstView.screen }
            ui.runOnIdle { fontSize.value = 14f }
            ui.runOnIdle {
                assertSame(firstView, mounted)
                assertEquals(frame!!.visibleText(), firstView.createAccessibilityNodeInfo().text.toString())
                assertSame(frame, mounted!!.screen)
                assertFalse(mounted!!.controlled)
            }
        } finally {
            ui.runOnIdle { client.close(); scope.cancel() }
        }
    }

    @Test fun openingAnExistingPaneKeepsPreviewAndLiveTextAtTheSameSize() {
        val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val client = ui.runOnIdle { RexConnection(app, scope, "") }
        val cached = mutableStateOf<TerminalScreen?>(null)
        val fontSize = mutableStateOf(10f)
        var mounted: TerminalView? = null
        try {
            ui.runOnIdle { client.preview() }
            ui.setContent {
                Box(Modifier.size(270.dp, 120.dp).testTag("pane")) {
                    val frame = cached.value
                    if (frame == null) {
                        FocusedPane(client, AppState(phase = "preview"), "preview", fontSize.value, false, false, false,
                            { _, _ -> false }, { false }, {}, { mounted = it }, {})
                    } else {
                        FocusedPanePreview(frame, fontSize.value, hiddenCursorInput = false)
                    }
                }
            }
            fun pixels() = ui.onNodeWithTag("pane").captureToImage().asAndroidBitmap()
            for (size in listOf(10f, 15f)) {
                ui.runOnIdle { fontSize.value = size; cached.value = null }
                ui.waitUntil(5000) { mounted?.screen != null }
                val live = pixels()
                ui.runOnIdle { cached.value = mounted!!.screen!! }
                assertTrue("Cached and live content should align at ${size}sp", live.sameAs(pixels()))
            }
        } finally {
            ui.runOnIdle { client.close(); scope.cancel() }
        }
    }

    @Test fun overlaysKeepTheRendererMountedAndFinalDisposalClearsOnlyThatView() {
        val scope=CoroutineScope(Job()+Dispatchers.Main.immediate)
        val application=ApplicationProvider.getApplicationContext<Application>()
        val client=ui.runOnIdle {RexConnection(application,scope,"")}
        val accepting=mutableStateOf(true)
        val showing=mutableStateOf(true)
        val views=mutableListOf<TerminalView?>()
        try {
            ui.runOnIdle {client.preview()}
            ui.setContent {
                MaterialTheme {
                    if(showing.value) FocusedPane(client,AppState(phase="preview"),"preview",10f,false,accepting.value,false,
                        {_,_->false},{false},{},{views+=it},{})
                }
            }
            ui.waitUntil(5000) {views.lastOrNull()?.screen!=null}
            val renderer=ui.runOnIdle {views.last()!!}

            ui.runOnIdle {accepting.value=false}
            ui.runOnIdle {assertSame(renderer,views.last());assertFalse(renderer.interactive);assertFalse(views.contains(null))}
            ui.runOnIdle {accepting.value=true}
            ui.runOnIdle {assertSame(renderer,views.last());assertTrue(renderer.interactive);assertEquals(1,views.filterNotNull().distinct().size)}

            ui.runOnIdle {showing.value=false}
            ui.waitUntil(5000) {views.lastOrNull()==null}
            ui.runOnIdle {assertEquals(renderer,views.filterNotNull().single())}
        } finally {
            ui.runOnIdle {client.close();scope.cancel()}
        }
    }
}
