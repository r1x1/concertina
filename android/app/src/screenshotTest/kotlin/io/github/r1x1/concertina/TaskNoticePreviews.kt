package io.github.r1x1.concertina

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "phone", widthDp = 392, uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "large-text", widthDp = 320, fontScale = 1.6f)
@Composable
fun WaitingElsewhere() {
    val codex = ProgramIdentity.resolve(listOf("codex"))
    val claude = ProgramIdentity.resolve(listOf("claude"))
    val asked = WaitingTask(ServerProfile("lab", "Lab", "https://lab.example"), ActivityRecord("s", "Database", "w", "Migrations",
        "b", "", "", "Review schema change", "Apply it?", ActivityState.BLOCKED, "question", null, "", codex))
    val failed = asked.copy(record = asked.record.copy(state = ActivityState.ERROR, title = "Nightly backup", program = ProgramIdentity.Terminal))
    PreviewTheme {
        Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (others in listOf(OtherTasks(1, ActivityState.BLOCKED), OtherTasks(12, ActivityState.ERROR), OtherTasks(3, ActivityState.DONE))) {
                PaneStatusBar("Checkout totals", claude, PaneTileStatus(ActivityState.WORKING, "Working", null, true, 0, null),
                    "connected", true, true, true, directory = "~/src/shop", onBrowser = {}, onNewTab = {}, onMenu = {},
                    onOverview = {}, others = others)
            }
            for ((task, count) in listOf(asked to 1, failed to 1, asked to 3)) {
                NoticeSurface(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) { WaitingTaskLine(task, count, {}, {}) }
            }
        }
    }
}
