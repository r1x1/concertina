package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "sidebar", widthDp = 272)
@Composable
fun WorkspaceBranches() {
    PreviewTheme {
        Column(Modifier.padding(12.dp)) {
            WorkspaceSearch(query = "", onQuery = {}, enabled = true)
            for (tab in listOf("Android", "Release")) {
                val expanded = tab == "Android"
                Row(Modifier.height(48.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkspaceDisclosure(expanded, androidx.compose.material3.LocalContentColor.current)
                    Text(tab)
                }
                WorkspacePaneBranch(expanded) {
                    Column(Modifier.padding(start = 24.dp)) {
                        for (pane in listOf("Build", "Logs")) WorkspacePaneRow(
                            pane, ProgramIdentity.Terminal, PaneTileStatus(null, "", null, false, 0, null),
                            "~/mobile", pane == "Build", null, true, {},
                        )
                    }
                }
            }
        }
    }
}

@PreviewTest
@Preview(name = "moveTab", widthDp = 312)
@Composable
fun MoveTabPreview() {
    PreviewTheme {
        Box(Modifier.padding(24.dp)) {
            MoveTabChoices("Android build", listOf(SessionItem("1", "Development"),
                SessionItem("2", "Release"), SessionItem("3", "Documentation")),
                active = true, choice = "2", rejected = false, onSelect = {})
        }
    }
}
