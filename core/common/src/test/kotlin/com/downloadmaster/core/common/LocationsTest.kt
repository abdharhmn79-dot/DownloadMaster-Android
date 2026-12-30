package com.downloadmaster.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocationsTest {
    @Test fun followsMovesAndDeletionsOfFilesAndFolders() {
        assertEquals("/b/f", relocatedPath("/a/f", "/a/f", "/b/f"))
        assertEquals("/new/x/f", relocatedPath("/old/x/f", "/old", "/new"))
        assertEquals("/older/f", relocatedPath("/older/f", "/old", "/new"))
        assertNull(relocatedPath("/old/f", "/old", null))
        assertEquals("content://t/document/b%2Ff", relocatedPath("content://t/document/a%2Ff", "content://t/document/a", "content://t/document/b"))
    }
}
