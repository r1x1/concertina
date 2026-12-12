package io.github.r1x1.concertina

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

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
    PreviewDialog(file.name,close) {
        when(preview) {
            is FilePreview.Picture -> MediaTheme {
                PictureViewer(file.name,preview,file.close) {ViewerHeader(file,it,overlay=true)}
            }
            is FilePreview.Media -> MediaTheme {MediaViewer(file,preview)}
            else -> {
                ViewerSystemBars()
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
                        when(preview) {
                            null -> {
                                ViewerHeader(file,target.server.label)
                                Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {
                                    Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
                                        TransferProgressRing(fraction ?: 0f,fraction==null,MaterialTheme.colorScheme.primary,false)
                                        Text(formatTransferProgress(received,total).ifBlank {"Opening file…"},style=SettingsType.detail)
                                        TextButton(onClick=close) {Text("Cancel")}
                                    }
                                }
                            }
                            is FilePreview.Pdf -> PdfViewer(file,preview)
                            is PreviewArchive -> ArchiveViewer(file,preview)
                            is FilePreview.Text -> TextDocument(file,preview)
                            is PagedText -> SourceReader(file,preview,sourceSyntax(file.name))
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun MediaTheme(content: @Composable ()->Unit) {
    MaterialTheme(colorScheme=darkColorScheme(surface=Color.Black,onSurface=Color.White)) {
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

@Composable internal fun ViewerHeader(
    file: ViewerFile,detail: String,overlay: Boolean=false,onDetails: ()->Unit={},actions: @Composable RowScope.()->Unit={},
) {
    var info by remember {mutableStateOf(false)}
    ViewerTitle(file.name,detail,overlay,file.close) {
        actions()
        ChromeButton(ChromeIcon.INFO,"File details") {onDetails();info=true}
    }
    if(!overlay) HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.55f))
    if(info) FileDetails(file,detail) {info=false}
}

@Composable internal fun ViewerTitle(
    name: String,detail: String,overlay: Boolean,close: ()->Unit,actions: @Composable RowScope.()->Unit={},
) {
    Row(Modifier.fillMaxWidth().heightIn(min=64.dp).padding(horizontal=6.dp),verticalAlignment=Alignment.CenterVertically) {
        ChromeButton(ChromeIcon.CLOSE,"Close preview",onClick=close)
        Column(Modifier.weight(1f).padding(horizontal=6.dp)) {
            Text(name,style=SettingsType.paneTitle,maxLines=1,overflow=TextOverflow.MiddleEllipsis)
            Text(detail,style=SettingsType.detail,maxLines=1,overflow=TextOverflow.Ellipsis,
                color=if(overlay) Color.White.copy(alpha=.8f) else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        actions()
    }
}

@Composable private fun FileDetails(file: ViewerFile,detail: String,close: ()->Unit) {
    val context=LocalContext.current
    AlertDialog(onDismissRequest=close,title={Text("File details",style=SettingsType.title)},text={
        SelectionContainer {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(file.name,style=SettingsType.paneTitle)
                Text(listOf(detail,file.size).filter {it.isNotBlank()}.distinct().joinToString(" · "),style=SettingsType.detail)
                Text(file.target.server.label,style=SettingsType.section,color=MaterialTheme.colorScheme.primary)
                Text(file.target.path,style=SettingsType.paneDetail.copy(fontFamily=MonoUi))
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
    val copied=runCatching {getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label,value))}
    if(copied.isFailure || Build.VERSION.SDK_INT<33) {
        Toast.makeText(this,if(copied.isSuccess) "$label copied" else "Couldn’t copy to the clipboard.",Toast.LENGTH_SHORT).show()
    }
}
