package io.github.r1x1.concertina

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.tools.screenshot.PreviewTest

@Composable private fun Output(text: String) = Text(text, Modifier.fillMaxSize()
    .background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(8.dp), fontFamily = FontFamily.Monospace, fontSize = 11.sp)

@PreviewTest
@Preview(name = "tablet", widthDp = 1100, heightDp = 640, uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "tablet-light", widthDp = 1100, heightDp = 640)
@Composable
fun PinnedWorkspace() {
    val claude = ProgramIdentity.resolve(listOf("claude"))
    val working = PaneTileStatus(ActivityState.WORKING, "Working", null, true, 0, null)
    val siblings = listOf(
        PaneSibling("a", "Checkout totals", claude, working),
        PaneSibling("b", "bun run dev", ProgramIdentity.Terminal),
        PaneSibling("c", "bun test --watch", ProgramIdentity.Terminal))
    val tiles = listOf(PanePlacement("a", 0f, 0f, .5f, 1f), PanePlacement("b", .5f, 0f, .5f, .5f), PanePlacement("c", .5f, .5f, .5f, .5f))
    PreviewTheme {
        WorkspaceDrawer(open = false, gesturesEnabled = false, onOpen = {}, pinned = true, pane = {
            PaneStatusBar("Checkout totals", claude, working, "connected", true, true, true, directory = "~/src/shop",
                onBrowser = {}, onNewTab = {}, onMenu = {}, onOverview = {})
            Box(Modifier.weight(1f)) {
                PaneTileLayout(tiles, "a", siblings, {}, live = { Output("Reading src/cart/totals.ts") }) { id ->
                    Output(if (id == "b") "Ready on http://localhost:5173" else "12 pass, 0 fail")
                }
            }
        }) { _ ->
            Column(Modifier.padding(vertical = 8.dp)) {
                for (pane in siblings) WorkspacePaneRow(pane.title, pane.program, pane.status ?: PaneTileStatus(null, "", null, false, 0, null),
                    "~/src/shop", pane.id == "a", null, true, {}, Modifier.padding(horizontal = 8.dp))
            }
        }
    }
}
