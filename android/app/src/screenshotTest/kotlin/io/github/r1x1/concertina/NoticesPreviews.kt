package io.github.r1x1.concertina

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "dark", widthDp = 392, uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "light", widthDp = 392)
@Preview(name = "phone", widthDp = 360, uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "narrow", widthDp = 320, uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "large-text", widthDp = 360, fontScale = 1.7f, uiMode = UI_MODE_NIGHT_YES)
@Composable
fun NoticeCards() {
    val file = FileDownloadTarget(ServerProfile("preview", "Desktop", ""), "session", "block", "/portrait.jpg")
    val bytes = 87L * 1024
    val card = Modifier.widthIn(max = 360.dp)
    PreviewTheme {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NoticeSurface(card) {
                SavedFileNoticeContent(file, bytes, onShare = {}, onOpen = {})
            }
            NoticeSurface(card) {
                DownloadNoticeContent(file, 37f / 87, 37L * 1024, bytes, onCancel = {})
            }
            NoticeSurface(card, countdown = { .72f }) {
                NoticeLine("Tab closed", ChromeIcon.TAB, detail = "Workspace") {
                    NoticeAction("Undo", primary = true) {}
                }
            }
            NoticeSurface(card) {
                SavedFileNoticeContent(file.copy(path = "/concertina-release-414fb.jpg"), bytes, onShare = {}, onOpen = {})
            }
        }
    }
}
