package io.github.r1x1.concertina

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.sp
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
@Preview(name = "newest", widthDp = 360, heightDp = 560)
@Preview(name = "newest-large", widthDp = 320, heightDp = 580, fontScale = 1.6f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun NewestFiles() {
    val day = 86_400L
    val folder = RemoteListing("/home/al/Projects/Concertina", listOf(
        RemoteItem("android", true, modified = 1_766_000_000), RemoteItem("docs", true, true, 1_766_000_000 - 9 * day),
        RemoteItem("BUILDING.md", false, modified = 1_766_000_000 - 40 * day),
        RemoteItem("README.md", false, modified = 1_766_000_000 - 2 * day),
        RemoteItem("screenshot.png", false, modified = 1_766_000_000 - day)))
    FilesPreview(folder) {
        sortBy(FileSort.NEWEST)
        toggleFavorite()
    }
}

@PreviewTest
@Preview(name = "menu", widthDp = 360, heightDp = 460)
@Preview(name = "menu-large", widthDp = 320, heightDp = 560, fontScale = 1.6f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun FavoriteFoldersMenu() {
    val browser = remember {
        val settings = RemoteFilesSettings()
        val pane = RemotePane(ServerProfile.Empty, "session", "pane", false)
        for (path in listOf("/home/al/Projects/Concertina", "/var/log", "/")) settings.toggleFavorite(pane, path)
        RemoteBrowser(pane, RemoteListing("/var/log", emptyList()), settings)
    }
    PreviewTheme { Surface { Column { FavoriteFolderActions(browser) {} } } }
}

@PreviewTest
@Preview(name = "sort", widthDp = 280, heightDp = 260)
@Composable
fun SortMenu() {
    val browser = remember {
        RemoteBrowser(RemotePane(ServerProfile.Empty, "session", "pane", false), RemoteListing("/", emptyList()))
            .apply { sortBy(FileSort.NEWEST) }
    }
    PreviewTheme { Surface { Column { SortActions(browser) {} } } }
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

@PreviewTest
@Preview(name = "folio", widthDp = 360, heightDp = 320)
@Preview(name = "sakura", widthDp = 360, heightDp = 320, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun ThemedSourcePreview() {
    val sample = """
        // Render active theme tokens
        fun greet(name: String, count: Int = 3): String {
            val message = "Hello, ${'$'}name"
            return message
        }
    """.trimIndent()
    val text = remember { indexedText(sample, "UTF-8", false) }
    val dark = Configuration.UI_MODE_NIGHT_YES == (LocalContext.current.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
    val context = LocalContext.current
    val theme = remember(context, dark) {
        ThemeCatalog.resolve(ThemeCatalog.load(context), dark = dark, id = if (dark) "sakura" else "folio")
    }
    ConcertinaTheme(theme.dark, theme) {
        Surface {
            SourceRows(
                text = text, mode = TextMode.CODE, list = rememberLazyListState(),
                horizontal = rememberScrollState(),
                style = TextStyle(fontFamily = MonoUi, fontSize = 13.sp, lineHeight = 20.sp),
                wrap = true, numbers = true, highlight = IntRange.EMPTY,
                matches = TextMatches.Empty, hit = null, select = null,
            )
        }
    }
}
