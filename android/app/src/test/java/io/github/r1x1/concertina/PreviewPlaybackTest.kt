package io.github.r1x1.concertina

import org.junit.Assert.*
import org.junit.Test

class PreviewPlaybackTest {
    @Test fun containerBrandsDisambiguateCameraImagesFromVideoAndAudio() {
        fun kind(magic: String,name: String="data.bin")=previewKind(magic.toByteArray(Charsets.ISO_8859_1),name)
        assertEquals(PreviewKind.PICTURE,kind("....ftypheic"))
        assertEquals(PreviewKind.PICTURE,kind("....ftypavif"))
        assertEquals(PreviewKind.PICTURE,kind("RIFF....WEBP"))
        assertEquals(PreviewKind.PICTURE,kind("GIF89a","f.mp4"))
        assertEquals(PreviewKind.VIDEO,kind("....ftypmp42"))
        assertEquals(PreviewKind.VIDEO,kind("....ftypisom","foo.mov"))
        assertEquals(PreviewKind.VIDEO,kind("\u001a\u0045\u00df\u00a3"))
        assertEquals(PreviewKind.AUDIO,kind("....ftypM4A "))
        assertEquals(PreviewKind.AUDIO,kind("....ftypisom","a.M4A"))
        assertEquals(PreviewKind.AUDIO,kind("RIFF....WAVE"))
        assertEquals(PreviewKind.TEXT,kind("BMP file format","definition.txt"))
        assertEquals(PreviewKind.PDF,kind("%PDF-1.5"))
    }

    @Test fun seekAndDurationAtBoundaries() {
        assertEquals("0:00",playbackTime(-1))
        assertEquals("0:09",playbackTime(9999))
        assertEquals("1:00:00",playbackTime(3_600_000))
        assertEquals("12:34:56",playbackTime(45_296_000))
        assertEquals(0L,seekPosition(1200,-10000,45000))
        assertEquals(45000L,seekPosition(42000,10000,45000))
        assertEquals(0L,seekPosition(0,10000,-1))
        assertEquals(15_000L,videoScrubPosition(5_000L,200f,400,20_000L))
        assertEquals(55_000L,videoScrubPosition(100_000L,-200f,400,3_600_000L))
        assertEquals(0L,videoScrubPosition(2_000L,-300f,400,25_000L))
        assertEquals(25_000L,videoScrubPosition(24_000L,300f,400,25_000L))
        assertEquals("Track 2",trackLabel("","und",2))
        assertEquals("Director commentary",trackLabel("Director commentary",null,1))
    }
}
