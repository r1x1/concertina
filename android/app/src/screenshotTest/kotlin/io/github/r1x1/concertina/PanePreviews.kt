package io.github.r1x1.concertina

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "phone", widthDp = 392)
@Preview(name = "wide", widthDp = 640)
@Composable
fun ConnectedPaneHeader() {
    PreviewTheme {
        PaneStatusBar(
            title = "Review pane gestures", program = ProgramIdentity.Terminal, status = null,
            phase = "connected", networkAvailable = true, ready = true, controlled = true,
            directory = "~/repos/concertina", onBrowser = {}, onNewPane = {}, onMenu = {}, onOverview = {},
        )
    }
}
