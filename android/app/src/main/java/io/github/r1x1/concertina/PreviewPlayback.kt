package io.github.r1x1.concertina

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.annotation.OptIn
import androidx.compose.runtime.*
import androidx.media3.common.*
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.FileDescriptorDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import java.util.Locale
import kotlin.math.roundToLong

internal fun playbackTime(ms: Long): String {
    val seconds=ms.coerceAtLeast(0L)/1000L
    return if(seconds<3600) String.format(Locale.ROOT,"%d:%02d",seconds/60,seconds%60)
    else String.format(Locale.ROOT,"%d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60)
}

internal fun seekPosition(position: Long,delta: Long,duration: Long)=(position+delta).coerceIn(0L,duration.coerceAtLeast(0L))

// The timeline spans the entire file. A horizontal drag on a long movie is for fine adjustments.
internal fun videoScrubPosition(start: Long,distance: Float,width: Int,duration: Long): Long {
    val span=duration.coerceIn(0L,90_000L)
    val delta=distance.toDouble()/width.coerceAtLeast(1)*span
    return seekPosition(start,delta.roundToLong(),duration)
}

internal class MediaTrack(val group: TrackGroup,val index: Int,val label: String,val selected: Boolean)

internal fun trackLabel(label: String?,language: String?,number: Int): String {
    val name=language?.takeUnless {it.isBlank() || it=="und"}?.let {Locale.forLanguageTag(it).displayLanguage}
    return listOfNotNull(label?.takeIf {it.isNotBlank()},name?.takeIf {it.isNotBlank()})
        .distinct().joinToString(" · ").ifEmpty {"Track $number"}.take(120)
}

/** One player per visible preview. Only this file descriptor is a possible data source. */
@OptIn(UnstableApi::class)
@Stable
internal class PreviewPlayback private constructor(
    val player: ExoPlayer,private val fd: ParcelFileDescriptor,audio: Boolean,
): Player.Listener,AutoCloseable {
    var audioOnly by mutableStateOf(audio)
        private set
    var title by mutableStateOf("")
        private set
    var artist by mutableStateOf("")
        private set
    var videoSize by mutableStateOf(VideoSize.UNKNOWN)
        private set
    var duration by mutableLongStateOf(0L)
        private set
    var playing by mutableStateOf(false)
        private set
    var ended by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var audioFailure by mutableStateOf(false)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var muted by mutableStateOf(false)
        private set
    var seekable by mutableStateOf(false)
        private set
    var dragging by mutableStateOf(false)
        private set
    var scrubAt by mutableLongStateOf(0L)
        private set
    var captions by mutableStateOf<List<MediaTrack>>(emptyList())
        private set
    var audioTracks by mutableStateOf<List<MediaTrack>>(emptyList())
        private set
    var cues by mutableStateOf<List<Cue>>(emptyList())
        private set
    var artwork by mutableStateOf<ByteArray?>(null)
        private set
    var change by mutableIntStateOf(0)
        private set
    private var closed=false

    override fun onCues(cueGroup: CueGroup) {cues=cueGroup.cues}

    override fun onTracksChanged(tracks: Tracks) {
        fun choices(type: Int)=buildList {
            for(group in tracks.groups) {
                if(group.type!=type) continue
                for(i in 0 until group.length) {
                    if(!group.isTrackSupported(i)) continue
                    val format=group.getTrackFormat(i)
                    add(MediaTrack(group.mediaTrackGroup,i,trackLabel(format.label,format.language,size+1),group.isTrackSelected(i)))
                }
            }
        }
        captions=choices(C.TRACK_TYPE_TEXT)
        audioTracks=choices(C.TRACK_TYPE_AUDIO)
    }

    fun chooseTrack(track: MediaTrack?) {
        val type=track?.group?.type ?: C.TRACK_TYPE_TEXT
        val options=player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(type).setTrackTypeDisabled(type,track==null)
        if(track!=null) options.setOverrideForType(TrackSelectionOverride(track.group,track.index))
        player.trackSelectionParameters=options.build()
        if(type==C.TRACK_TYPE_TEXT) cues=emptyList()
    }

    override fun onEvents(player: Player,events: Player.Events) {
        if(closed) return
        val state=player.playbackState
        ended=state==Player.STATE_ENDED
        buffering=state==Player.STATE_BUFFERING
        playing=player.playWhenReady && !ended && state!=Player.STATE_IDLE
        duration=player.duration.coerceAtLeast(0L)
        seekable=duration>0 && player.isCurrentMediaItemSeekable
        speed=player.playbackParameters.speed
        muted=player.volume==0f
        videoSize=player.videoSize
        title=player.mediaMetadata.title?.toString().orEmpty()
        artist=player.mediaMetadata.artist?.toString().orEmpty()
        artwork=player.mediaMetadata.artworkData
        val tracks=player.currentTracks
        val hasVideo=tracks.containsType(C.TRACK_TYPE_VIDEO)
        if(!tracks.isEmpty) audioOnly=!hasVideo && tracks.containsType(C.TRACK_TYPE_AUDIO)
        val failedFormat=(player.playerError as? ExoPlaybackException)?.rendererFormat
        audioFailure=MimeTypes.isAudio(failedFormat?.sampleMimeType)
        error=when {
            audioFailure -> "This device couldn’t start the audio decoder."
            player.playerError!=null -> "This device couldn’t play the file."
            state==Player.STATE_READY && hasVideo && !tracks.isTypeSelected(C.TRACK_TYPE_VIDEO) ->
                "This device can’t decode the video track."
            state==Player.STATE_READY && audioOnly && !tracks.isTypeSelected(C.TRACK_TYPE_AUDIO) ->
                "This device can’t decode the audio track."
            else -> null
        }
        if(error!=null) player.pause()
        if(events.containsAny(Player.EVENT_POSITION_DISCONTINUITY,Player.EVENT_PLAYBACK_STATE_CHANGED)) change++
    }

    fun toggle() {
        if(playing) player.pause() else {
            if(ended) player.seekTo(0)
            player.play()
        }
    }

    fun skip(ms: Long) {
        if(seekable) player.seekTo(seekPosition(player.currentPosition,ms,duration))
    }

    fun scrub(ms: Long) {
        if(!seekable) return
        if(!dragging) {
            dragging=true
            player.isScrubbingModeEnabled=true
        }
        scrubAt=ms.coerceIn(0L,duration)
        player.seekTo(scrubAt)
    }

    fun finishScrub() {
        if(closed || !dragging) return
        player.isScrubbingModeEnabled=false
        dragging=false
        change++
    }

    fun pause() {
        if(!closed) {
            player.pause()
            finishScrub()
        }
    }

    override fun close() {
        closed=true
        player.removeListener(this)
        try {player.release()} finally {fd.close()}
    }

    companion object {
        fun open(context: Context,media: FilePreview.Media,withoutSound: Boolean=false): PreviewPlayback {
            val fd=media.open()
            var player: ExoPlayer?=null
            try {
                val renderers=DefaultRenderersFactory(context.applicationContext).setEnableDecoderFallback(true)
                player=ExoPlayer.Builder(context.applicationContext,renderers)
                    .setAudioAttributes(AudioAttributes.DEFAULT,true)
                    .setHandleAudioBecomingNoisy(true)
                    .build()
                val playback=PreviewPlayback(player,fd,media.audio)
                if(withoutSound) {
                    player.trackSelectionParameters=player.trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,true).build()
                }
                val length=fd.statSize.takeIf {it>=0} ?: C.LENGTH_UNSET.toLong()
                val source=ProgressiveMediaSource.Factory {
                    FileDescriptorDataSource(fd.fileDescriptor,0L,length)
                }.createMediaSource(MediaItem.fromUri(Uri.EMPTY))
                player.addListener(playback)
                player.setMediaSource(source)
                // Prepare a poster frame. The foreground viewer decides when to start playback.
                player.prepare()
                return playback
            } catch(failure: Exception) {
                player?.release()
                fd.close()
                throw failure
            }
        }
    }
}
