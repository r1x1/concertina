package io.github.r1x1.concertina

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "phone", widthDp = 392, heightDp = 640, uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "large-text", widthDp = 320, heightDp = 640, fontScale = 1.6f)
@Composable
fun ShareToTerminal() {
    val studio = ServerProfile("studio", "Studio", "https://studio.example")
    val lab = ServerProfile("lab", "Lab", "https://lab.example")
    val claude = ProgramIdentity.resolve(listOf("claude"))
    val codex = ProgramIdentity.resolve(listOf("codex"))
    fun pane(server: ServerProfile, block: String, title: String, program: ProgramIdentity, directory: String, state: ActivityState? = null) =
        PaneCatalogTarget(server, SessionItem("s", "Main"),
            PaneCatalogEntry("s", block, title, program, title, directory, details = BlockDetails(creator = ShellCreator)), state)
    fun report(block: String, program: ProgramIdentity, time: Long) = ActivityRecord("s", "Main", "w", "Tab", block, "", "", "", "",
        ActivityState.WORKING, "", null, java.time.Instant.ofEpochSecond(time).toString(), program)
    val sources = listOf(
        PaneCatalogSource(studio, listOf(pane(studio, "a", "Checkout totals", claude, "~/src/shop", ActivityState.WORKING),
            pane(studio, "b", "Update the API guide", codex, "~/src/docs"),
            pane(studio, "c", "zsh", ProgramIdentity.Terminal, "~/src/shop")), false, false),
        PaneCatalogSource(lab, listOf(pane(lab, "a", "Review schema change", codex, "~/src/db", ActivityState.BLOCKED),
            pane(lab, "b", "Nightly backup", ProgramIdentity.Terminal, "/var/backups")), false, false))
    val activity = listOf(ActivitySource(studio, true, false, "", false, listOf(report("a", claude, 20))),
        ActivitySource(lab, true, false, "", false, listOf(report("a", codex, 10))))
    PreviewTheme {
        Column {
            SharePickerContent(SharedItems("", listOf(DraftFile(Uri.parse("content://a"), "Screenshot_checkout.png"))),
                sources, activity, false, true) {}
        }
    }
}
