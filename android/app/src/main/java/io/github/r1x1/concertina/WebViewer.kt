package io.github.r1x1.concertina

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.io.ByteArrayInputStream
import kotlinx.coroutines.*

@Composable internal fun WebViewer(
    file: ViewerFile,text: FilePreview.Text,syntax: SourceSyntax,source: ()->Unit,
) {
    val html=syntax.mode==TextMode.HTML
    val systemDark=MaterialTheme.colorScheme.surface.luminance()<.5f
    val svg=syntax.mode==TextMode.SVG
    var darkCanvas by rememberSaveable(systemDark) {mutableStateOf(systemDark)}
    var savedX by rememberSaveable {mutableIntStateOf(0)}
    var savedY by rememberSaveable {mutableIntStateOf(0)}
    var scripts by remember {mutableStateOf(false)}
    var confirm by remember {mutableStateOf(false)}
    var find by remember {mutableStateOf(false)}
    var query by remember {mutableStateOf("")}
    var matches by remember {mutableIntStateOf(0)}
    var result by remember {mutableIntStateOf(0)}
    var web by remember {mutableStateOf<WebView?>(null)}
    var ready by remember {mutableStateOf(false)}
    var blocked by remember {mutableStateOf(false)}
    var failed by remember {mutableStateOf(false)}
    var reload by remember {mutableIntStateOf(0)}
    val payload by key(text,systemDark,scripts,reload) {
        produceState<String?>(null) {
            try {
                value=withContext(Dispatchers.Default) {webDocument(text.source,syntax.mode,systemDark,scripts).webPayload()}
            } catch(canceled: CancellationException) {throw canceled}
            catch(error: Exception) {failed=true}
        }
    }
    LaunchedEffect(web,ready,query) {
        matches=0
        if(ready) {
            if(query.isBlank()) web?.clearMatches()
            else {
                delay(120)
                web?.findAllAsync(query)
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        if(find) {
            val count=when {
                query.isBlank() -> ""
                matches==0 -> "No results"
                else -> "${result+1} / $matches"
            }
            ViewerFind(query,{query=it},count,{query="";find=false},matches>0,{web?.findNext(it>0)},"Find on page")
        } else {
            val mode=ViewerAction.source {
                // Never retain WebView history, form contents or script permission.
                savedX=web?.scrollX ?: 0
                savedY=web?.scrollY ?: 0
                source()
            }
            val tool=if(svg) ViewerAction.background(darkCanvas) {darkCanvas=!darkCanvas}
                else ViewerAction.search("Find on page",ready) {find=true}
            ViewerHeader(file,if(html) "HTML · Offline" else syntax.name,mode=mode,tool=tool,
                compactDetail=if(html) "Offline" else null)
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds(),contentAlignment=Alignment.Center) {
            val data=payload
            when {
                failed -> Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text("Couldn’t display this page.",style=SettingsType.body)
                    FilledTonalButton(onClick={failed=false;ready=false;reload++}) {Text("Try again")}
                    TextButton(onClick=source) {Text("View source")}
                }
                data==null -> CircularProgressIndicator()
                else -> key(text,systemDark,scripts,reload) {
                    // Change the native canvas under a transparent SVG. Rebuilding
                    // the document would lose the current pinch zoom and pan.
                    val background=when {
                        svg -> if(darkCanvas) Color.Black else Color.White
                        else -> MaterialTheme.colorScheme.surface
                    }
                    AndroidView(factory={context->
                        try {
                            WebView(context).apply {
                                configurePreviewPage(scripts,onReady={
                                    ready=true
                                    if(savedX!=0 || savedY!=0) {
                                        postVisualStateCallback(0,object: WebView.VisualStateCallback() {
                                            override fun onComplete(requestId: Long) {
                                                if(web!==this@apply) return
                                                scrollTo(savedX,savedY)
                                                savedX=0
                                                savedY=0
                                            }
                                        })
                                    }
                                },onBlocked={blocked=true},
                                    onFailure={failed=true})
                                setFindListener {active,total,done->if(done) {matches=total;result=active}}
                                web=this
                                loadData(data,"text/html","base64")
                            }
                        } catch(error: RuntimeException) {
                            failed=true
                            View(context)
                        }
                    },modifier=Modifier.fillMaxSize(),update={view->
                        if(!html && view is WebView) view.setBackgroundColor(background.toArgb())
                    },onRelease={view->
                        if(view is WebView) {
                            if(web===view) web=null
                            view.stopLoading()
                            view.setFindListener(null)
                            view.destroy()
                        }
                    })
                    if(!ready) LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
                    LifecycleResumeEffect(web) {
                        val current=web
                        current?.onResume()
                        onPauseOrDispose {if(web===current) current?.onPause()}
                    }
                }
            }
        }
        if(blocked) {
            Row(Modifier.fillMaxWidth().padding(start=16.dp,end=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("Outside links are disabled in this offline preview.",Modifier.weight(1f),style=SettingsType.detail)
                ChromeButton(ChromeIcon.CLOSE,"Dismiss message") {blocked=false}
            }
        }
        if(html && !find && !failed) {
            ViewerFooter {
                ChromeButton(ChromeIcon.REFRESH,"Reload page") {ready=false;blocked=false;reload++}
                Spacer(Modifier.weight(1f))
                Row(Modifier.heightIn(min=48.dp).toggleable(scripts,role=Role.Switch) {enable->
                    if(enable) confirm=true else {ready=false;scripts=false}
                }.semantics {contentDescription="Run JavaScript"}.padding(horizontal=6.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text("JavaScript",style=SettingsType.paneDetail)
                    Switch(scripts,onCheckedChange=null)
                }
            }
        }
    }
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("Run scripts for this preview?")},
        text={Text("Only run code from a file you trust. The page will reload. Scripts turn off when you leave the preview.")},
        confirmButton={TextButton(onClick={confirm=false;ready=false;scripts=true}) {Text("Run scripts")}},
        dismissButton={TextButton(onClick={confirm=false}) {Text("Cancel")}})
}

/** No app bridge, remote resources, file/content URIs, persistent DOM storage or external intents.
 * loadData gives the document an opaque origin. Embedded scripts require a separate user action. */
@SuppressLint("SetJavaScriptEnabled")
@Suppress("DEPRECATION")
internal fun WebView.configurePreviewPage(
    scripts: Boolean,onReady: ()->Unit,onBlocked: ()->Unit,onFailure: ()->Unit,
) {
    // WebView otherwise uses wrap_content with AndroidView. On older WebViews that
    // makes percentage heights and vh resolve to zero even inside a full-size host.
    layoutParams=LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT)
    isSaveEnabled=false
    importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
    settings.apply {
        allowContentAccess=false
        allowFileAccess=false
        allowFileAccessFromFileURLs=false
        allowUniversalAccessFromFileURLs=false
        blockNetworkLoads=true
        domStorageEnabled=false
        cacheMode=WebSettings.LOAD_NO_CACHE
        javaScriptCanOpenWindowsAutomatically=false
        javaScriptEnabled=scripts
        mediaPlaybackRequiresUserGesture=true
        setGeolocationEnabled(false)
        setSupportMultipleWindows(true)
        setSupportZoom(true)
        builtInZoomControls=true
        displayZoomControls=false
        useWideViewPort=true
        loadWithOverviewMode=true
    }
    setDownloadListener {_,_,_,_,_->onBlocked()}
    webViewClient=object: WebViewClient() {
        override fun shouldInterceptRequest(view: WebView,request: WebResourceRequest): WebResourceResponse? {
            return when(request.url.scheme) {
                "data","blob" -> null
                else -> WebResourceResponse("text/plain","utf-8",ByteArrayInputStream(ByteArray(0)))
            }
        }
        override fun shouldOverrideUrlLoading(view: WebView,request: WebResourceRequest): Boolean {
            val uri=request.url
            if(uri.fragment!=null && uri.scheme=="data" &&
                uri.toString().substringBefore('#')==view.url?.substringBefore('#')) return false
            onBlocked()
            return true
        }
        override fun onPageFinished(view: WebView,url: String) {onReady()}
        override fun onRenderProcessGone(view: WebView,detail: RenderProcessGoneDetail): Boolean {
            onFailure()
            return true
        }
    }
}
