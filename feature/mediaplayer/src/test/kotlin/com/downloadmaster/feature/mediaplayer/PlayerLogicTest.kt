package com.downloadmaster.feature.mediaplayer

import com.downloadmaster.core.files.Node
import java.nio.charset.Charset
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerLogicTest {
    private fun node(name: String) = Node("/d/$name", name, false, 1, 0)

    @Test fun resumesOnlyWhenWorthIt() {
        assertEquals(0, PlayerLogic.resumeAt(3_000, 100_000))
        assertEquals(50_000, PlayerLogic.resumeAt(50_000, 100_000))
        assertEquals(0, PlayerLogic.resumeAt(96_000, 100_000))
        assertEquals(50_000, PlayerLogic.resumeAt(50_000, 0))
    }

    @Test fun playlistHoldsTheSameKindInNaturalOrder() {
        val folder = listOf("e10.mkv", "e2.mkv", "song.mp3", "e1.mp4", "notes.txt").map(::node)
        val (list, index) = PlayerLogic.playlist(node("e2.mkv"), folder)
        assertEquals(listOf("e1.mp4", "e2.mkv", "e10.mkv"), list.map { it.name })
        assertEquals(1, index)
        assertEquals(1, PlayerLogic.playlist(node("gone.mp4"), folder).first.size)
    }

    @Test fun findsSubtitlesBesideTheVideo() {
        val names = listOf("Film.srt", "film.ar.vtt", "film.ass", "film 2.srt", "film.txt", "filming.srt")
        assertEquals(listOf("Film.srt", "film.ar.vtt", "film.ass"), PlayerLogic.sidecarSubtitles("film.mkv", names))
        assertEquals("ar", PlayerLogic.subtitleLanguage("film.ar.vtt"))
        assertNull(PlayerLogic.subtitleLanguage("film.srt"))
        assertEquals("text/x-ssa", PlayerLogic.subtitleMime("a.ASS"))
        assertNull(PlayerLogic.subtitleMime("a.sub"))
    }

    @Test fun convertsOldArabicSubtitlesToUtf8() {
        val text = "1\n00:00:01,000 --> 00:00:02,000\nمرحباً بكم\n"
        val utf8 = text.toByteArray()
        assertArrayEquals(utf8, PlayerLogic.toUtf8(text.toByteArray(Charset.forName("windows-1256"))))
        assertArrayEquals(utf8, PlayerLogic.toUtf8(utf8))
        val utf16 = text.toByteArray(Charsets.UTF_16)
        assertArrayEquals(utf16, PlayerLogic.toUtf8(utf16))
    }
}
