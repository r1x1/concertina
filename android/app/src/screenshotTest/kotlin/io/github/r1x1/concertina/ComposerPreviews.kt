package io.github.r1x1.concertina

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest

private val claude = ProgramIdentity.resolve(listOf("claude"))

private fun writtenDraft() = ComposerDraft().apply {
    field = TextFieldValue("The totals still round down when a discount applies. Compare them with the invoice in the screenshot and add a test for it.")
    files += listOf(DraftFile(Uri.parse("content://a"), "Screenshot_20261221_checkout_totals.png"), DraftFile(Uri.parse("content://b"), "invoice.pdf"))
}

@PreviewTest
@Preview(name = "dark", widthDp = 392, uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "light", widthDp = 392)
@Preview(name = "large-text", widthDp = 320, fontScale = 1.6f)
@Composable
fun PromptTextBox() = PreviewTheme { PromptStates() }

@PreviewTest
@Preview(name = "device-colors", widthDp = 392)
@Composable
fun PromptDeviceColors() {
    Column {
        for (theme in ThemeCatalog.deviceThemes) ConcertinaTheme(theme.dark, theme) {
            Surface { PromptComposer(writtenDraft(), claude, true, true, {}, {}, {}, {}) }
        }
    }
}

@Composable
private fun PromptStates() {
    val sending = ComposerDraft().apply { field = TextFieldValue("Run the tests again"); sending = true }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PromptComposer(ComposerDraft(), claude, true, true, {}, {}, {}, {})
        PromptComposer(writtenDraft(), claude, true, true, {}, {}, {}, {})
        PromptComposer(sending, ProgramIdentity.Terminal, true, false, {}, {}, {}, {})
    }
}
