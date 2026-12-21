package io.github.r1x1.concertina

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.pressBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class PaneOverviewDropdownTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val path = "/home/anon/repos/concertina"
    private val window = WindowItem("android", "Android", listOf(
        BlockItem("code", "concertina"), BlockItem("shell", "Shell"), BlockItem("logs", "Logs"),
    ), listOf(
        PanePlacement("code", 0f, 0f, .58f, 1f),
        PanePlacement("shell", .58f, 0f, .42f, .5f),
        PanePlacement("logs", .58f, .5f, .42f, .5f),
    ))
    private val server = ServerProfile("s","Studio","ssh://dev@studio.local")
    private val programs = mapOf("code" to ProgramIdentity.resolve(listOf("codex")),
        "shell" to ProgramIdentity.resolve(listOf("zsh")), "logs" to ProgramIdentity.resolve(listOf("tail")))
    private val record = ActivityRecord("mobile","Mobile","android","Android","code","concertina","build",
        "Build","Running Android tests",ActivityState.WORKING,"",68,"2026-01-01T13:31:00Z",programs.getValue("code"))
    private val frame = TerminalScreen(54, 36, 0, 0, -1, 0, List(34) { row ->
        List(10 + row * 13 % 39) { col ->
            TerminalCell(col, row, if (col % 9 == 8) " " else "x",
                TerminalPalette.Dark.ansi[2 + (row + col / 9) % 6], 0, 0, 1)
        }
    }.flatten(), TerminalScroll(1320,1284,36))

    private fun show(compact: Boolean = false, directory: String = path, toolbarHeight: Int = 0, window: WindowItem = this.window) {
        ui.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, if (compact) 1.5f else 1f)) {
                ConcertinaTheme(!compact, ThemeCatalog.defaults[if (compact) 1 else 0]) {
                    Surface {
                        Column(Modifier.size(if (compact) 320.dp else 390.dp, if (compact) 428.dp else 760.dp)) {
                            var selected by remember { mutableStateOf("code") }
                            var open by remember { mutableStateOf(false) }
                            val state = AppState(phase="connected", selectedSession="mobile", selectedBlock=selected,
                                programs=programs, titles=mapOf("code" to "Review pane gestures"),
                                directories=mapOf("code" to directory, "shell" to "/tmp"),
                                windows=listOf(window),
                                serverInfo=RexServerInfo("1.1.0","linux_amd64",57, negotiatedRevision=48))
                            val tab = buildSwipeTabs(listOf(window),state).single()
                            val pane = tab.panes.first { it.id == selected }
                            val activity = record.takeIf { it.block == selected }
                            val status = paneTileStatus(state,activity,selected,0)
                            PaneStatusBar(
                                title=pane.title, program=pane.program, status=status, phase=state.phase,
                                networkAvailable=true, ready=true, controlled=true, selectedId=selected,
                                siblings=tab.panes.map { PaneSibling(it.id,it.title,it.program) },
                                directory=state.directories[selected].orEmpty(), onBrowser={}, onNewTab={}, onMenu={},
                                modifier=Modifier.testTag("header"), overviewExpanded=open, onOverview={ open=!open },
                            )
                            PaneBody(Modifier, terminal = {
                                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("viewport"))
                            }, overview = {
                                PaneOverviewDropdown(open, onDismiss={ open=false }) {
                                    PaneOverviewContent(
                                        PaneOverview(tab,pane,"Mobile",state,server,status,activity,true,true),
                                        window,programs,state.titles,frame,programs.mapValues { frame },
                                        onSelect={ selected=it },
                                    )
                                }
                            }, toolbar = { Spacer(Modifier.height(toolbarHeight.dp).testTag("toolbar")) })
                        }
                    }
                }
            }
        }
    }

    private val sheet = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Terminal overview")
    private fun panel() = ui.onNode(sheet, useUnmergedTree = true)
    private fun scrollRange() = ui.onNode(
        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and hasAnyAncestor(sheet),
        useUnmergedTree = true,
    ).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].maxValue()
    private fun detail(value: String) = ui.onNode(hasText(value) and hasAnyAncestor(sheet))
    private fun header() = ui.onNode(hasClickAction() and hasAnyAncestor(hasTestTag("header")) and hasText("concertina"))
    private fun checkTabBounds() {
        val bounds = panel().getUnclippedBoundsInRoot()
        assertEquals(ui.onNodeWithTag("header").getUnclippedBoundsInRoot().bottom.value, bounds.top.value, .6f)
        for ((page,field) in listOf("Terminal" to "Scrollback","Connection" to "Transport","Overview" to "Working directory")) {
            ui.onNodeWithText(page).performScrollTo().performClick()
            ui.onNodeWithText(field).assertExists()
            assertEquals(bounds,panel().getUnclippedBoundsInRoot())
        }
    }

    @Test fun headerOpensDownwardWithoutResizingTheTerminalAndTabsStayLevel() {
        show()
        val viewport = ui.onNodeWithTag("viewport")
        val original = viewport.getUnclippedBoundsInRoot()
        header().performTouchInput { click() }
        detail(path).assertIsDisplayed()
        ui.onNodeWithText("68%").assertIsDisplayed()
        capture("overview")
        checkTabBounds()
        assertEquals(original,viewport.getUnclippedBoundsInRoot())
        ui.onNodeWithText("Terminal").performClick()
        ui.onNodeWithText("codex").assertIsDisplayed()
        capture("terminal")
        ui.onNodeWithText("Connection").performClick()
        ui.onNodeWithText("studio.local").assertIsDisplayed()
        capture("connection")
        pressBack()
        panel().assertDoesNotExist()
        header().performClick()
        viewport.performTouchInput { click(bottomCenter.copy(y=height-4f)) }
        panel().assertDoesNotExist()
    }

    @Test fun aHostedPaneShowsItsOwnMachineAndKeepsTheRevisionDetailsLevel() {
        val hosted = window.blocks.first().copy(details = BlockDetails(host = "host:build", hostLabel = "Linux runner"))
        show(window = window.copy(blocks = listOf(hosted) + window.blocks.drop(1)))
        header().performClick()
        checkTabBounds()
        ui.onNodeWithText("Terminal").performClick()
        detail("Linux runner").assertIsDisplayed()
        ui.onNodeWithText("Connection").performClick()
        detail("48 in use · 57 available").assertIsDisplayed()
    }

    @Test fun singleTerminalKeepsDetailsWithoutPaneControls() {
        show(window = window.copy(blocks = window.blocks.take(1), layout = emptyList()))
        header().performClick()
        detail("Android").assertIsDisplayed()
        detail(path).assertIsDisplayed()
        ui.onNodeWithContentDescription("Pane layout").assertDoesNotExist()
        ui.onNodeWithText("Pane 1 of 1", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Terminal").performScrollTo().performClick()
        ui.onNodeWithText("Scrollback").assertExists()
        ui.onNodeWithText("Pane ID").assertDoesNotExist()
    }

    @Test fun mapSwitchesTheDetailsAndHeaderDismissesTheOverview() {
        show()
        header().performClick()
        ui.onNodeWithContentDescription("Layout pane zsh").performTouchInput { click() }
        detail("/tmp").assertIsDisplayed()
        ui.onNodeWithContentDescription("Layout pane zsh").assertIsSelected()
        ui.onNodeWithContentDescription("Layout pane concertina").performClick()
        detail(path).assertIsDisplayed()
        ui.onNodeWithContentDescription("Close terminal overview").assertDoesNotExist()
        header().performClick()
        panel().assertDoesNotExist()
    }

    @Test fun switchingBackMidAnimationKeepsTheMapTargetsInPlace() {
        show()
        header().performClick()
        val code = ui.onNodeWithContentDescription("Layout pane concertina")
        val shell = ui.onNodeWithContentDescription("Layout pane zsh")
        val original = code.getUnclippedBoundsInRoot()
        ui.mainClock.autoAdvance = false
        shell.performClick()
        ui.mainClock.advanceTimeBy(FeedbackMillis / 2L)
        shell.assertIsSelected()
        detail(path).assertDoesNotExist()
        assertEquals(original, code.getUnclippedBoundsInRoot())
        code.performClick()
        ui.mainClock.autoAdvance = true
        code.assertIsSelected()
        detail(path).assertIsDisplayed()
        detail("/tmp").assertDoesNotExist()
    }

    @Test fun wrappedDirectoryUsesToolbarSpaceBeforeScrolling() {
        show(directory = path.repeat(7), toolbarHeight = 160)
        val viewport = ui.onNodeWithTag("viewport")
        val original = viewport.getUnclippedBoundsInRoot()
        header().performClick()
        val bounds = panel().getUnclippedBoundsInRoot()
        assertEquals(original, viewport.getUnclippedBoundsInRoot())
        assertTrue(bounds.bottom > original.bottom)
        assertTrue(bounds.bottom <= ui.onNodeWithTag("toolbar").getUnclippedBoundsInRoot().bottom)
        assertEquals(0f, scrollRange(), 0f)
    }

    @Test fun stackedHeaderLongDirectoryAndLargeTextKeepFixedBounds() {
        show(compact = true, directory = path.repeat(10), toolbarHeight = 48)
        header().performClick()
        assertEquals(ui.onNodeWithTag("toolbar").getUnclippedBoundsInRoot().bottom, panel().getUnclippedBoundsInRoot().bottom)
        assertTrue(scrollRange() > 0f)
        checkTabBounds()
        ui.onNodeWithContentDescription("Copy path").performScrollTo().assertIsDisplayed()
        capture("compact")
    }

    private fun capture(name: String) {
        val image = ui.onRoot().captureToImage().asAndroidBitmap()
        File(ui.activity.cacheDir,"pane-$name.png").outputStream().use {
            image.compress(Bitmap.CompressFormat.PNG,100,it)
        }
    }
}
