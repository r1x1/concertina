package io.github.r1x1.concertina

import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable internal fun MediaViewer(file: ViewerFile,media: FilePreview.Media) {
    var attempt by remember(media) {mutableIntStateOf(0)}
    var silent by remember(media) {mutableStateOf(false)}
    key(media,attempt) {
        MediaSession(file,media,silent) {withoutSound->
            silent=withoutSound
            attempt++
        }
    }
}

@Composable private fun MediaSession(file: ViewerFile,media: FilePreview.Media,silent: Boolean,retry: (Boolean)->Unit) {
    val context=LocalContext.current
    var session by remember(media) {mutableStateOf<Result<PreviewPlayback>?>(null)}
    DisposableEffect(media) {
        val opened=runCatching {PreviewPlayback.open(context,media,silent)}
        session=opened
        onDispose {opened.getOrNull()?.close()}
    }
    val playback=session?.getOrNull()
    val error=playback?.error ?: if(session?.isFailure==true) "Couldn’t start the media player." else null
    Box(Modifier.fillMaxSize().background(Color.Black),contentAlignment=Alignment.Center) {
        if(playback==null || error!=null) {
            ViewerSystemBars()
            Box(Modifier.align(Alignment.TopCenter)) {MediaHeading {ViewerHeader(file,file.size,overlay=true)}}
        }
        when {
            error!=null -> {
                Column(Modifier.padding(24.dp),horizontalAlignment=Alignment.CenterHorizontally,
                    verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text(error,textAlign=TextAlign.Center)
                    FilledTonalButton(onClick={retry(false)}) {Text("Try again")}
                    if(playback?.audioFailure==true && !playback.audioOnly && !silent) {
                        TextButton(onClick={retry(true)}) {Text("Play without sound")}
                    }
                }
            }
            playback!=null -> PlayerScreen(file,playback,silent)
            else -> CircularProgressIndicator()
        }
    }
}

@Composable private fun PlayerScreen(file: ViewerFile,playback: PreviewPlayback,silent: Boolean) {
    val audio=playback.audioOnly
    val view=LocalView.current
    val accessibility=LocalAccessibilityManager.current
    var visible by remember {mutableStateOf(true)}
    var rotated by remember {mutableStateOf(false)}
    var fill by remember {mutableStateOf(false)}
    var menu by remember {mutableStateOf<PlaybackMenu?>(null)}
    var interaction by remember {mutableIntStateOf(0)}
    var skipped by remember {mutableIntStateOf(0)}
    val show=audio || visible || playback.dragging || menu!=null
    val video=playback.videoSize
    val detail=when {
        audio -> "Audio"
        video.width>0 -> "${video.width} × ${video.height}"
        else -> "Video"
    }
    ViewerSystemBars(!show)
    val gallery=LocalFileGallery.current
    val options=LocalFileHandling.current
    // Apply defaults only on the first foreground entry. Coming back to the app
    // must never resume sound or overwrite the user's volume choice.
    var firstResume by remember(playback) {mutableStateOf(true)}
    LifecycleResumeEffect(playback) {
        if(firstResume) {
            firstResume=false
            if(options.muteVideos && !audio) playback.player.volume=0f
            if(options.autoplay) playback.player.play()
        }
        onPauseOrDispose {playback.pause()}
    }
    DisposableEffect(view,playback.playing) {
        val previous=view.keepScreenOn
        if(playback.playing) view.keepScreenOn=true
        onDispose {view.keepScreenOn=previous}
    }
    LaunchedEffect(playback.playing) {
        if(!playback.playing) visible=true
    }
    LaunchedEffect(show,playback.playing,playback.dragging,menu,interaction) {
        if(!audio && playback.playing && visible && !playback.dragging && menu==null) {
            delay(accessibility?.calculateRecommendedTimeoutMillis(3200,containsIcons=true,containsControls=true) ?: 3200)
            visible=false
        }
    }
    LaunchedEffect(skipped,interaction) {
        if(skipped!=0) {
            delay(650)
            skipped=0
        }
    }
    fun skip(seconds: Int) {
        if(!playback.seekable) return
        playback.skip(seconds*1000L)
        skipped=if(skipped*seconds>0) skipped+seconds else seconds
        interaction++
    }
    val surface=if(rotated && !audio) Modifier.windowInsetsPadding(WindowInsets.safeDrawing).quarterTurns(1) else Modifier
    Box(Modifier.fillMaxSize().then(surface).clipToBounds()) {
        if(audio) {
            AudioTitle(file,playback)
        } else {
            val aspect=(video.width*video.pixelWidthHeightRatio/video.height).takeIf {it.isFinite() && it>0}
                ?.coerceIn(.1f,10f) ?: (16f/9f)
            VideoSurface(playback,aspect,fill)
            VideoCaptions(playback,show)
            Box(Modifier.fillMaxSize().pointerInput(playback) {
                detectTapGestures(onTap={visible=!visible;interaction++},onDoubleTap={at->
                    when {
                        at.x<size.width*.4f -> skip(-10)
                        at.x>size.width*.6f -> skip(10)
                        else -> playback.toggle()
                    }
                })
            }.pointerInput(playback,playback.seekable,gallery) {
                if(!playback.seekable || gallery) return@pointerInput
                var start=0L
                var distance=0f
                detectHorizontalDragGestures(onDragStart={
                    start=playback.player.currentPosition
                    distance=0f
                    skipped=0
                    interaction++
                },onDragEnd=playback::finishScrub,onDragCancel=playback::finishScrub) {_,dx->
                    distance+=dx
                    playback.scrub(videoScrubPosition(start,distance,size.width,playback.duration))
                }
            })
        }
        MediaOverlay(show) {
            MediaHeading {ViewerHeader(file,detail,overlay=true,onDetails=playback::pause)}
            if(!playback.dragging || audio) Row(Modifier.align(Alignment.Center)
                .padding(top=if(audio) 142.dp else 0.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(24.dp)) {
                SkipButton(false,playback.seekable) {skip(-10)}
                if(playback.buffering && !playback.dragging) {
                    Box(Modifier.size(68.dp),contentAlignment=Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(34.dp),color=Color.White)
                    }
                } else {
                    FilledIconButton(onClick={playback.toggle();interaction++},modifier=Modifier.size(68.dp)
                        .semantics {contentDescription=when {
                            playback.ended -> "Replay"
                            playback.playing -> "Pause"
                            else -> "Play"
                        }},colors=IconButtonDefaults.filledIconButtonColors(containerColor=Color.White)) {
                        ChromeSymbol(when {
                            playback.ended -> ChromeIcon.REFRESH
                            playback.playing -> ChromeIcon.PAUSE
                            else -> ChromeIcon.PLAY
                        },Modifier.size(30.dp),Color.Black)
                    }
                }
                SkipButton(true,playback.seekable) {skip(10)}
            }
            MediaFooter {
                Column(Modifier.padding(horizontal=10.dp)) {Timeline(playback)}
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    if(!silent) ChromeButton(if(playback.muted) ChromeIcon.MUTED else ChromeIcon.VOLUME,
                        if(playback.muted) "Unmute" else "Mute") {
                        playback.player.volume=if(playback.muted) 1f else 0f
                        interaction++
                    }
                    TextButton(onClick={menu=PlaybackMenu.SPEED},modifier=Modifier.semantics {contentDescription="Playback speed"}) {
                        Text(speedText(playback.speed),color=Color.White)
                    }
                    if(playback.captions.isNotEmpty() || playback.audioTracks.size>1) {
                        ChromeButton(ChromeIcon.CAPTIONS,"Audio and captions") {menu=PlaybackMenu.TRACKS}
                    }
                    Spacer(Modifier.weight(1f))
                    if(!audio) {
                        ChromeButton(if(fill) ChromeIcon.UNZOOM else ChromeIcon.ZOOM,if(fill) "Fit video" else "Fill screen") {
                            fill=!fill
                            interaction++
                        }
                        ChromeButton(ChromeIcon.ROTATE,if(rotated) "Portrait" else "Landscape") {
                            rotated=!rotated
                            interaction++
                        }
                    }
                }
            }
        }
        if(playback.dragging && !audio) {
            ScrubTime(playback)
        } else if(skipped!=0) {
            Surface(Modifier.align(Alignment.Center).offset(y=(-68).dp),shape=CircleShape,color=Color(0xCF101012)) {
                Text((if(skipped>0) "+" else "")+"$skipped s",Modifier.padding(horizontal=16.dp,vertical=8.dp),
                    color=Color.White,style=SettingsType.paneTitle)
            }
        }
        menu?.let {PlaybackOptions(it,playback) {menu=null}}
    }
}

@Composable private fun BoxScope.ScrubTime(playback: PreviewPlayback) {
    val time=playback.scrubAt
    Surface(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(top=68.dp),
        shape=CircleShape,color=Color(0xD9202124)) {
        Text(playbackTime(time)+"."+((time%1000)/10).toString().padStart(2,'0'),
            Modifier.padding(horizontal=16.dp,vertical=8.dp),style=SettingsType.paneTitle.copy(fontFamily=MonoUi))
    }
}

@Composable private fun Timeline(playback: PreviewPlayback) {
    var clock by remember(playback) {mutableLongStateOf(0L)}
    val position=if(playback.dragging) playback.scrubAt else clock
    LaunchedEffect(playback.playing,playback.dragging,playback.change) {
        if(!playback.dragging) {
            do {
                clock=playback.player.currentPosition.coerceIn(0L,playback.duration)
                if(playback.playing) delay(200)
            } while(playback.playing)
        }
    }
    DisposableEffect(playback) {onDispose {playback.finishScrub()}}
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        val style=SettingsType.detail.copy(fontFamily=MonoUi)
        Text(playbackTime(position),style=style,color=Color.White)
        Text(if(playback.duration>0) playbackTime(playback.duration) else "–:––",style=style,color=Color.White)
    }
    Slider(value=position.toFloat(),valueRange=0f..playback.duration.coerceAtLeast(1L).toFloat(),
        onValueChange={playback.scrub(it.toLong())},onValueChangeFinished=playback::finishScrub,
        enabled=playback.seekable,modifier=Modifier.semantics {contentDescription="Playback position"},
        colors=SliderDefaults.colors(thumbColor=Color.White,activeTrackColor=Color.White,inactiveTrackColor=Color.White.copy(.3f)))
}

@Composable private fun SkipButton(forward: Boolean,enabled: Boolean,onClick: ()->Unit) {
    FilledIconButton(onClick=onClick,enabled=enabled,
        modifier=Modifier.size(50.dp).semantics {contentDescription=if(forward) "Forward 10 seconds" else "Back 10 seconds"},
        colors=IconButtonDefaults.filledIconButtonColors(containerColor=Color(0xA6000000),contentColor=Color.White)) {
        Box(contentAlignment=Alignment.Center) {
            ChromeSymbol(ChromeIcon.ROTATE,Modifier.size(32.dp).graphicsLayer {scaleX=if(forward) 1f else -1f},LocalContentColor.current)
            Text("10",style=SettingsType.section,maxLines=1)
        }
    }
}

@Composable private fun BoxScope.AudioTitle(file: ViewerFile,playback: PreviewPlayback) {
    val bytes=playback.artwork
    val cover by produceState<android.graphics.Bitmap?>(null,bytes) {
        value=if(bytes==null) null else withContext(Dispatchers.IO) {decodeThumbnail(bytes)}
    }
    val colors=MaterialTheme.colorScheme
    val top=lerp(colors.surfaceContainerHigh,colors.primaryContainer,.25f)
    val bottom=colors.surfaceContainerLowest
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top,bottom))))
    Column(Modifier.align(Alignment.Center).padding(start=24.dp,end=24.dp,bottom=176.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(12.dp)) {
        val art=cover
        if(art==null) {
            Surface(shape=CircleShape,color=Color.White.copy(.09f)) {
                ChromeSymbol(ChromeIcon.MUSIC,Modifier.padding(32.dp).size(54.dp),Color.White)
            }
        } else {
            Surface(shape=MaterialTheme.shapes.large,color=Color.White.copy(.09f)) {
                Image(remember(art) {art.asImageBitmap()},"Album artwork",Modifier.size(158.dp),contentScale=ContentScale.Crop)
            }
        }
        Text(playback.title.ifBlank {file.name},style=SettingsType.title,textAlign=TextAlign.Center,
            maxLines=2,overflow=TextOverflow.Ellipsis)
        Text(playback.artist.ifBlank {file.target.location},color=Color.White.copy(.72f),style=SettingsType.body,
            maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

@Composable private fun VideoSurface(playback: PreviewPlayback,aspect: Float,fill: Boolean) {
    AndroidView(factory={context->TextureView(context).also(playback.player::setVideoTextureView)},
        onRelease={playback.player.clearVideoTextureView(it)},
        modifier=Modifier.fillMaxSize().layout {measurable,constraints->
            val w=constraints.maxWidth
            val h=constraints.maxHeight
            val height=if(fill) max(h.toFloat(),w/aspect) else min(h.toFloat(),w/aspect)
            val child=measurable.measure(Constraints.fixed((height*aspect).roundToInt(),height.roundToInt()))
            layout(w,h) {child.place((w-child.width)/2,(h-child.height)/2)}
        })
}
