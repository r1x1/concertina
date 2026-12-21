package io.github.r1x1.concertina

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "phone-dark", widthDp = 392, uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "large-text", widthDp = 320, fontScale = 1.6f)
@Composable
fun TailscaleDevices() {
    PreviewTheme {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TailscaleDevicePicker(listOf(TailscaleDevice("studio", "studio.tail1234.ts.net", true),
                TailscaleDevice("lab", "lab.tail1234.ts.net", true), TailscaleDevice("attic", "attic.tail1234.ts.net", false)), false) {}
            TailscaleDevicePicker(emptyList(), true) {}
            FontSizeLabel(13.5f)
        }
    }
}
