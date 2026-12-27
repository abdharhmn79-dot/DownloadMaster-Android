package com.downloadmaster.feature.cloud

import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.FileCategory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudProviderTest {
    @Test fun onlyCompletedIsUploadable() {
        val item = Download(1, "u", "f", 1, 0, DownloadStatus.PAUSED, FileCategory.OTHER, 0)
        assertFalse(item.isUploadable())
        assertTrue(item.copy(status = DownloadStatus.COMPLETED).isUploadable())
    }
}
