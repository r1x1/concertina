package io.github.r1x1.concertina

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "dark", widthDp = 392, uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "large-text", widthDp = 320, fontScale = 1.6f)
@Composable
fun FindInTerminal() {
    val found = TerminalFind("cart", 31, 9, true, emptyList())
    PreviewTheme {
        Column {
            FindBar(FindText().apply { query = "cart"; wantsFocus = false }, found, {}, {})
            FindBar(FindText().apply { wantsFocus = false }, null, {}, {})
            FindBar(FindText().apply { query = "absent"; wantsFocus = false }, TerminalFind("absent", 0, 0, true, emptyList()), {}, {})
        }
    }
}
