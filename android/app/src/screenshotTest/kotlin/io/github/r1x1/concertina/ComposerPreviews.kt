package io.github.r1x1.concertina

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest

private val claude = ProgramIdentity.resolve(listOf("claude"))

private fun writtenDraft() = ComposerDraft().apply {
    field = TextFieldValue("The totals still round down when a discount applies. Compare them with the invoice in the screenshot and add a test for it.")
    files += listOf(DraftFile(Uri.parse("content://a"), "Screenshot_20261221_checkout_totals.png", image = true), DraftFile(Uri.parse("content://b"), "invoice.pdf"))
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

@PreviewTest
@Preview(name = "dark", widthDp = 392, uiMode = UI_MODE_NIGHT_YES)
@Composable
fun PromptAttachments() = PreviewTheme {
    val picture = ImageBitmap(80, 160).also { image ->
        Canvas(image).run {
            drawRect(0f, 0f, 80f, 160f, Paint().apply { color = Color(0xfff4f1ea) })
            drawRect(8f, 50f, 72f, 62f, Paint().apply { color = Color(0xffb65f42) })
            for (line in 0..2) drawRect(8f, 74f + line * 14, 60f - line * 12, 80f + line * 14, Paint().apply { color = Color(0xff8c8a84) })
        }
    }
    Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ComposerFile(DraftFile(Uri.parse("content://a"), "Checkout.png", image = true), picture, enabled = true) {}
        ComposerFile(DraftFile(Uri.parse("content://b"), "invoice.pdf"), null, enabled = false) {}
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
