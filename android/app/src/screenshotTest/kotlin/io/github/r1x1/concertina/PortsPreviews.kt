package io.github.r1x1.concertina

import android.content.res.Configuration
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "phone", widthDp = 360)
@Preview(name = "large-text", widthDp = 320, fontScale = 1.7f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun ListeningPorts() {
    val server = ServerProfile("dev", "Studio", "https://studio.example")
    val discovery = PortDiscovery("partial", listOf(
        DetectedPort("127.0.0.1", 3000, "node"),
        DetectedPort("::1", 5173, "vite"),
        DetectedPort("127.0.0.1", 8000, "python"),
    ))
    val route = RexHost("host:build", "Build VM")
    val saved = PortForward("one", server.label, "::1", 5173, "active", serverId = server.id,
        endpoint = server.endpoint, route = route)
    PreviewTheme {
        LazyColumn {
            detectedPorts(discovery, server, listOf(saved), false, {}, {}, {}, route)
        }
    }
}

@PreviewTest
@Preview(name = "phone", widthDp = 360)
@Preview(name = "large-text", widthDp = 320, fontScale = 1.7f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
fun TemporaryPorts() {
    val item = PortForward("1","Studio","localhost",4567,phase = "active",address = "127.0.0.1:4567",
        route = RexHost("vm","Build"),lifetime = ForwardLifetime.CALLBACK)
    PreviewTheme {
        LazyColumn {
            item { TemporaryForwardRow(item) {} }
            item { TemporaryForwardRow(item.copy(host = "::1",port = 8080,lifetime = ForwardLifetime.BROWSER)) {} }
        }
    }
}
