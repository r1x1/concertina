package io.github.r1x1.concertina
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConnectionChromeTest {
    @get:Rule val ui=createComposeRule()
    @Test fun takeoverNoticeIsContextualAndDisappearsWhenTheOtherOwnerLeaves() {
        val other=mutableStateOf(true);var takes=0
        ui.setContent {MaterialTheme {OtherOwnerNotice("b",other.value,true,67 to 25,{takes++})}}
        ui.mainClock.autoAdvance=false;ui.mainClock.advanceTimeBy(450)
        ui.onNodeWithText("Sized for another screen").assertIsDisplayed()
        ui.onNodeWithText("67×25 · Reflow to fit this phone").assertIsDisplayed()
        ui.onNodeWithText("Take over").performClick();ui.runOnIdle {assertEquals(1,takes);other.value=false}
        ui.mainClock.advanceTimeByFrame();ui.onNodeWithText("Take over").assertDoesNotExist()
    }
    @Test fun cancelledOwnershipNoticeDoesNotResurrectAfterItsDelay() {
        val other=mutableStateOf(true)
        ui.setContent {MaterialTheme {OtherOwnerNotice("b",other.value,true,67 to 25,{})}}
        ui.mainClock.autoAdvance=false;ui.mainClock.advanceTimeBy(100);ui.runOnIdle {other.value=false}
        ui.mainClock.advanceTimeBy(1000);ui.onNodeWithText("Take over").assertDoesNotExist()
    }
    @Test fun reconnectNoticeMakesPausedInputAndRetryExplicit() {
        val online=mutableStateOf<Boolean?>(false);var retries=0
        ui.setContent {MaterialTheme {ConnectionNotice("reconnecting",online.value,{retries++})}}
        ui.onNodeWithText("Waiting for network · input paused").assertIsDisplayed()
        ui.onNodeWithText("Allow local network access").assertDoesNotExist()
        ui.onNodeWithText("Retry now").assertIsNotEnabled()
        ui.runOnIdle {online.value=true}
        ui.onNodeWithText("Reconnecting · input paused").assertIsDisplayed()
        if(android.os.Build.VERSION.SDK_INT>=37) {
            val context=androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val action=ui.onNodeWithText("Allow local network access")
            if(context.checkSelfPermission(android.Manifest.permission.ACCESS_LOCAL_NETWORK)==android.content.pm.PackageManager.PERMISSION_GRANTED)
                action.assertDoesNotExist()
            else action.assertIsDisplayed()
        }
        ui.onNodeWithText("Retry now").performClick();ui.runOnIdle {assertEquals(1,retries)}
    }
}
