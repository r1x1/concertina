package io.github.r1x1.concertina

import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.widget.ImageView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.roundToInt

@Composable internal fun BoxWithConstraintsScope.rememberPreviewZoom(sourceWidth: Int,sourceHeight: Int): PreviewZoom {
    val scope=rememberCoroutineScope()
    val decay=rememberSplineBasedDecay<Float>()
    val width=constraints.maxWidth.coerceAtLeast(1)
    val height=constraints.maxHeight.coerceAtLeast(1)
    val zoom=remember(sourceWidth,sourceHeight,decay) {
        PreviewZoom(scope,decay,width,height,sourceWidth,sourceHeight)
    }
    SideEffect {zoom.resize(width,height)}
    DisposableEffect(zoom) {onDispose {zoom.stop()}}
    return zoom
}

@Composable internal fun TerminalPictureViewer(image: TerminalImage,close: ()->Unit) {
    val bitmap=image.bitmap ?: return
    val resources=LocalResources.current
    val picture=remember(bitmap,resources) {
        FilePreview.Picture(bitmap.toDrawable(resources),bitmap.width,bitmap.height)
    }
    val title="Codex image"
    PreviewDialog(title,close) {
        MediaTheme {PictureViewer(title,picture,close) {ViewerTitle(title,it,true,close)}}
    }
}

@Composable internal fun PictureViewer(
    name: String,picture: FilePreview.Picture,close: ()->Unit,header: @Composable (String)->Unit,
) {
    var controls by remember {mutableStateOf(true)}
    var turns by remember {mutableIntStateOf(0)}
    var light by remember {mutableStateOf(false)}
    val animation=picture.drawable as? AnimatedImageDrawable
    var playing by remember {mutableStateOf(true)}
    ViewerSystemBars(!controls)
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val sideways=turns%2==1
        val zoom=rememberPreviewZoom(if(sideways) picture.height else picture.width,if(sideways) picture.width else picture.height)
        val background=if(light) Color.White else Color.Black
        val toggle={controls=!controls}
        Box(Modifier.fillMaxSize()
            .drawBehind {drawRect(background,alpha=1f-zoom.pullFraction)}
            .previewGestures(zoom,close,toggle)
            .semantics {onClick("Toggle controls") {toggle();true}}) {
            val layer=Modifier.fillMaxSize().zoomLayer(zoom).quarterTurns(turns)
            val drawable=picture.drawable
            if(drawable is BitmapDrawable) {
                Image(remember(drawable) {drawable.bitmap.asImageBitmap()},name,
                    layer.pictureDetailLayer(picture,drawable.bitmap,zoom,turns))
            } else {
                AndroidView(factory={context->
                    ImageView(context).apply {
                        contentDescription=name
                        scaleType=ImageView.ScaleType.FIT_CENTER
                        setImageDrawable(drawable)
                    }
                },modifier=layer,onRelease={it.setImageDrawable(null)})
            }
            if(animation!=null) {
                LifecycleResumeEffect(animation,playing) {
                    if(playing) {
                        animation.repeatCount=AnimatedImageDrawable.REPEAT_INFINITE
                        animation.start()
                    }
                    onPauseOrDispose {animation.stop()}
                }
            }
        }
        MediaOverlay(controls,Modifier.graphicsLayer {alpha=(1f-5*zoom.pullFraction).coerceAtLeast(0f)}) {
            MediaHeading {
                val dimensions="${picture.width} × ${picture.height}"
                header(if(animation==null) dimensions else "$dimensions · Animated")
            }
            Surface(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(bottom=18.dp),shape=CircleShape,color=Color(0xCF202124)) {
                Row(Modifier.padding(horizontal=4.dp,vertical=2.dp),verticalAlignment=Alignment.CenterVertically) {
                    if(animation!=null) {
                        ChromeButton(if(playing) ChromeIcon.PAUSE else ChromeIcon.PLAY,
                            if(playing) "Pause animation" else "Play animation") {playing=!playing}
                    }
                    ZoomButtons(zoom)
                    ChromeButton(ChromeIcon.ROTATE,"Rotate clockwise") {turns=(turns+1)%4}
                    ChromeButton(if(light) ChromeIcon.MOON else ChromeIcon.SUN,
                        if(light) "Dark background" else "Light background") {light=!light}
                }
            }
        }
    }
}

@Composable internal fun ZoomButtons(zoom: PreviewZoom) {
    val zoomed by remember(zoom) {derivedStateOf {zoom.zoomed}}
    val canZoom by remember(zoom) {derivedStateOf {zoom.scale<zoom.limit-.01f}}
    ChromeButton(ChromeIcon.MINUS,"Zoom out",zoomed) {zoom.zoomTo(zoom.scale/1.6f)}
    TextButton(onClick={zoom.toggle()},modifier=Modifier.widthIn(min=64.dp)
        .semantics {contentDescription=if(zoomed) "Fit to screen" else "Zoom to fill"},
        contentPadding=PaddingValues(horizontal=4.dp)) {
        Text(if(zoomed) "${(zoom.scale*100).roundToInt()}%" else "Fit",
            style=SettingsType.section.copy(fontFamily=MonoUi),color=MaterialTheme.colorScheme.onSurface)
    }
    ChromeButton(ChromeIcon.ADD,"Zoom in",canZoom) {zoom.zoomTo(zoom.scale*1.6f)}
}

@Composable internal fun MediaOverlay(visible: Boolean,modifier: Modifier=Modifier,content: @Composable BoxScope.()->Unit) {
    AnimatedVisibility(visible,enter=fadeIn(tween(140)),exit=fadeOut(tween(140))) {
        Box(modifier.fillMaxSize(),content=content)
    }
}

@Composable internal fun MediaHeading(content: @Composable ()->Unit) {
    Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xE6000000),Color(0xA6000000),Color.Transparent)))
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top+WindowInsetsSides.Horizontal))
        .padding(bottom=32.dp)) {content()}
}

/** Keep the activity in its original orientation. Rotate only the measured media surface. */
internal fun Modifier.quarterTurns(turns: Int): Modifier=layout {measurable,constraints->
    val width=constraints.maxWidth
    val height=constraints.maxHeight
    val child=measurable.measure(if(turns%2==0) constraints else Constraints.fixed(height,width))
    layout(width,height) {
        child.placeWithLayer((width-child.width)/2,(height-child.height)/2) {rotationZ=90f*turns}
    }
}
