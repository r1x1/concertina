package io.github.r1x1.concertina

import android.content.res.Configuration.UI_MODE_NIGHT_YES
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "activity", widthDp = 320)
@Composable
fun NarrowPaneProgress() {
    PreviewTheme {
        Column {
            for (progress in listOf(null, 64)) {
                val program = ProgramIdentity.Terminal
                val status = progress?.let { PaneTileStatus(ActivityState.WORKING, "Working · $it%", it, true, 0, null) }
                PaneStatusBar("Build", program, status, "connected", true, true, true,
                    directory = "~/app", selectedId = "a", onBrowser = {}, onNewTab = {}, onMenu = {}, onOverview = {},
                    siblings = listOf(PaneSibling("a", "Build", program), PaneSibling("b", "Logs", program)))
            }
        }
    }
}

@PreviewTest
@Preview(name = "phone", widthDp = 392)
@Preview(name = "phone-dark", widthDp = 392, uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "wide", widthDp = 640)
@Composable
fun ConnectedPaneHeader() {
    PreviewTheme {
        Column {
            for (expanded in listOf(false, true)) {
                PaneStatusBar(
                    title = "Review tab gestures", program = ProgramIdentity.resolve(listOf("codex")),
                    status = PaneTileStatus(ActivityState.WORKING, "Working", null, true, 0, null),
                    phase = "connected", networkAvailable = true, ready = true, controlled = true,
                    directory = "~/repos/concertina", onBrowser = {}, onNewTab = {}, onMenu = {},
                    overviewExpanded = expanded, onOverview = {},
                )
            }
        }
    }
}

@PreviewTest
@Preview(name = "selection", widthDp = 320)
@Composable
fun PaneMapSelection() {
    val window = WindowItem("tab", "Android", listOf(BlockItem("a", "Build"), BlockItem("b", "Logs")),
        layout = listOf(PanePlacement("a", 0f, 0f, .6f, 1f), PanePlacement("b", .6f, 0f, .4f, 1f)))
    PreviewTheme {
        PaneLayoutMap(window, "b", emptyMap(), emptyMap(), enabled = true, previews = emptyMap()) {}
    }
}

@PreviewTest
@Preview(name = "long-path", widthDp = 360, heightDp = 720)
@Preview(name = "short", widthDp = 360, heightDp = 440)
@Composable
fun ExpandedPaneOverview() {
    val window = WindowItem("tab", "Android", listOf(BlockItem("editor", "Review tab gestures")))
    val path = "~/repos/concertina/android/app/src/main/java/io/github/r1x1/concertina/" +
        "terminal/layout/overview/components/preview/fixtures/large-text/working-directory"
    val state = AppState(phase = "connected", selectedBlock = "editor", directories = mapOf("editor" to path),
        serverInfo = RexServerInfo(version = "1.1.0", apiRevision = 57, negotiatedRevision = 57))
    val tab = buildSwipeTabs(listOf(window), state).single()
    val pane = tab.panes.single()
    val status = paneTileStatus(state, null, pane.id, 0)
    val server = ServerProfile("studio", "Studio", "ssh://studio.local")
    PreviewTheme {
        Column {
            PaneStatusBar(
                title = tab.label, program = pane.program, status = status, phase = state.phase,
                networkAvailable = true, ready = true, controlled = true, directory = path,
                onBrowser = {}, onNewTab = {}, onMenu = {}, overviewExpanded = true, onOverview = {},
            )
            PaneBody(Modifier, terminal = {}, overview = {
                PaneOverviewDropdown(expanded = true, onDismiss = {}) {
                    PaneOverviewContent(
                        PaneOverview(tab, pane, "Mobile", state, server, status, null, true, true),
                        window, state.programs, state.titles, null, emptyMap(), onSelect = {},
                    )
                }
            }, toolbar = { Spacer(Modifier.height(144.dp)) })
        }
    }
}

@PreviewTest
@Preview(name = "switches", widthDp = 320)
@Preview(name = "switches-dark", widthDp = 360, uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "switches-large", widthDp = 320, fontScale = 2f)
@Composable
fun TerminalSwitchIndicators() {
    val session = SwipeSession("studio", "Studio", 1, 4)
    val logs = SwipePane("logs", "Logs", ProgramIdentity.Terminal)
    val build = SwipeTab("build", "Build logs", 2, 5, listOf(logs))
    val panes = listOf("API", "Android", "Worker").map { SwipePane(it, it, ProgramIdentity.Terminal) }
    val tests = SwipeTab("tests", "Tests", 3, 5, panes)
    val split = SwipeNeighbor(panes[1], tests, 1, crossesTab = true, session = session)
    val deploy = SwipeTab("deploy", "Deploy", 0, 3, listOf(logs))
    PreviewTheme {
        Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PaneSwitchPill(SwipeNeighbor(logs, build, 0, true, session), PaneSwitchPhase.ARRIVED)
            PaneSwitchPill(split, PaneSwitchPhase.DRAGGING, direction = 1)
            PaneSwitchPill(split.copy(crossesTab = false), PaneSwitchPhase.ARRIVED)
            PaneSwitchPill(SwipeNeighbor(logs, deploy, 0, true, SwipeSession("infra", "Infra", 2, 4),
                crossesSession = true), PaneSwitchPhase.PENDING)
        }
    }
}

@PreviewTest
@Preview(name = "swipe-midway", widthDp = 360)
@Composable
fun TerminalSwipeCards() {
    val scope = rememberCoroutineScope()
    val pane = SwipePane("logs", "Logs", ProgramIdentity.resolve(listOf("zsh")))
    val tab = SwipeTab("deploy", "Deployment logs", 1, 4, listOf(pane))
    val session = SwipeSession("ops", "Infrastructure", 1, 3)
    PreviewTheme {
        Column {
            for (crossing in listOf(false, true)) {
                val target = SwipeNeighbor(pane, tab, 0, crossesTab = true, session = session, crossesSession = crossing)
                val swipe = remember(crossing) {
                    PaneSwipe(scope).apply {
                        drag("editor", null, target, if (crossing) -174f else -120f, 360, if (crossing) 108f else 56f)
                    }
                }
                val backdrop = if (crossing) Color(LocalTerminalPalette.current.background).copy(alpha = .75f).compositeOver(Color.Black)
                    else MaterialTheme.colorScheme.surfaceContainerHigh
                Box(Modifier.fillMaxWidth().height(260.dp).background(backdrop).clipToBounds()) {
                    Box(Modifier.swipeCard(swipe, swiping = true, isNeighbor = false)) {
                        CrossTabCardPlaceholder(ProgramIdentity.resolve(listOf("nvim")), "Editor")
                    }
                    Box(Modifier.swipeCard(swipe, swiping = true, isNeighbor = true)) {
                        CrossTabCardPlaceholder(pane.program, tab.label)
                    }
                    Box(Modifier.align(Alignment.TopCenter).padding(top = 12.dp)) {
                        PaneSwitchPill(target, PaneSwitchPhase.DRAGGING, direction = 1)
                    }
                }
            }
        }
    }
}

@PreviewTest
@Preview(name = "restore", widthDp = 360, heightDp = 540, uiMode = UI_MODE_NIGHT_YES)
@Composable
fun BriefPaneRestore() {
    PreviewTheme {
        val palette = LocalTerminalPalette.current
        Column {
            for (restoring in listOf(false, true)) {
                Column(Modifier.weight(1f)) {
                    PaneStatusBar("concertina", ProgramIdentity.Terminal, null, if (restoring) "paused" else "connected",
                        true, !restoring, !restoring, directory = "~/repos/concertina", onBrowser = {}, onNewTab = {},
                        onMenu = if (restoring) null else ({}), onOverview = if (restoring) null else ({}), restoring = restoring)
                    PaneBody(Modifier, restoring, terminal = {
                        Text("$ git status\nOn branch main\n\nworking tree clean\n\n$ ▉",
                            Modifier.fillMaxSize().background(Color(palette.background)).padding(6.dp),
                            color = Color(palette.foreground), fontFamily = MonoUi)
                    }, overview = {}, toolbar = {
                        Row(Modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 6.dp)
                            .toolbarRow(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (label in listOf("Esc", "Tab", "Ctrl", "Enter", "Fn")) {
                                DockKey(label, !restoring, modifier = Modifier.weight(1f).fillMaxHeight(), readable = true) {}
                            }
                        }
                    })
                }
            }
        }
    }
}

@PreviewTest
@Preview(name = "phone", widthDp = 392, uiMode = UI_MODE_NIGHT_YES)
@Preview(name = "large-text", widthDp = 320, fontScale = 2f)
@Composable
fun RecoveryHeaderTransition() {
    val pane = RecoveryPane(RecoveryKind.COLD, "Studio", "Atlas", "Shell", "~/src/atlas", 0L, 0L, false, "")
    PreviewTheme {
        Column {
            RecoveryHeader(pane, onWorkspace = {})
            RecoveryHeader(pane.copy(kind = RecoveryKind.RECONNECTING), onWorkspace = {})
            PaneStatusBar(pane.title, ProgramIdentity.Terminal, null, "connected", true, true, true,
                directory = pane.directory, onBrowser = {}, onNewTab = {}, onMenu = {}, onOverview = {})
        }
    }
}

@PreviewTest
@Preview(name = "light", widthDp = 360, heightDp = 640)
@Preview(name = "dark", widthDp = 360, heightDp = 640, uiMode = UI_MODE_NIGHT_YES)
@Composable
fun ConnectingRecoveryScreen() {
    val pane = RecoveryPane(RecoveryKind.COLD, "Studio", "Atlas", "Shell", "~/src/atlas", 0L, 0L, false, "")
    PreviewTheme {
        RecoveryScreen(pane, null, 14f, {}, {}, {})
    }
}

@PreviewTest
@Preview(name = "offline", widthDp = 320, heightDp = 568, fontScale = 1.3f)
@Composable
fun OfflineRecoveryScreen() {
    val pane = RecoveryPane(RecoveryKind.SERVER_OFFLINE, "Studio", "Atlas", "Shell", "", 0L, 0L, false, "")
    PreviewTheme {
        RecoveryScreen(pane, null, 14f, {}, {}, {})
    }
}

@PreviewTest
@Preview(name = "sakura", widthDp = 360, heightDp = 640, uiMode = UI_MODE_NIGHT_YES)
@Composable
fun ThemedRecoverySheet() {
    val context = LocalContext.current
    val theme = remember(context) {
        ThemeCatalog.resolve(ThemeCatalog.load(context), dark = true, id = "sakura")
    }
    val pane = RecoveryPane(
        RecoveryKind.ERROR, "Studio", "Atlas", "Build", "~/repos/concertina",
        lastUpdate = 1_700_000_000_000L, retryAt = 0L,
        uncertain = false, error = "Couldn’t reach Studio.",
    )
    val frame = TerminalScreen(40, 12, null, null, -1, 0, emptyList())
    ConcertinaTheme(theme.dark, theme) {
        RecoveryScreen(pane, frame, 14f, {}, {}, {})
    }
}

@PreviewTest
@Preview(name = "plugin-down", widthDp = 360, heightDp = 380)
@Composable
fun UnavailablePane() {
    PreviewTheme {
        BlockPlaceholder(BlockItem("preview", "Logs", BlockDetails(
            creator = "example.tools", flavor = "example.tools.logs",
            host = "host:build", hostLabel = "Build runner", state = "unavailable",
            reason = "plugin_crashed", message = "The log viewer stopped responding.",
        ))) {}
    }
}

@PreviewTest
@Preview(name = "plugin-updating", widthDp = 320, heightDp = 400, fontScale = 1.3f)
@Composable
fun RestartingPane() {
    PreviewTheme {
        BlockPlaceholder(BlockItem("preview", "Logs", BlockDetails(
            creator = "example.tools", flavor = "example.tools.logs",
            state = "starting", reason = "plugin_restarting", message = "The log viewer is restarting.",
            plugin = RexPlugin("Log viewer", updatePending = true),
        ))) {}
    }
}
