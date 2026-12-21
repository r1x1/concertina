package io.github.r1x1.concertina

import android.content.res.Configuration
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.platform.LocalConfiguration
import com.android.tools.screenshot.PreviewTest

private val studio = ServerProfile("dev", "Studio", "https://studio.example")
private val tests = ActivityRecord("s","Checkout","w","Verification","b","Tests","", "API tests failed",
    "124 passed, 1 failed. Expected 42 rows, received 41.", ActivityState.ERROR,"",null,"", ProgramIdentity.Terminal)

@PreviewTest
@Preview(name = "wide", widthDp = 760, heightDp = 310)
@Preview(name = "phone", widthDp = 360, heightDp = 670)
@Preview(name = "large", widthDp = 320, heightDp = 620, fontScale = 1.6f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable fun ActivityFeed() {
    val review = tests.copy(block = "c",title = "Review schema change",message = "Apply the migration?",
        state = ActivityState.BLOCKED,kind = "question")
    val sync = tests.copy(title = "Build",message = "",state = ActivityState.WORKING,progress = 62)
    val sources = listOf(ActivitySource(studio,true,false,"",false,listOf(review,tests,tests.copy(
        id = "index",title = "Index check",message = "Rebuilding database",state = ActivityState.WORKING))),
        ActivitySource(studio.copy(id = "lab", label = "Lab"),true,false,"",true,listOf(sync)))
    PreviewTheme {
        Column(Modifier.fillMaxSize()) {
            WorkspaceSearchBar(true,2,"",{},enabled = true,showTabs = true,
                wide = LocalConfiguration.current.screenWidthDp >= 600) {}
            ActivityList(sources,"",{}) { _,_ -> }
        }
    }
}

@PreviewTest
@Preview(name = "wide", widthDp = 720, heightDp = 310)
@Preview(name = "phone", widthDp = 360, heightDp = 600)
@Preview(name = "large", widthDp = 320, heightDp = 540, fontScale = 1.6f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable fun ReadOnlyOutput() {
    val log = """
        Running API tests
        ✓ test_checkout
        ✓ test_retry_order
        × test_restore_after_network_loss

          AssertionError in restore
          expected: 42 rows
          received: 41 rows

        124 passed, 1 failed
    """.trimIndent()
    val snapshot = OutputSnapshot("s","w","b","Checkout / Verification / Tests",RexHost("host:vm","Build VM"),
        "client:mac","Desktop",24,80,true,CaptureOptions(),log,indexedText(log))
    val view = PaneInspection(studio,"s","b",tests,initial = snapshot)
    PreviewTheme { InspectionContent(view, tests,true,{}) }
}
