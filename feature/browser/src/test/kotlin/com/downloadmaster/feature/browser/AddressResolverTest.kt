package com.downloadmaster.feature.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressResolverTest {
    @Test fun resolves() {
        assertEquals("https://example.com", AddressResolver.resolve("example.com"))
        assertEquals("http://a.b/c", AddressResolver.resolve(" http://a.b/c "))
        assertEquals("https://www.google.com/search?q=two+words", AddressResolver.resolve("two words"))
        assertNull(AddressResolver.resolve("  "))
    }
}
