package io.github.r1x1.concertina

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AboutSheetTest {
    @get:Rule val ui=createComposeRule()
    @Test fun displayedBuildMatchesTheInstalledApkAndCanBeCopied() {
        val info=AppBuildInfo.current
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        @Suppress("DEPRECATION") val installed=context.packageManager.getPackageInfo(context.packageName,0)
        assertEquals("Concertina", context.applicationInfo.loadLabel(context.packageManager).toString())
        assertEquals(installed.versionName,info.version)
        assertEquals(installed.longVersionCode,info.number.toLong())
        assertTrue(info.version.matches(Regex("[0-9]{4}\\.[0-9]{2}\\.[0-9]{2}")))
        assertTrue(info.revision=="unknown" || info.revision.matches(Regex("[0-9a-f]{7,40}")))
        var copied=""
        ui.setContent {MaterialTheme {AboutContent(info,{},{copied=it},{})}}
        ui.onNodeWithText("Concertina").assertIsDisplayed()
        ui.onNodeWithText("A mobile terminal for Superlogical Rex").assertIsDisplayed()
        ui.onNodeWithText("Copyright",substring=true).assertDoesNotExist()
        ui.onNodeWithText("${info.version} (build ${info.number})").assertIsDisplayed()
        ui.onNodeWithText("${info.type} · ${info.commit}").assertIsDisplayed()
        ui.onNodeWithText("Copy build info").performClick()
        ui.runOnIdle {
            assertTrue(copied.startsWith("Concertina "))
            assertTrue(copied.contains(info.version));assertTrue(copied.contains("build ${installed.longVersionCode}"))
            assertTrue(copied.contains(info.type));assertTrue(copied.contains(info.commit))
        }
    }
    @Test fun aboutProvidesProjectAndLicenseLinksAndCloses() {
        val links=mutableListOf<String>();var closed=false
        ui.setContent {MaterialTheme {AboutSheetForTest({closed=true},{links.add(it)})}}
        for(label in listOf("Source code","Apache License 2.0","Open-source notices","Report an issue")) ui.onNodeWithText(label).performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals(listOf("https://github.com/r1x1/concertina","https://github.com/r1x1/concertina/blob/main/LICENSE",
                "https://github.com/r1x1/concertina/blob/main/THIRD_PARTY_NOTICES.md","https://github.com/r1x1/concertina/issues/new"),links)
        }
        ui.onNodeWithContentDescription("Close about").assertIsDisplayed().performClick()
        ui.runOnIdle {assertTrue(closed)}
    }
}

@androidx.compose.runtime.Composable private fun AboutSheetForTest(onClose: ()->Unit,onOpen: (String)->Unit) {
    AboutContent(AppBuildInfo("2026.11.03",2,"release","1234567890",false),onClose,{},onOpen)
}
