package io.github.r1x1.concertina

import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal class ViewerFile(val target: FileDownloadTarget,val bytes: Long,val close: ()->Unit) {
    val name=target.name
    val size=formatTransferBytes(bytes)
}

@Composable internal fun PreviewDialog(name: String,close: ()->Unit,content: @Composable ()->Unit) {
    Dialog(onDismissRequest=close,properties=DialogProperties(
        dismissOnClickOutside=false,usePlatformDefaultWidth=false,decorFitsSystemWindows=false,
    )) {
        // Remember each view's position while switching modes, but never write
        // preview state into the activity's saved instance bundle.
        CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
            Box(Modifier.fillMaxSize().semantics {paneTitle=name},contentAlignment=Alignment.Center) {content()}
        }
    }
}

@Composable internal fun FileViewer(
    target: FileDownloadTarget,preview: FilePreview?,fraction: Float?,received: Long,total: Long,close: ()->Unit,
) {
    val currentClose by rememberUpdatedState(close)
    val file=remember(target,total) {ViewerFile(target,total) {currentClose()}}
    PreviewDialog(file.name,close) {FileContent(file,preview,fraction,received,total)}
}

@Composable private fun FileContent(file: ViewerFile,preview: FilePreview?,fraction: Float?,received: Long,total: Long) {
    when(preview) {
        is FilePreview.Picture -> MediaTheme {PictureViewer(preview,file.close,file)}
        is FilePreview.Media -> MediaTheme {MediaViewer(file,preview)}
        else -> {
            ViewerSystemBars()
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
                    when(preview) {
                        null -> {
                            ViewerHeader(file,file.target.location)
                            Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {
                                Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
                                    TransferProgressRing(fraction ?: 0f,fraction==null,MaterialTheme.colorScheme.primary,false)
                                    Text(formatTransferProgress(received,total).ifBlank {"Opening file…"},style=SettingsType.detail)
                                    TextButton(onClick=file.close) {Text("Cancel")}
                                }
                            }
                        }
                        is FilePreview.Pdf -> PdfViewer(file,preview)
                        is PreviewArchive -> ArchiveViewer(file,preview)
                        is TextFallback -> {
                            val decoded=produceState<FilePreview.Text?>(null,preview) {
                                value=withContext(Dispatchers.Default) {preview.decode()}
                            }.value
                            if(decoded==null) {
                                ViewerHeader(file,file.size)
                                Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {CircularProgressIndicator()}
                            } else SourceReader(file,decoded,SourceSyntax("Text",TextMode.PROSE))
                        }
                        is FilePreview.Text -> TextDocument(file,preview)
                        is PagedText -> SourceReader(file,preview,sourceSyntax(file.name))
                        else -> Unit
                    }
                }
            }
        }
    }
}

/** Horizontal swipes move between files here, so a video leaves scrubbing to its timeline. */
internal val LocalFileGallery=staticCompositionLocalOf {false}

/** Only the page at rest downloads its file. Its neighbors show their names while they slide in. */
@Composable internal fun FileGallery(downloads: FileDownloads,shown: FileDownloadTarget) {
    val files=downloads.gallery
    val pager=rememberPagerState(files.indexOf(shown)) {files.size}
    LaunchedEffect(pager,files) {
        snapshotFlow {pager.settledPage}.collect {page->files.getOrNull(page)?.let(downloads::show)}
    }
    PreviewDialog(shown.name,downloads::cancel) {
        CompositionLocalProvider(LocalFileGallery provides true) {
            HorizontalPager(pager,Modifier.fillMaxSize(),key={files[it].path}) {page->
                val target=files[page]
                val failure=downloads.failure?.takeIf {it.target==target}
                val preview=downloads.preview?.takeIf {downloads.viewing==target}
                val bytes=if(downloads.viewing==target) downloads.bytesTotal else 0L
                val file=remember(target,bytes) {ViewerFile(target,bytes,downloads::cancel)}
                var asText by remember(failure) {mutableStateOf(false)}
                val fallback=failure?.fallback
                when {
                    asText && fallback!=null -> FileContent(remember(failure) {
                        ViewerFile(target,fallback.length,downloads::cancel)
                    },fallback,1f,fallback.length,fallback.length)
                    preview!=null -> FileContent(file,preview,1f,bytes,bytes)
                    else -> MediaTheme {
                        if(pager.settledPage==page) ViewerSystemBars()
                        Box(Modifier.fillMaxSize().background(Color.Black),contentAlignment=Alignment.Center) {
                            Box(Modifier.align(Alignment.TopCenter)) {
                                MediaHeading {ViewerHeader(file,target.location,overlay=true)}
                            }
                            when {
                                failure!=null -> GalleryFailure(failure,{downloads.recover(failure)}) {asText=true}
                                downloads.viewing==target -> GalleryProgress(downloads)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun GalleryProgress(downloads: FileDownloads) {
    // Most pictures arrive before a spinner would be useful.
    var visible by remember {mutableStateOf(false)}
    LaunchedEffect(Unit) {delay(250);visible=true}
    if(visible) Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
        TransferProgressRing(downloads.fraction ?: 0f,downloads.fraction==null,MaterialTheme.colorScheme.primary,false)
        Text(formatTransferProgress(downloads.bytesReceived,downloads.bytesTotal).ifBlank {"Opening file…"},style=SettingsType.detail)
    }
}

@Composable private fun GalleryFailure(failure: PreviewFailure,recover: ()->Unit,viewText: ()->Unit) {
    Column(Modifier.widthIn(max=360.dp).padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally,
        verticalArrangement=Arrangement.spacedBy(12.dp)) {
        Text(failure.message,style=SettingsType.body,textAlign=TextAlign.Center)
        FilledTonalButton(onClick=recover) {Text(if(failure.received) "Save as…" else "Try again")}
        if(failure.fallback!=null) TextButton(onClick=viewText) {Text("View as text")}
    }
}

internal fun mediaColorScheme(current: ColorScheme): ColorScheme {
    val base=if(current.surface.luminance()<.5f) current else rexColorScheme(true,DefaultUiTokens.dark)
    return base.copy(surface=Color.Black,onSurface=Color.White)
}

@Composable internal fun MediaTheme(content: @Composable ()->Unit) {
    val current=MaterialTheme.colorScheme
    val scheme=remember(current) {mediaColorScheme(current)}
    MaterialTheme(colorScheme=scheme) {
        CompositionLocalProvider(LocalContentColor provides Color.White,content=content)
    }
}

/** The dialog owns its system bars. Hiding the overlay never resizes the media. */
@Composable internal fun ViewerSystemBars(hidden: Boolean=false) {
    val window=(LocalView.current.parent as? DialogWindowProvider)?.window
    val immersive=LocalImmersiveStatusBar.current
    val light=MaterialTheme.colorScheme.surface.luminance()>.5f
    LaunchedEffect(window,hidden,immersive,light) {
        if(window==null) return@LaunchedEffect
        window.setDimAmount(0f)
        val bars=WindowCompat.getInsetsController(window,window.decorView)
        bars.isAppearanceLightStatusBars=light
        bars.isAppearanceLightNavigationBars=light
        if(hidden) {
            bars.systemBarsBehavior=WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            bars.show(WindowInsetsCompat.Type.navigationBars())
            window.applyImmersiveStatusBar(immersive)
        }
    }
}

internal class ViewerAction(val icon: ChromeIcon,val label: String,val enabled: Boolean=true,val click: ()->Unit) {
    companion object {
        fun search(label: String,enabled: Boolean=true,click: ()->Unit)=ViewerAction(ChromeIcon.SEARCH,label,enabled,click)
        fun source(click: ()->Unit)=ViewerAction(ChromeIcon.CODE,"View source",click=click)
        fun preview(click: ()->Unit)=ViewerAction(ChromeIcon.READ,"Show preview",click=click)
        fun background(dark: Boolean,click: ()->Unit)=ViewerAction(
            if(dark) ChromeIcon.SUN else ChromeIcon.MOON,if(dark) "Light background" else "Dark background",click=click)
    }
}

@Composable internal fun ViewerHeader(
    file: ViewerFile,detail: String,overlay: Boolean=false,onDetails: ()->Unit={},
    mode: ViewerAction?=null,tool: ViewerAction?=null,compactDetail: String?=null,detailsAction: ViewerAction?=null,
) {
    var info by remember {mutableStateOf(false)}
    ViewerTitle(file.name,detail,overlay,file.close,mode,tool,"File details",compactDetail) {onDetails();info=true}
    if(info) FileDetails(file,detail,detailsAction) {info=false}
}

/** Keep the main tool next to Details, even when a mode or overview is available. */
@Composable internal fun ViewerTitle(
    name: String,detail: String,overlay: Boolean,close: ()->Unit,mode: ViewerAction?,tool: ViewerAction?,
    detailsLabel: String,compactDetail: String?=null,details: ()->Unit,
) {
    ViewerTopBar(overlay) {
        ChromeButton(ChromeIcon.CLOSE,"Close preview",onClick=close)
        Column(Modifier.weight(1f).padding(horizontal=6.dp)) {
            Text(name,style=SettingsType.paneTitle,maxLines=1,overflow=TextOverflow.MiddleEllipsis)
            val color=if(overlay) Color.White.copy(alpha=.8f) else MaterialTheme.colorScheme.onSurfaceVariant
            if(compactDetail==null && " · " !in detail) Text(detail,style=SettingsType.detail,maxLines=1,overflow=TextOverflow.Ellipsis,color=color)
            else BoxWithConstraints {
                val measurer=rememberTextMeasurer()
                fun fits(label: String)=measurer.measure(label,SettingsType.detail,maxLines=1).size.width<=constraints.maxWidth
                // Preserve whole labels as font size grows. Details always shows the full description.
                val label=when {
                    fits(detail) -> detail
                    compactDetail!=null && fits(compactDetail) -> compactDetail
                    else -> detail.substringBefore(" · ")
                }
                Text(label,style=SettingsType.detail,maxLines=1,overflow=TextOverflow.Ellipsis,color=color)
            }
        }
        if(mode!=null) ChromeButton(mode.icon,mode.label,mode.enabled,onClick=mode.click)
        if(tool!=null) ChromeButton(tool.icon,tool.label,tool.enabled,onClick=tool.click)
        ChromeButton(ChromeIcon.INFO,detailsLabel,onClick=details)
    }
}

@Composable internal fun ViewerTopBar(overlay: Boolean=false,content: @Composable RowScope.()->Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min=64.dp).padding(horizontal=6.dp),
        verticalAlignment=Alignment.CenterVertically,content=content)
    if(!overlay) HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
}

@Composable internal fun ViewerFooter(content: @Composable RowScope.()->Unit) {
    HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
    Surface(Modifier.fillMaxWidth(),color=MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(horizontal=6.dp,vertical=4.dp).heightIn(min=48.dp),
            verticalAlignment=Alignment.CenterVertically,content=content)
    }
}

@Composable private fun FileDetails(file: ViewerFile,detail: String,action: ViewerAction?,close: ()->Unit) {
    val context=LocalContext.current
    AlertDialog(onDismissRequest=close,title={Text("File details",style=SettingsType.title)},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SelectionContainer {
                Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text(file.name,style=SettingsType.paneTitle)
                    Text(listOf(detail,file.size).filter {it.isNotBlank()}.distinct().joinToString(" · "),style=SettingsType.detail)
                    Text(file.target.location,style=SettingsType.section,color=MaterialTheme.colorScheme.primary)
                    Text(file.target.path,style=SettingsType.paneDetail.copy(fontFamily=MonoUi))
                }
            }
            if(action!=null) {
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(onClick={close();action.click()},enabled=action.enabled) {
                    ChromeSymbol(action.icon,color=LocalContentColor.current)
                    Spacer(Modifier.width(8.dp))
                    Text(action.label)
                }
            }
        }
    },confirmButton={TextButton(onClick=close) {Text("Done")}},dismissButton={
        TextButton(onClick={context.copyPreviewText("Path",file.target.path);close()}) {
            ChromeSymbol(ChromeIcon.COPY,color=MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(8.dp))
            Text("Copy path")
        }
    })
}

internal fun Context.copyPreviewText(label: String,value: String) {
    val copied=runCatching {TextClipProvider.publish(this,label,value)}
    if(copied.isFailure || Build.VERSION.SDK_INT<33 || value.length>INLINE_CLIP_CHARS) {
        val message=when {
            copied.isFailure -> "Couldn’t copy to the clipboard."
            value.length>INLINE_CLIP_CHARS -> "Large text copied. Paste into an app that accepts text files."
            else -> "$label copied"
        }
        Toast.makeText(this,message,Toast.LENGTH_SHORT).show()
    }
}
