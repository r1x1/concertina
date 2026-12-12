package io.github.r1x1.concertina

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable internal fun FileViewer(
    target: FileDownloadTarget, preview: FilePreview?, fraction: Float?, received: Long, total: Long, close: ()->Unit,
) {
    val info=when(preview) {
        is FilePreview.Picture -> "${preview.width} × ${preview.height}"
        is FilePreview.Text -> if(preview.truncated) "Partial preview" else ""
        else -> ""
    }
    val subtitle=listOf(target.server.label,info).filter(String::isNotEmpty).joinToString(" · ")
    SettingsDrawer(target.name,"Close preview",close,subtitle=subtitle,titleMaxLines=2) {
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
            when(preview) {
                null -> Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    TransferProgressRing(fraction ?: 0f,fraction==null,MaterialTheme.colorScheme.primary,false)
                    Text(formatTransferProgress(received,total).ifBlank {"Opening file…"},style=SettingsType.detail)
                    TextButton(onClick=close) {Text("Cancel")}
                }
                is FilePreview.Picture -> ZoomablePicture(preview.bitmap,target.name)
                is FilePreview.Pdf -> PdfPages(preview)
                is FilePreview.Text -> TextPreview(preview,target.line)
            }
        }
    }
}

@Composable private fun TextPreview(text: FilePreview.Text,line: Int?) {
    if(text.rows.size==1 && text.rows.first().isEmpty()) {
        Text("Empty file",style=SettingsType.body)
        return
    }
    val position=line?.minus(1)?.takeIf {it in text.rows.indices}
    val scroll=rememberLazyListState(initialFirstVisibleItemIndex=position ?: 0)
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize(),state=scroll,contentPadding=PaddingValues(16.dp)) {
            items(text.rows.size) {index->
                Text(text.rows[index],style=SettingsType.paneDetail.copy(fontFamily=MonoUi),
                    color=if(index==position) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
            if(text.truncated) item {
                Text("End of preview",Modifier.padding(vertical=16.dp),style=SettingsType.detail,
                    color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable private fun PdfPages(pdf: FilePreview.Pdf) {
    var index by remember(pdf) {mutableIntStateOf(0)}
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {
            key(index) {
                val page by produceState<Result<Bitmap>?>(null,pdf) {
                    value=try {Result.success(withContext(Dispatchers.IO) {pdf.render(index)})}
                    catch(canceled: CancellationException) {throw canceled}
                    catch(error: Exception) {Result.failure(error)}
                }
                val bitmap=page?.getOrNull()
                when {
                    page==null -> CircularProgressIndicator()
                    bitmap!=null -> ZoomablePicture(bitmap,"Page ${index+1}")
                    else -> Text("Couldn’t display this page.",style=SettingsType.body)
                }
            }
        }
        if(pdf.pages>1) Row(Modifier.fillMaxWidth().padding(vertical=4.dp),
            horizontalArrangement=Arrangement.Center,verticalAlignment=Alignment.CenterVertically) {
            ChromeButton(ChromeIcon.LEFT,"Previous page",index>0) {index--}
            Text("${index+1} / ${pdf.pages}",Modifier.padding(horizontal=12.dp),style=SettingsType.paneDetail)
            ChromeButton(ChromeIcon.RIGHT,"Next page",index+1<pdf.pages) {index++}
        }
    }
}

@Composable private fun ZoomablePicture(bitmap: Bitmap,description: String) {
    val image=remember(bitmap) {bitmap.asImageBitmap()}
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val width=constraints.maxWidth.toFloat()
        val height=constraints.maxHeight.toFloat()
        val fit=minOf(width/bitmap.width,height/bitmap.height)
        val center=Offset(width/2,height/2)
        key(bitmap,width,height) {
            var zoom by remember {mutableFloatStateOf(1f)}
            var offset by remember {mutableStateOf(Offset.Zero)}
            fun transform(focus: Offset,pan: Offset,next: Float) {
                val scale=next.coerceIn(1f,8f)
                val shift=offset+pan+(focus-center-offset)*(1f-scale/zoom)
                val x=maxOf(0f,(bitmap.width*fit*scale-width)/2)
                val y=maxOf(0f,(bitmap.height*fit*scale-height)/2)
                offset=Offset(shift.x.coerceIn(-x,x),shift.y.coerceIn(-y,y))
                zoom=scale
            }
            Image(image,description,Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap={transform(it,Offset.Zero,if(zoom>1f) 1f else 2.5f)})
                }
                .pointerInput(Unit) {
                    detectTransformGestures {focus,pan,scale,_->transform(focus,pan,zoom*scale)}
                }
                .graphicsLayer {
                    scaleX=zoom
                    scaleY=zoom
                    translationX=offset.x
                    translationY=offset.y
                })
        }
    }
}
