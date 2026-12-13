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
    private fun pane(kind: RecoveryKind) = RecoveryPane(
        kind, "Studio", "Atlas", "Shell", "~/src/atlas", 1000L, 0L, false, "",
    )

    @Test fun pausedPaneOffersRetryOnlyWhileAnAttemptIsScheduled() {
        var state by mutableStateOf(pane(RecoveryKind.OFFLINE))
        var retries = 0
        var workspace = 0
        ui.setContent { MaterialTheme {
            RecoveryScreen(state, null, 14f, { workspace++ }, { retries++ }, {})
        } }
        ui.onNodeWithText("Waiting for network").assertIsDisplayed()
        ui.onNodeWithText("Input paused").assertIsDisplayed()
        ui.onNodeWithText("Allow local network access").assertDoesNotExist()
        ui.onNodeWithText("Retry now").assertDoesNotExist()
        ui.onNodeWithText("Workspace").performClick()
        ui.runOnIdle {
            assertEquals(1, workspace)
            state = pane(RecoveryKind.RECONNECTING).copy(retryAt = System.currentTimeMillis() + 15000)
        }
        ui.onNodeWithText("Reconnecting to Studio").assertIsDisplayed()
        ui.onNodeWithText("Retry now").performClick()
        ui.runOnIdle { assertEquals(1, retries); state = state.copy(uncertain = true) }
        ui.onNodeWithText("Your last input may have reached Studio. It won’t be resent.").assertIsDisplayed()
        ui.onNodeWithText("Reconnect").performClick()
        ui.runOnIdle { assertEquals(2, retries); state = state.copy(retryAt = 0) }
        ui.onNodeWithText("Trying to reach the server now…").assertIsDisplayed()
        ui.onNodeWithText("Reconnect").assertDoesNotExist()
    }

    @Test fun returningToTheSamePaneStartsCompactThenExpandsWithoutAnInputSurface() {
        val frame = TerminalScreen(80, 24, 2, 3, -1, 0, emptyList())
        ui.mainClock.autoAdvance = false
        ui.setContent { MaterialTheme {
            RecoveryScreen(pane(RecoveryKind.RESTORING), frame, 14f, {}, {}, {})
        } }
        ui.mainClock.advanceTimeBy(150)
        ui.onNodeWithText("Restoring Atlas…").assertIsDisplayed()
        ui.onNodeWithText("Last update", substring = true).assertIsDisplayed()
        ui.onNode(hasSetTextAction()).assertDoesNotExist()
        ui.mainClock.advanceTimeBy(450)
        ui.onNodeWithText("Reconnecting to Studio").assertIsDisplayed()
        ui.onNodeWithText("Retry now").assertDoesNotExist()
        ui.onNodeWithText("Workspace").assertIsDisplayed()
    }

    @Test fun coldStartEndedAndNewSessionKeepThePreviousPaneHidden() {
        var state by mutableStateOf(pane(RecoveryKind.COLD))
        val frame = TerminalScreen(80, 24, 2, 3, -1, 0, emptyList())
        ui.setContent { MaterialTheme {
            RecoveryScreen(state, frame, 14f, {}, {}, { state = pane(RecoveryKind.NEW_SESSION) })
        } }
        ui.onNodeWithText("Connecting to Studio").assertIsDisplayed()
        ui.onNodeWithText("Opening your last session, Atlas.").assertIsDisplayed()
        ui.onNodeWithText("Last update", substring = true).assertDoesNotExist()
        ui.runOnIdle { state = pane(RecoveryKind.ENDED) }
        ui.onNodeWithText("Input off").assertIsDisplayed()
        ui.onNodeWithText("New session").performClick()
        ui.onNodeWithText("Starting a session").assertIsDisplayed()
        ui.onNodeWithText("Atlas", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Last update", substring = true).assertDoesNotExist()
    }

    @Test fun unconfirmedInputWarningStaysUntilDismissed() {
        var show by mutableStateOf(true)
        ui.setContent { MaterialTheme {
            if (show) UnconfirmedInputNotice { show = false } else ConnectionBadge(true)
        } }
        ui.mainClock.advanceTimeBy(15000)
        ui.onNodeWithText("Last input unconfirmed").assertIsDisplayed()
        ui.onNodeWithContentDescription("Dismiss").performClick()
        ui.onNodeWithText("Last input unconfirmed").assertDoesNotExist()
        ui.onNodeWithText("Connected").assertIsDisplayed()
    }
}
