package io.github.r1x1.concertina

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.espresso.Espresso.pressBack
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RemoteFilesContentTest {
    @get:Rule val ui = createComposeRule()
    private val pane = RemotePane(ServerProfile.Empty, "session", "pane", false)
    private val folder = RemoteItem("src", true)
    private val file = RemoteItem("README.md", false)

    @Test fun systemBackReturnsOneFolderAndHeaderClosesFilesFromThere() {
        val browser = RemoteBrowser(pane, RemoteListing("/repo", listOf(folder)))
        browser.navigate("/repo/src")
        browser.navigate("/repo/src/main")
        var closes = 0
        ui.setContent {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val downloads = remember { FileDownloads(context, scope) }
            val transfers = remember { RemoteTransfers(context, scope) }
            MaterialTheme {
                RemoteFilesSheet(browser, downloads, transfers, { it() }) { closes++ }
            }
        }
        ui.onNodeWithText("main").assertIsDisplayed()
        ui.onNodeWithContentDescription("File options").performClick()
        ui.onNodeWithText("Open folder in Rex tab").assertDoesNotExist()
        ui.onNode(hasText("Show hidden files") and hasAnyAncestor(isPopup())).performClick()
        ui.onNode(isPopup()).assertDoesNotExist()
        pressBack()
        ui.runOnIdle {
            assertEquals(true, browser.hidden)
            assertEquals(0, closes)
            assertEquals("/repo/src", browser.visit.path)
        }
        ui.onNodeWithContentDescription("Close files").assertIsDisplayed().performClick()
        ui.runOnIdle {
            assertEquals(1, closes)
            assertEquals("/repo/src", browser.visit.path)
        }
    }

    @Test fun emptyStatesOfferTheRelevantRecovery() {
        val browser = RemoteBrowser(pane, RemoteListing("/repo", listOf(RemoteItem(".git", true))))
        ui.setContent { MaterialTheme { Column { RemoteFilesContent(browser, true, {}, {}) } } }
        ui.onNodeWithText("Show hidden files").performClick()
        ui.onNodeWithText(".git").assertIsDisplayed()
        ui.runOnIdle { browser.filter("src") }
        ui.onNodeWithText("No matching items").assertIsDisplayed()
        ui.onNodeWithText("Clear filter").performClick()
        ui.onNodeWithText(".git").assertIsDisplayed()
    }

    @Test fun backAndClearingAFilterRestoreTheSameRowAfterScrolling() {
        val entries = List(60) { RemoteItem("folder-$it", true) }
        val browser = RemoteBrowser(pane, RemoteListing("/repo", entries))
        ui.setContent {
            MaterialTheme {
                Column {
                    RemoteFilesContent(browser, true, { browser.navigate(browser.target(it).path) }, {})
                }
            }
        }
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(32)
        val row = ui.onNodeWithText("folder-33")
        val top = row.getUnclippedBoundsInRoot().top
        ui.runOnIdle { browser.filter("folder-5") }
        ui.onNodeWithText("folder-50").assertIsDisplayed()
        ui.onNodeWithContentDescription("Clear search").performClick()
        assertEquals(top, row.getUnclippedBoundsInRoot().top)
        row.performClick()
        ui.onNodeWithContentDescription("Loading folder").assertIsDisplayed()
        ui.onNodeWithText("folder-32").assertDoesNotExist()
        row.assertIsDisplayed().assertHasNoClickAction()
        ui.runOnIdle { browser.back { error("Back closed Files") } }
        ui.onNodeWithContentDescription("Loading folder").assertDoesNotExist()
        row.assertIsDisplayed().assertHasClickAction()
        assertEquals(top, row.getUnclippedBoundsInRoot().top)
    }

    @Test fun tapOpensAndLongPressOffersOneDownloadForTheSelection() {
        val browser = RemoteBrowser(pane, RemoteListing("/repo", listOf(folder, file)))
        val opened = mutableListOf<RemoteItem>()
        val downloads = mutableListOf<Set<RemoteItem>>()
        ui.setContent {
            MaterialTheme {
                Column {
                    RemoteFilesContent(browser, true, { opened.add(it) }, { downloads.add(it) })
                }
            }
        }
        ui.onNodeWithContentDescription("Download", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Download").assertDoesNotExist()
        ui.onNodeWithText(file.name).performClick()
        ui.onNodeWithText(folder.name).performTouchInput { longClick() }
        ui.onNodeWithText(folder.name).assertIsOn()
        ui.onNodeWithText(file.name).assertIsOff().performClick()
        ui.onNodeWithText("2 selected").assertIsDisplayed()
        ui.onNodeWithText("Download").performClick()
        ui.onNodeWithContentDescription("Clear selection").performClick()
        ui.onNodeWithText("Download").assertDoesNotExist()
        ui.onNodeWithText(folder.name).performClick()
        ui.runOnIdle {
            assertEquals(listOf(file, folder), opened)
            assertEquals(listOf(setOf(folder, file)), downloads)
        }
    }
}
