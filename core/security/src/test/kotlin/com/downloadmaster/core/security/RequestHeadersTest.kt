package com.downloadmaster.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RequestHeadersTest {
    @Test fun buildsHeaders() {
        assertEquals(
            mapOf("X-A" to "1:2", "Referer" to "https://a.b/صفحة", "Authorization" to "Bearer t"),
            RequestHeaders.build("https://a.b/صفحة", "", " Bearer t ", "X-A: 1:2\n\n"),
        )
    }

    @Test fun rejectsBadInput() {
        assertNull(RequestHeaders.build("", "", "", "Range: bytes=0-1"))
        assertNull(RequestHeaders.build("", "", "", "no separator"))
        assertNull(RequestHeaders.build("", "a=ب", "", ""))
        assertNull(RequestHeaders.build("", "a=1\nb=2", "", ""))
    }
}
