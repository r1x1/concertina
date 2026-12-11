package io.github.r1x1.concertina

import android.graphics.Bitmap
import java.io.File
import androidx.compose.ui.graphics.asAndroidBitmap
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ControlShortcutsTest {
    @get:Rule val ui=createComposeRule()
    private var toggles=0;private val sent=mutableListOf<String>()
    private fun fixture(enabled: Boolean=true,gesture: ControlShortcutGesture=ControlShortcutGesture.HOLD,initiallyActive: Boolean=false,alignment: Alignment=Alignment.BottomCenter) {
        ui.setContent {var active by remember {mutableStateOf(initiallyActive)}
            MaterialTheme {Box(Modifier.safeDrawingPadding().size(320.dp,320.dp).padding(top=40.dp)) {
                ControlDockKey(enabled,active,true,Modifier.align(alignment).size(36.dp),
                    {toggles++;active=!active},{sent+=it},gesture)
            }}
        }
    }
    private fun bounds(description: String)=ui.onNodeWithContentDescription(description).screenBounds()
    private fun touch(action: Int,x: Float,y: Float,down: Long) {
        val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,x,y,0)
        InstrumentationRegistry.getInstrumentation().sendPointerSync(event);event.recycle()
    }
    @Test fun tapStillTogglesCtrlWithoutOpeningThePopup() {
        fixture();ui.onNodeWithContentDescription("Control").performTouchInput {click()}
        ui.onNodeWithContentDescription("Control").assertIsSelected()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertEquals(1,toggles);assertTrue(sent.isEmpty())}
    }
    @Test fun swipingFromModifierKeysScrollsTheToolbarWithoutLatchingThem() {
        lateinit var scroll: androidx.compose.foundation.ScrollState
        var shiftCancelled=false
        ui.setContent {
            scroll=rememberScrollState()
            Row(Modifier.width(180.dp).height(48.dp).horizontalScroll(scroll)) {
                ControlDockKey(true,false,true,Modifier.width(48.dp),{toggles++},{sent+=it})
                ModifierDockKey(ToolbarKey.SHIFT,true,false,Modifier.width(48.dp),{toggles++},{},{shiftCancelled=it})
                Spacer(Modifier.width(240.dp))
            }
        }
        for(description in listOf("Control","Shift")) {
            ui.onNodeWithContentDescription(description).performTouchInput {swipeLeft()}
            ui.runOnIdle {
                assertTrue(scroll.value>0)
                scroll.dispatchRawDelta(-scroll.value.toFloat())
                assertEquals(0,toggles)
                assertTrue(sent.isEmpty())
            }
        }
        ui.runOnIdle {assertTrue(shiftCancelled)}
    }
    @Test fun usingHeldCtrlWithAnotherKeySuppressesTheShortcutPopupAndDoesNotLatch() {
        var ctrl by mutableStateOf(ModifierKeyState())
        ui.setContent {
            ControlDockKey(true, ctrl.active, true, Modifier.size(48.dp), { toggles++ }, { sent += it },
                onPress = { ctrl = ctrl.press() }, onRelease = { ctrl = ctrl.release(it) }, used = ctrl.used)
        }
        ui.mainClock.autoAdvance = false
        val key = ui.onNodeWithContentDescription("Control")
        key.performTouchInput { down(center) }
        ui.runOnIdle {
            assertTrue(ctrl.active)
            ctrl = ctrl.consume()
        }
        ui.mainClock.advanceTimeBy(800)
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        key.performTouchInput { up() }
        ui.runOnIdle {
            assertFalse(ctrl.active)
            assertEquals(0, toggles)
            assertTrue(sent.isEmpty())
        }
    }

    @Test fun holdSlideAndReleaseSendsExactlyOneShortcut() {
        fixture();val start=bounds("Control");val down=SystemClock.uptimeMillis();ui.mainClock.autoAdvance=false
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        ui.mainClock.advanceTimeBy(650);repeat(3){ui.mainClock.advanceTimeByFrame()};ui.waitForIdle()
        ui.onNodeWithContentDescription("Control shortcuts").assertIsDisplayed()
        val target=bounds("Control W")
        touch(MotionEvent.ACTION_MOVE,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control W").assertIsSelected()
        touch(MotionEvent.ACTION_UP,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertEquals(listOf("w"),sent);assertEquals(0,toggles)}
    }
    @Test fun holdStacksDefaultsUpwardFromZDCAndReleasesOnZ() {
        fixture();val start=bounds("Control");val down=SystemClock.uptimeMillis();ui.mainClock.autoAdvance=false
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        ui.mainClock.advanceTimeBy(650);repeat(3){ui.mainClock.advanceTimeByFrame()};ui.waitForIdle()
        val z = bounds("Control Z")
        val d = bounds("Control D")
        val c = bounds("Control C")
        assertTrue(z.right <= d.left && d.right <= c.left)
        assertEquals(z.bottom, d.bottom)
        assertEquals(z.bottom, c.bottom)
        assertTrue(z.bottom < start.top)
        val r = bounds("Control R")
        val a = bounds("Control A")
        assertTrue(r.bottom <= z.top && a.bottom <= r.top && bounds("Control ]").bottom <= a.top)
        touch(MotionEvent.ACTION_MOVE,z.exactCenterX(),z.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control Z").assertIsSelected()
        touch(MotionEvent.ACTION_UP,z.exactCenterX(),z.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertEquals(listOf("z"),sent);assertEquals(0,toggles)}
    }
    @Test fun popupBelowAnEdgeTriggerStillSelectsTheCorrectRow() {
        fixture(alignment=Alignment.TopStart)
        val start=bounds("Control");val down=SystemClock.uptimeMillis();ui.mainClock.autoAdvance=false
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        ui.mainClock.advanceTimeBy(650);repeat(3){ui.mainClock.advanceTimeByFrame()};ui.waitForIdle()
        assertTrue(bounds("Control shortcuts").top>start.bottom)
        assertTrue(bounds("Control Z").bottom <= bounds("Control R").top)
        capture("below-edge")
        val target=bounds("Control W")
        touch(MotionEvent.ACTION_MOVE,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control W").assertIsSelected()
        touch(MotionEvent.ACTION_UP,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.runOnIdle {assertEquals(listOf("w"),sent);assertEquals(0,toggles)}
    }
    private fun capture(name: String) {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        File(context.cacheDir,"control-bubble-$name.png").outputStream().use {
            ui.onNodeWithContentDescription("Control shortcuts").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG,100,it)
        }
    }
    @Test fun releasingOutsideThePopupCancelsWithoutTogglingOrTyping() {
        fixture();val start=bounds("Control");val down=SystemClock.uptimeMillis();ui.mainClock.autoAdvance=false
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        ui.mainClock.advanceTimeBy(650);repeat(3){ui.mainClock.advanceTimeByFrame()};ui.waitForIdle()
        ui.onNodeWithContentDescription("Control shortcuts").assertIsDisplayed()
        touch(MotionEvent.ACTION_UP,start.exactCenterX(),start.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertTrue(sent.isEmpty());assertEquals(0,toggles)}
    }
    @Test fun holdSlideAndReleaseSendsControlRightBracketExactlyOnce() {
        fixture();val start=bounds("Control");val down=SystemClock.uptimeMillis();ui.mainClock.autoAdvance=false
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        ui.mainClock.advanceTimeBy(650);repeat(3){ui.mainClock.advanceTimeByFrame()};ui.waitForIdle()
        val target=bounds("Control ]")
        touch(MotionEvent.ACTION_MOVE,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control ]").assertIsSelected()
        touch(MotionEvent.ACTION_UP,target.exactCenterX(),target.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertEquals(listOf("]"),sent);assertEquals(29,TerminalInput.modified(sent.single(),true,false).single().code);assertEquals(0,toggles)}
    }
    @Test fun releasingInAnEmptyGridCellDoesNotSendAShortcut() {
        fixture();val start=bounds("Control");val down=SystemClock.uptimeMillis();ui.mainClock.autoAdvance=false
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        ui.mainClock.advanceTimeBy(650);repeat(3){ui.mainClock.advanceTimeByFrame()};ui.waitForIdle()
        val last=bounds("Control ]")
        val density=InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val x=last.exactCenterX()+last.width()+4*density
        touch(MotionEvent.ACTION_MOVE,x,last.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        touch(MotionEvent.ACTION_UP,x,last.exactCenterY(),down);ui.mainClock.advanceTimeByFrame()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertTrue(sent.isEmpty());assertEquals(0,toggles)}
    }
    @Test fun readOnlyCtrlCannotOpenOrSendShortcuts() {
        fixture(enabled=false);ui.onNodeWithContentDescription("Control").assertIsNotEnabled().performTouchInput {longClick()}
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertTrue(sent.isEmpty());assertEquals(0,toggles)}
    }
    @Test fun doubleTapOpensPersistentPopupWithoutLeavingCtrlLatchedAndCanSendAShortcut() {
        fixture(gesture=ControlShortcutGesture.DOUBLE_TAP)
        ui.onNodeWithContentDescription("Control").performTouchInput {doubleClick()}
        ui.onNodeWithContentDescription("Control shortcuts").assertIsDisplayed()
        ui.onNodeWithContentDescription("Control").assertIsNotSelected()
        capture("above")
        ui.onNodeWithContentDescription("Control J").performClick()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertEquals(listOf("j"),sent)}
    }
    @Test fun doubleTapModeStillTogglesCtrlImmediatelyOnASingleTap() {
        fixture(gesture=ControlShortcutGesture.DOUBLE_TAP)
        ui.onNodeWithContentDescription("Control").performTouchInput {click()}
        ui.onNodeWithContentDescription("Control").assertIsSelected()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertEquals(1,toggles)}
    }
    @Test fun doubleTapModeDoesNotOpenThePopupOnHold() {
        fixture(gesture=ControlShortcutGesture.DOUBLE_TAP)
        ui.onNodeWithContentDescription("Control").performTouchInput {longClick()}
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.runOnIdle {assertTrue(sent.isEmpty())}
    }
    @Test fun doubleTapPreservesAnAlreadyActiveCtrlModifier() {
        fixture(gesture=ControlShortcutGesture.DOUBLE_TAP,initiallyActive=true)
        ui.onNodeWithContentDescription("Control").performTouchInput {doubleClick()}
        ui.onNodeWithContentDescription("Control shortcuts").assertIsDisplayed()
        ui.onNodeWithContentDescription("Control").assertIsSelected()
        ui.runOnIdle {assertTrue(sent.isEmpty())}
    }
    private fun nativeTapControl() {
        val start=bounds("Control");val down=SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN,start.exactCenterX(),start.exactCenterY(),down)
        SystemClock.sleep(35)
        touch(MotionEvent.ACTION_UP,start.exactCenterX(),start.exactCenterY(),down)
        ui.waitForIdle()
    }
    private fun assertTriggerClosesAndClears(initiallyActive: Boolean) {
        fixture(gesture=ControlShortcutGesture.DOUBLE_TAP,initiallyActive=initiallyActive)
        ui.onNodeWithContentDescription("Control").performTouchInput {doubleClick()}
        ui.onNodeWithContentDescription("Control shortcuts").assertIsDisplayed()
        nativeTapControl()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.onNodeWithContentDescription("Control").assertIsNotSelected()
        ui.runOnIdle {assertEquals(if(initiallyActive) 3 else 2,toggles);assertTrue(sent.isEmpty())}
        nativeTapControl()
        ui.onNodeWithContentDescription("Control").assertIsSelected()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
    }
    @Test fun nativeTriggerTapClosesPopupWithoutSelectingCtrl() {assertTriggerClosesAndClears(false)}
    @Test fun nativeTriggerTapClosesPopupAndClearsPreviouslySelectedCtrl() {assertTriggerClosesAndClears(true)}

    @Test fun nativeOutsideDismissalDoesNotConsumeTheNextCtrlTap() {
        fixture(gesture=ControlShortcutGesture.DOUBLE_TAP)
        ui.onNodeWithContentDescription("Control").performTouchInput {doubleClick()}
        ui.onNodeWithContentDescription("Control shortcuts").assertIsDisplayed()
        val start=bounds("Control");val down=SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN,1f,start.exactCenterY(),down)
        SystemClock.sleep(35)
        touch(MotionEvent.ACTION_UP,1f,start.exactCenterY(),down)
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Control shortcuts").assertDoesNotExist()
        ui.onNodeWithContentDescription("Control").assertIsNotSelected()
        nativeTapControl()
        ui.onNodeWithContentDescription("Control").assertIsSelected()
        ui.runOnIdle {assertEquals(3,toggles);assertTrue(sent.isEmpty())}
    }

}
