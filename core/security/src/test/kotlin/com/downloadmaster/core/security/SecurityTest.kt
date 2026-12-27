package com.downloadmaster.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityTest {
    private fun reason(url: String) = (UrlValidator.validate(url) as UrlCheck.Rejected).reason

    @Test fun acceptsWebLinks() {
        assertTrue(UrlValidator.validate(" https://example.com/a.zip ") is UrlCheck.Valid)
        assertTrue(UrlValidator.validate("HTTP://example.com") is UrlCheck.Valid)
    }

    @Test fun rejectsTorrentAndOtherSchemes() {
        assertEquals(UrlRejection.TORRENT, reason("magnet:?xt=urn:btih:abc"))
        assertEquals(UrlRejection.TORRENT, reason("https://example.com/file.TORRENT?x=1"))
        assertEquals(UrlRejection.UNSUPPORTED_SCHEME, reason("ftp://example.com/a"))
        assertEquals(UrlRejection.INVALID, reason("not a url"))
        assertEquals(UrlRejection.EMPTY, reason("  "))
    }

    @Test fun sanitizesNames() {
        assertEquals("_.._etc_passwd", FileNames.sanitize("../../etc/passwd"))
        assertEquals("download", FileNames.fromUrl("https://example.com"))
        assertEquals("my file.pdf", FileNames.fromUrl("https://example.com/x/my%20file.pdf?t=1"))
        assertEquals("a+b.txt", FileNames.fromUrl("https://example.com/a+b.txt"))
        assertEquals("r.zip", FileNames.fromContentDisposition("attachment; filename=\"r.zip\""))
        val long = FileNames.sanitize("م".repeat(300) + ".mp4")
        assertTrue(long.toByteArray().size <= 200 && long.endsWith(".mp4"))
    }
}
