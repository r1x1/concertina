package io.github.r1x1.concertina

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

@Composable internal fun PdfViewer(file: ViewerFile,pdf: FilePreview.Pdf) {
    val pager=rememberPagerState {pdf.pages}
    var reading by remember {mutableStateOf(false)}
    Column(Modifier.fillMaxSize()) {
        if(!reading) ViewerHeader(file,"PDF · ${pdf.pages} ${if(pdf.pages==1) "page" else "pages"}")
        HorizontalPager(pager,Modifier.fillMaxWidth().weight(1f).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            pageSpacing=12.dp) {index->
            PdfPage(pdf,index,pager.settledPage==index) {reading=!reading}
        }
        if(!reading && pdf.pages>1) PageNavigation(pager,"page")
    }
}

@Composable internal fun PageNavigation(pager: PagerState,unit: String,overview: (()->Unit)?=null) {
    val scope=rememberCoroutineScope()
    var jump by remember {mutableStateOf(false)}
    Row(Modifier.fillMaxWidth().padding(vertical=4.dp),
        horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
        ChromeButton(ChromeIcon.LEFT,"Previous $unit",pager.currentPage>0) {
            scope.launch {pager.animateScrollToPage(pager.currentPage-1)}
        }
        TextButton(onClick=overview ?: {jump=true},modifier=Modifier.semantics {contentDescription="Go to $unit"}) {
            if(overview!=null) {
                ChromeSymbol(ChromeIcon.GRID,Modifier.size(16.dp),MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
            }
            Text("${pager.currentPage+1} / ${pager.pageCount}",style=SettingsType.paneTitle.copy(fontFamily=MonoUi))
        }
        ChromeButton(ChromeIcon.RIGHT,"Next $unit",pager.currentPage+1<pager.pageCount) {
            scope.launch {pager.animateScrollToPage(pager.currentPage+1)}
        }
    }
    if(jump) NumberPrompt("Go to $unit",unit.replaceFirstChar {it.uppercase()},pager.pageCount,{jump=false}) {page->
        scope.launch {pager.scrollToPage(page-1)}
    }
}

@Composable private fun PdfPage(pdf: FilePreview.Pdf,index: Int,current: Boolean,toggle: ()->Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(),contentAlignment=Alignment.Center) {
        val width=constraints.maxWidth
        val page by produceState<Result<Bitmap>?>(null,pdf,index,width) {
            value=try {Result.success(withContext(Dispatchers.IO) {pdf.render(index,width)})}
            catch(canceled: CancellationException) {throw canceled}
            catch(error: Exception) {Result.failure(error)}
        }
        val bitmap=page?.getOrNull()
        when {
            page==null -> CircularProgressIndicator()
            bitmap==null -> Text("Couldn’t display page ${index+1}.",style=SettingsType.body)
            else -> {
                val zoom=rememberPreviewZoom(bitmap.width,bitmap.height)
                val onTap by rememberUpdatedState(toggle)
                LaunchedEffect(current) {if(!current && zoom.zoomed) zoom.zoomTo(1f)}
                Image(remember(bitmap) {bitmap.asImageBitmap()},"Page ${index+1}",
                    Modifier.fillMaxSize().previewGestures(zoom) {onTap()}.zoomLayer(zoom))
            }
        }
    }
}

@Composable internal fun NumberPrompt(title: String,label: String,last: Int,dismiss: ()->Unit,go: (Int)->Unit) {
    var value by remember {mutableStateOf("")}
    val focus=remember {FocusRequester()}
    val number=value.toIntOrNull()?.takeIf {it in 1..last}
    fun submit() {if(number!=null) {dismiss();go(number)}}
    AlertDialog(onDismissRequest=dismiss,title={Text(title,style=SettingsType.title)},text={
        OutlinedTextField(value,{if(it.length<=10 && it.all(Char::isDigit)) value=it},
            Modifier.fillMaxWidth().focusRequester(focus),singleLine=true,label={Text(label)},
            supportingText={Text("1 – $last")},isError=value.isNotEmpty() && number==null,
            keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number,imeAction=ImeAction.Go),
            keyboardActions=KeyboardActions(onGo={submit()}))
        LaunchedEffect(Unit) {focus.requestFocus()}
    },confirmButton={TextButton(onClick=::submit,enabled=number!=null) {Text("Go")}},
        dismissButton={TextButton(onClick=dismiss) {Text("Cancel")}})
}
