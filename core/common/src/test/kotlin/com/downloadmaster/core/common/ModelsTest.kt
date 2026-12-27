package com.downloadmaster.core.common

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelsTest {
    @Test fun categorizesByExtensionThenMime() {
        assertEquals(FileCategory.VIDEO, FileCategory.of("a.MP4"))
        assertEquals(FileCategory.APP, FileCategory.of("a.apk", "application/zip"))
        assertEquals(FileCategory.AUDIO, FileCategory.of("stream", "audio/mpeg"))
        assertEquals(FileCategory.OTHER, FileCategory.of("stream"))
    }

    @Test fun progressHandlesUnknownSize() {
        val item = Download(1, "u", "f", null, 10, DownloadStatus.QUEUED, FileCategory.OTHER, 0)
        assertEquals(0f, item.progress, 0f)
        assertEquals(0.5f, item.copy(totalBytes = 20).progress, 0f)
    }
}
