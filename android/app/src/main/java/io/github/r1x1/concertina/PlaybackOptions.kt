package io.github.r1x1.concertina

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView

internal enum class PlaybackMenu { SPEED, TRACKS }

internal fun speedText(speed: Float)=speed.toString().removeSuffix(".0")+"×"

/** Draw the panel inside the rotated player so all controls stay in the user's orientation. */
@Composable internal fun PlaybackOptions(menu: PlaybackMenu,playback: PreviewPlayback,dismiss: ()->Unit) {
    BackHandler(onBack=dismiss)
    Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha=.54f)).clickable(onClick=dismiss))
        Surface(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp).widthIn(max=340.dp),
            shape=MaterialTheme.shapes.extraLarge,color=MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.padding(12.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Text(if(menu==PlaybackMenu.SPEED) "Playback speed" else "Audio and captions",
                        Modifier.weight(1f).padding(start=12.dp),style=SettingsType.paneTitle)
                    ChromeButton(ChromeIcon.CLOSE,"Close options",onClick=dismiss)
                }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if(menu==PlaybackMenu.SPEED) {
                        // Keep every speed in view even when the player is turned sideways.
                        for(row in listOf(.25f,.5f,.75f,1f,1.25f,1.5f,1.75f,2f).chunked(2)) {
                            Row {
                                for(speed in row) PlaybackChoice(speedText(speed),playback.speed==speed,Modifier.weight(1f)) {
                                    playback.player.setPlaybackSpeed(speed)
                                    dismiss()
                                }
                            }
                        }
                    } else {
                        if(playback.captions.isNotEmpty()) {
                            Text("Captions",Modifier.padding(12.dp),style=SettingsType.section,color=MaterialTheme.colorScheme.primary)
                            PlaybackChoice("Off",playback.captions.none {it.selected}) {playback.chooseTrack(null);dismiss()}
                            for(track in playback.captions) {
                                PlaybackChoice(track.label,track.selected) {if(!track.selected) playback.chooseTrack(track);dismiss()}
                            }
                        }
                        if(playback.audioTracks.size>1) {
                            Text("Audio",Modifier.padding(12.dp),style=SettingsType.section,color=MaterialTheme.colorScheme.primary)
                            for(track in playback.audioTracks) {
                                PlaybackChoice(track.label,track.selected) {if(!track.selected) playback.chooseTrack(track);dismiss()}
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun PlaybackChoice(label: String,checked: Boolean,modifier: Modifier=Modifier,choose: ()->Unit) {
    Row(modifier.fillMaxWidth().heightIn(min=48.dp).semantics {selected=checked}.clickable(onClick=choose)
        .padding(horizontal=12.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f),style=SettingsType.body,maxLines=2,overflow=TextOverflow.Ellipsis)
        if(checked) ChromeSymbol(ChromeIcon.CHECK,color=MaterialTheme.colorScheme.primary)
    }
}

@OptIn(UnstableApi::class)
@Composable internal fun BoxScope.VideoCaptions(playback: PreviewPlayback,controls: Boolean) {
    if(playback.cues.isEmpty()) return
    AndroidView(factory={context->
        SubtitleView(context).apply {
            setViewType(SubtitleView.VIEW_TYPE_CANVAS)
            setUserDefaultStyle()
            setUserDefaultTextSize()
        }
    },update={it.setCues(playback.cues)},
        modifier=Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .padding(bottom=if(controls) 128.dp else 0.dp).heightIn(max=380.dp).fillMaxSize())
}

internal fun decodeArtwork(data: ByteArray): Bitmap? {
    if(data.size>8*1024*1024) return null
    val options=BitmapFactory.Options().apply {inJustDecodeBounds=true}
    BitmapFactory.decodeByteArray(data,0,data.size,options)
    if(options.outWidth<=0 || options.outHeight<=0) return null
    var factor=1
    while(maxOf(options.outWidth,options.outHeight)/factor>768) factor*=2
    options.inSampleSize=factor
    options.inJustDecodeBounds=false
    return BitmapFactory.decodeByteArray(data,0,data.size,options)?.apply {prepareToDraw()}
}
