package com.downloadmaster.feature.videograbber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaDetectorTest {
    @Test fun detectsMedia() {
        assertEquals(MediaType.VIDEO, MediaDetector.detect("https://a.b/v.mp4?sig=1"))
        assertEquals(MediaType.STREAM_PLAYLIST, MediaDetector.detect("https://a.b/live.m3u8"))
        assertEquals(MediaType.AUDIO, MediaDetector.detect("https://a.b/x", "audio/mpeg"))
        assertNull(MediaDetector.detect("https://a.mp4.example/page"))
    }
}
