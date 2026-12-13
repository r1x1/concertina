package io.github.r1x1.concertina

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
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
    val browser = RemoteBrowser(RemotePane(ServerProfile.Empty, "session", "pane", false), folder)
    PreviewTheme { Column { RemoteFilesContent(browser, true, {}, {}) } }
}

@PreviewTest
@Preview(name = "selection", widthDp = 344, heightDp = 380)
@Preview(name = "selection-large", widthDp = 320, heightDp = 460, fontScale = 1.6f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun SelectedFiles() {
    val folder = RemoteListing("C:\\Projects\\Desktop", listOf(
        RemoteItem("designs", true), RemoteItem("release", true),
        RemoteItem("Concertina Android release notes.md", false), RemoteItem("report.pdf", false)))
    val browser = RemoteBrowser(RemotePane(ServerProfile.Empty, "session", "pane", false), folder)
    browser.toggle(folder.entries.first())
    browser.toggle(folder.entries.last())
    PreviewTheme { Column { RemoteFilesContent(browser, true, {}, {}) } }
}

@PreviewTest
@Preview(name = "loading", widthDp = 360, heightDp = 560, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun LoadingFolder() {
    val browser = RemoteBrowser(RemotePane(ServerProfile.Empty, "session", "pane", false))
    browser.navigate("/home/al/Projects/Concertina/android")
    PreviewTheme { Column { RemoteFilesContent(browser, true, {}, {}) } }
}
