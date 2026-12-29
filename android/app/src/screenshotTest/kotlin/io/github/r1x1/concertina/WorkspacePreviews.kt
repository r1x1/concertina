package io.github.r1x1.concertina

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "disabled", widthDp = 320)
@Preview(name = "large-text", widthDp = 320, fontScale = 1.5f)
@Composable
fun DisabledServer() {
    PreviewTheme {
        val server = ServerProfile("studio", "Studio", "https://studio.example", enabled = false)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ServerSectionHeader(
                server = server, connection = ServerStatus(), waitingForNetwork = false, incomplete = false,
                expanded = false, sessionCount = 0, activity = "", activityState = ActivityState.IDLE,
                activityProgress = null, activityPulsing = false, onToggle = {}, onNewSession = null,
                onConnect = null, onEdit = {}, modifier = Modifier.width(272.dp),
            )
            ServerDrawerRow(server, ServerStatus(), selected = false, unread = false, working = false,
                onSelect = {}, onEdit = {})
            ServerNetworkStatusCard(server.label, ServerNetworkRoute.PHONE, connected = false, enabled = false)
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ServerEnabledRow(saved = true, checked = true, busy = false) {}
                ServerEnabledRow(saved = true, checked = false, busy = false) {}
                ServerEnabledRow(saved = false, checked = false, busy = false) {}
            }
        }
    }
}

@PreviewTest
@Preview(name = "incomplete", widthDp = 272)
@Preview(name = "large-text", widthDp = 272, fontScale = 1.5f)
@Composable
fun WorkspaceFeedback() {
    PreviewTheme {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ServerSectionHeader(
                server = ServerProfile("preview", "Desktop", ""), connection = ServerStatus("connected"),
                waitingForNetwork = false, incomplete = true, expanded = true, sessionCount = 2,
                activity = "", activityState = ActivityState.IDLE, activityProgress = null, activityPulsing = false,
                onToggle = {}, onNewSession = {}, onConnect = null, onEdit = null,
            )
            NoticeSurface(Modifier.fillMaxWidth()) {
                NoticeLine("That terminal is unavailable.", error = true) {
                    NoticeAction("Refresh", primary = true) {}
                }
            }
        }
    }
}

@PreviewTest
@Preview(name = "retry", widthDp = 272, fontScale = 1.25f)
@Composable
fun WorkspaceRetry() {
    PreviewTheme {
        Column {
            for (status in listOf(ServerStatus("reconnecting", retryAtMs = 9000), ServerStatus("offline"))) {
                ServerSectionHeader(
                    server = ServerProfile("preview", "Studio", "https://studio"), connection = status,
                    waitingForNetwork = false, incomplete = false, expanded = true, sessionCount = 0,
                    activity = "", activityState = ActivityState.IDLE, activityProgress = null, activityPulsing = false,
                    onToggle = {}, onNewSession = null, onConnect = {}, onEdit = null,
                )
            }
        }
    }
}

@PreviewTest
@Preview(name = "sidebar", widthDp = 272)
@Composable
fun WorkspaceBranches() {
    PreviewTheme {
        Column(Modifier.padding(12.dp)) {
            WorkspaceSearch(query = "", onQuery = {}, enabled = true)
            Spacer(Modifier.height(8.dp))
            val idle = PaneTileStatus(null, "", null, false, 0, null)
            val codex = ProgramIdentity.resolve(listOf("codex"))
            WorkspacePaneRow(codex.tabTitle("Tab A", "shell", 1, "Review PR"), codex, idle.copy(
                state = ActivityState.WORKING, label = "Working", busy = true),
                "~/mobile", true, null, true, {}, Modifier.padding(start = 24.dp))
            WorkspacePaneRow("zsh", ProgramIdentity.Terminal, idle, "~/rex", false, null, true, {},
                Modifier.padding(start = 24.dp))
            WorkspaceTabHeader(ProgramIdentity.tabDisplayTitle("Window Feed", 3, null), 2, SessionRowStatus(), false, true, true, {}, {}, {}, {})
            WorkspacePaneBranch(true) {
                Column(Modifier.padding(start = 40.dp)) {
                    WorkspacePaneRow(codex.paneTitle("Codex", "Review PR"), codex, idle, "~/mobile", false, null, true, {})
                    WorkspacePaneRow("Logs", ProgramIdentity.Terminal, idle, "~/mobile", false, null, true, {})
                }
            }
        }
    }
}

@PreviewTest
@Preview(name = "moveTab", widthDp = 312)
@Composable
fun MoveTabPreview() {
    PreviewTheme {
        Box(Modifier.padding(24.dp)) {
            MoveTabChoices("Android build", listOf(SessionItem("1", "Development"),
                SessionItem("2", "Release"), SessionItem("3", "Documentation")),
                active = true, choice = "2", rejected = false,
                placements = listOf(PaneCatalogTab("2", "checks", "Release checks")), before = "checks", onSelect = {})
        }
    }
}

@PreviewTest
@Preview(name = "new-pane", widthDp = 320)
@Composable
fun NewPanePreview() {
    val directory = RexOption("cwd", "string")
    val choices = RexCatalog(hosts = listOf(RexHost("one", "Build runner")),
        flavors = listOf(RexFlavor(ShellFlavor, "Shell", listOf(directory)), RexFlavor("logs.stream", "Logs")))
    PreviewTheme {
        androidx.compose.foundation.layout.Column(Modifier.padding(20.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
            BlockLaunchFields(choices, "Studio", "one", ShellFlavor, mapOf("cwd" to "~/projects"),
                {}, {}, { _, _ -> })
        }
    }
}

@PreviewTest
@Preview(name = "shells", widthDp = 280)
@Composable
fun NewTabShells() {
    PreviewTheme {
        Column { WindowsShellItems(WindowsShell.POWERSHELL_ADMIN) {} }
    }
}
