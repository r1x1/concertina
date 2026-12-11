package io.github.r1x1.concertina

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SshHostTrustDialogTest {
    @get:Rule val ui = createComposeRule()

    private val fingerprint = "SHA256:newKeyFingerprint"
    private val previous = "SHA256:previousKeyFingerprint"

    private fun host(previousFingerprint: String? = null) = JSONObject()
        .put("host", "build.example")
        .put("type", "ED25519")
        .put("fingerprint", fingerprint)
        .apply { previousFingerprint?.let { put("previous", it) } }

    @Test fun firstConnectionOffersToTrustThePresentedFingerprint() {
        var trusted = 0
        ui.setContent {
            MaterialTheme { SshHostTrustDialog(host(), false, null, onDismiss = {}, onTrust = { trusted++ }) }
        }
        ui.onNodeWithText("Trust SSH host?").assertIsDisplayed()
        ui.onNodeWithText("build.example").assertIsDisplayed()
        ui.onNodeWithText("ED25519 fingerprint").assertIsDisplayed()
        ui.onNodeWithText(fingerprint).assertIsDisplayed()
        ui.onNodeWithText("Previously trusted fingerprint").assertDoesNotExist()
        ui.onNodeWithText("Replace trusted key").assertDoesNotExist()
        ui.onNodeWithText("Trust host").performClick()
        ui.runOnIdle { assertEquals(1, trusted) }
    }

    @Test fun changedKeyShowsBothFingerprintsAndRequiresExplicitReplacement() {
        var dismissed = 0
        var replaced = 0
        ui.setContent {
            MaterialTheme {
                SshHostTrustDialog(host(previous), false, null, onDismiss = { dismissed++ }, onTrust = { replaced++ })
            }
        }
        ui.onNodeWithText("SSH host key changed").assertIsDisplayed()
        ui.onNodeWithText("New ED25519 fingerprint").assertIsDisplayed()
        ui.onNodeWithText(fingerprint).assertIsDisplayed()
        ui.onNodeWithText("Previously trusted fingerprint").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText(previous).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Trust host").assertDoesNotExist()
        ui.onNodeWithText("Not now").performClick()
        ui.runOnIdle {
            assertEquals(1, dismissed)
            assertEquals(0, replaced)
        }
        ui.onNodeWithText("Replace trusted key").performClick()
        ui.runOnIdle { assertEquals(1, replaced) }
    }
}
