package com.downloadmaster.feature.cloud

import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadStatus

data class CloudAccount(val providerId: String, val displayName: String)

/** Contract that concrete cloud integrations implement in a later phase. */
interface CloudProvider {
    val id: String
    suspend fun connectedAccount(): CloudAccount?
    suspend fun upload(download: Download): Result<String>
}

/** Only finished downloads may leave the device. */
fun Download.isUploadable(): Boolean = status == DownloadStatus.COMPLETED
