package io.github.r1x1.concertina

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

class FloatingShadowTest {
    @get:Rule val ui = createComposeRule()

    @Test fun speechBubbleCastsAShadowOutsideItsBoundsDuringTheFade() {
        ui.mainClock.autoAdvance = false
        ui.setContent {
            MaterialTheme {
                Box(Modifier.size(180.dp, 128.dp).background(Color.White).testTag("backdrop"),
                    contentAlignment = Alignment.Center) {
                    SpeechBubble(rememberSpeechBubblePositioner(),
                        Modifier.size(112.dp, 72.dp).testTag("bubble")) {}
                }
            }
        }
        val backdrop = ui.onNodeWithTag("backdrop")
        val bubble = ui.onNodeWithTag("bubble").assertWidthIsEqualTo(112.dp).assertHeightIsEqualTo(72.dp)
        val bounds = bubble.fetchSemanticsNode().boundsInRoot
        val origin = backdrop.fetchSemanticsNode().boundsInRoot.topLeft
        val side = with(ui.density) { 1.dp.roundToPx() }
        val x = (bounds.left - origin.x).roundToInt() - side
        val y = (bounds.center.y - origin.y).roundToInt()
        fun shadowRed() = backdrop.captureToImage().toPixelMap()[x, y].red

        ui.mainClock.advanceTimeBy(80)
        val entering = shadowRed()
        ui.mainClock.advanceTimeBy(FeedbackMillis.toLong())
        val settled = shadowRed()
        assertTrue("The fade includes the shadow outside the bubble ($entering)", entering < .99f)
        assertTrue("The shadow gets stronger as the bubble appears ($entering to $settled)", settled < entering)
    }
}
