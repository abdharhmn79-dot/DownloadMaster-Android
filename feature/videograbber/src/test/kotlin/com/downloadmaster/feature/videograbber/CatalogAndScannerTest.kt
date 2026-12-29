package com.downloadmaster.feature.videograbber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogAndScannerTest {
    private val none = emptyMap<String, String>()

    @Test fun catalogKeepsMediaAndSkipsSegments() {
        val catalog = MediaCatalog()
        catalog.startPage("https://a.b/watch")
        catalog.add("https://a.b/v.mp4?t=1", none)
        catalog.add("https://a.b/v.mp4?t=1", none)
        catalog.add("https://a.b/seg-1.m4s", none, MediaType.VIDEO)
        catalog.add("https://a.b/1.ts", none)
        catalog.add("blob:https://a.b/123", none, MediaType.VIDEO)
        catalog.add("https://a.b/page", none)
        catalog.add("https://a.b/stream", none, MediaType.VIDEO)
        catalog.add("https://a.b/master.m3u8", none)
        assertEquals(
            listOf("https://a.b/master.m3u8", "https://a.b/v.mp4?t=1", "https://a.b/stream"),
            catalog.state.value.items.map { it.url },
        )
        catalog.hide(listOf("https://a.b/stream"))
        catalog.add("https://a.b/stream", none, MediaType.VIDEO)
        assertEquals(2, catalog.state.value.items.size)
        catalog.startPage("https://a.b/other")
        assertEquals(0, catalog.state.value.items.size)
    }

    @Test fun parsesTheScriptResult() {
        val json = "\"title\\tمقطع \\\"جديد\\\"\\nposter\\thttps://a.b/p.jpg\\n" +
            "video\\thttps://a.b/v.mp4\\nlink\\thttps://a.b/l.m3u8?x=1\\u0026y=2\\nvideo\\thttps://a.b/v.mp4\""
        val scan = PageScanner.parse(json)!!
        assertEquals("مقطع \"جديد\"", scan.title)
        assertEquals("https://a.b/p.jpg", scan.posterUrl)
        assertEquals(
            listOf(
                ScannedMedia("https://a.b/v.mp4", MediaType.VIDEO),
                ScannedMedia("https://a.b/l.m3u8?x=1&y=2", null),
            ),
            scan.media,
        )
        assertNull(PageScanner.parse("null"))
    }
}
