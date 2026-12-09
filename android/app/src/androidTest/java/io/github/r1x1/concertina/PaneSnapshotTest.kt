package io.github.r1x1.concertina

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PaneSnapshotTest {
    @get:Rule val ui=createComposeRule()
    @Test fun thumbnailsHonorTheThemeAndConcealedTerminalText() {
        val attrs=128 or 256
        val frame=TerminalScreen(28,1,null,null,-1,0,emptyList())
        val cell=TerminalCell(0,0,"X",-1,0,attrs,1)
        val cells=mutableStateOf(emptyList<TerminalCell>())
        ui.setContent {
            ConcertinaTheme(false,ThemeCatalog.defaults[1]) {
                Box(Modifier.size(224.dp,48.dp).testTag("snapshot")) {
                    PaneSnapshot(frame.copy(cells=cells.value,lines=listOf(cells.value)))
                }
            }
        }
        fun snapshot()=ui.onNodeWithTag("snapshot").captureToImage().asAndroidBitmap()
        val blank=snapshot()
        assertEquals(TerminalPalette.Light.background,blank.getPixel(0,0))
        ui.runOnIdle {cells.value=listOf(cell.copy(attributes=attrs or 16))}
        assertTrue(blank.sameAs(snapshot()))
        ui.runOnIdle {cells.value=listOf(cell)}
        assertFalse(blank.sameAs(snapshot()))
    }

}
