package io.github.r1x1.concertina

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "phone", widthDp = 360, heightDp = 560)
@Preview(name = "large-text", widthDp = 320, heightDp = 580, fontScale = 1.6f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun ProjectFiles() {
    val folder = RemoteListing("/home/al/Projects/Concertina", listOf(
        RemoteItem("android", true), RemoteItem("core", true), RemoteItem("docs", true, true),
        RemoteItem("network", true), RemoteItem("BUILDING.md", false), RemoteItem("README.md", false),
        RemoteItem("Taskfile.yml", false)))
    FilesPreview(folder)
}

@PreviewTest
@Preview(name = "selection", widthDp = 344, heightDp = 380)
@Preview(name = "selection-large", widthDp = 320, heightDp = 460, fontScale = 1.6f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun SelectedFiles() {
    val folder = RemoteListing("C:\\Projects\\Desktop", listOf(
        RemoteItem("designs", true), RemoteItem("release", true),
        RemoteItem("Concertina Android release notes.md", false), RemoteItem("report.pdf", false)))
    FilesPreview(folder) {
        toggle(folder.entries.first())
        toggle(folder.entries.last())
    }
}

@PreviewTest
@Preview(name = "loading", widthDp = 360, heightDp = 560, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun LoadingFolder() {
    FilesPreview(null) { navigate("/home/al/Projects/Concertina/android") }
}

@PreviewTest
@Preview(name = "empty", widthDp = 360, heightDp = 480)
@Composable
fun EmptyFolder() {
    val folder = RemoteListing("/home/al/Downloads", emptyList())
    FilesPreview(folder)
}

@PreviewTest
@Preview(name = "hidden", widthDp = 320, heightDp = 440, fontScale = 1.6f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun HiddenFiles() {
    val folder = RemoteListing("/home/al", listOf(RemoteItem(".config", true)))
    FilesPreview(folder)
}

@PreviewTest
@Preview(name = "no-match", widthDp = 360, heightDp = 330)
@Composable
fun FilteredFiles() {
    val folder = RemoteListing("/home/al/Projects", listOf(RemoteItem("concertina", true)))
    FilesPreview(folder) { filter("app") }
}

@PreviewTest
@Preview(name = "denied", widthDp = 320, heightDp = 420, fontScale = 1.6f)
@Composable
fun UnreadableFolder() {
    val folder = RemoteListing("/root", emptyList(), failure = "Rex doesn’t have permission to read this folder.")
    FilesPreview(folder)
}

@Composable private fun FilesPreview(folder: RemoteListing?, configure: RemoteBrowser.() -> Unit = {}) {
    val browser = remember {
        RemoteBrowser(RemotePane(ServerProfile.Empty, "session", "pane", false), folder).apply(configure)
    }
    PreviewTheme { Column { RemoteFilesContent(browser, true, {}, {}) } }
}

@PreviewTest
@Preview(name = "wide", widthDp = 320, heightDp = 460, fontScale = 1.4f)
@Composable
fun WideTable() {
    val target = FileDownloadTarget(ServerProfile("preview", "Desktop", ""), "session", "pane", "/survey.csv")
    val data = listOf(List(80) { "Question ${it+1}" }, List(80) { "Response ${it+1}" })
    PreviewTheme {
        TableViewer(ViewerFile(target, 2200) {}, remember { PreviewTable(data, 80) }, source = {})
    }
}
