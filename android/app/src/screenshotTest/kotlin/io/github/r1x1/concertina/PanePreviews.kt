package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "activity", widthDp = 320)
@Composable
fun NarrowPaneProgress() {
    PreviewTheme {
        Column {
            for (progress in listOf(null, 64)) {
                val program = ProgramIdentity.Terminal
                val status = progress?.let { PaneTileStatus(ActivityState.WORKING, "Working · $it%", it, true, 0, null) }
                PaneStatusBar("Build", program, status, "connected", true, true, true,
                    directory = "~/app", selectedId = "a", onBrowser = {}, onNewPane = {}, onMenu = {}, onOverview = {},
                    siblings = listOf(PaneSibling("a", "Build", program), PaneSibling("b", "Logs", program)))
            }
        }
    }
}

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

@PreviewTest
@Preview(name = "selection", widthDp = 320)
@Composable
fun PaneMapSelection() {
    val window = WindowItem("tab", "Android", listOf(BlockItem("a", "Build"), BlockItem("b", "Logs")),
        layout = listOf(PanePlacement("a", 0f, 0f, .6f, 1f), PanePlacement("b", .6f, 0f, .4f, 1f)))
    PreviewTheme {
        PaneLayoutMap(window, "b", emptyMap(), emptyMap(), enabled = true, previews = emptyMap()) {}
    }
}

@PreviewTest
@Preview(name = "long-path", widthDp = 360, heightDp = 720)
@Preview(name = "short", widthDp = 360, heightDp = 440)
@Composable
fun ExpandedPaneOverview() {
    val window = WindowItem("tab", "Android", listOf(BlockItem("editor", "Review pane gestures")))
    val path = "~/repos/concertina/android/app/src/main/java/io/github/r1x1/concertina/" +
        "terminal/layout/overview/components/preview/fixtures/large-text/working-directory"
    val state = AppState(phase = "connected", selectedBlock = "editor", directories = mapOf("editor" to path))
    val tab = buildSwipeTabs(listOf(window), state).single()
    val pane = tab.panes.single()
    val status = paneTileStatus(state, null, pane.id, 0)
    val server = ServerProfile("studio", "Studio", "ssh://studio.local")
    PreviewTheme {
        Column {
            PaneStatusBar(
                title = pane.title, program = pane.program, status = status, phase = state.phase,
                networkAvailable = true, ready = true, controlled = true, directory = path,
                onBrowser = {}, onNewPane = {}, onMenu = {}, overviewExpanded = true, onOverview = {},
            )
            PaneBody(Modifier, terminal = {}, overview = {
                PaneOverviewDropdown(expanded = true, onDismiss = {}) {
                    PaneOverviewContent(
                        PaneOverview(tab, pane, "Mobile", state, server, status, null, true, true),
                        window, state.programs, state.titles, null, emptyMap(), onSelect = {}, onDismiss = {},
                    )
                }
            }, toolbar = { Spacer(Modifier.height(144.dp)) })
        }
    }
}
