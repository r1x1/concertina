package io.github.r1x1.concertina

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest

@PreviewTest
@Preview(name = "phone",widthDp = 360,heightDp = 540)
@Preview(name = "large",widthDp = 320,heightDp = 640,fontScale = 1.65f,uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "wide",widthDp = 720,heightDp = 312)
@Composable fun SeveralChoices() {
    val prompt = RexPrompt("Which files should I stage?", "stage_files",0,"Filter files","","Stage",true,true,false,
        listOf(PromptChoice("1","Workspace.kt","android/app","Modified","code",true),
            PromptChoice("2","README.md","docs","Added","document",false),
            PromptChoice("3","release.toml","core","Modified","package",true)))
    PreviewTheme { PromptContent(PromptDraft(prompt),false,"") {} }
}

@PreviewTest
@Preview(name = "phone",widthDp = 360,heightDp = 420)
@Composable fun TextAnswer() {
    val prompt = RexPrompt("Choose a branch name", "new_branch",0,"Branch name","feature/","Create",false,false,false,emptyList())
    PreviewTheme { PromptContent(PromptDraft(prompt),false,"") {} }
}

@PreviewTest
@Preview(name = "phone",widthDp = 300)
@Preview(name = "large",widthDp = 264,fontScale = 1.65f,uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable fun SignInRequest() {
    val request = RexOpen.parse(org.json.JSONObject("""{
        "action":"client.url.open","source":{"name":"rex","kind":"cli","requester":"client:12345678",
        "session":"s","window":"w","block":"p","sessionLabel":"Concertina","windowLabel":"Sign in",
        "blockLabel":"Shell","host":"vm"},"args":{"forward":{"host":"localhost","port":4567},
        "url":"https://example.test/authorize?redirect_uri=http%3A%2F%2Flocalhost%3A4567%2Freturn"}}"""))
    PreviewTheme { OpenDetails(request,"Studio · Builder") }
}

@PreviewTest
@Preview(name = "file", widthDp = 298)
@Composable fun OpenRemoteHtml() {
    val request = RexOpen.parse(org.json.JSONObject("""{
        "action":"client.url.open","source":{"name":"rex","kind":"cli","requester":"client:12345678",
        "session":"s","window":"w","block":"p","sessionLabel":"Concertina","windowLabel":"Reports",
        "blockLabel":"Shell","creator":"com.superlogical.terminal"},"args":{"url":"file:///tmp/report.html"}}"""))
    PreviewTheme { OpenDetails(request,"Studio") }
}
