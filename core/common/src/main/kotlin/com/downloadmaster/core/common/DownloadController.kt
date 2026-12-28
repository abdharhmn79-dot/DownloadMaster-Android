package com.downloadmaster.core.common

import com.downloadmaster.core.security.UrlRejection
import kotlinx.coroutines.flow.StateFlow

/** Task management commands offered by the download engine. */
interface DownloadController {
    /** Live statistics of the downloads that are transferring right now. */
    val live: StateFlow<Map<Long, LiveStats>>

    /** Saved parts of a download, for display when it is not transferring. */
    suspend fun segments(id: Long): List<Segment>

    suspend fun pause(id: Long)
    suspend fun resume(id: Long)
    suspend fun cancel(id: Long)
    suspend fun retry(id: Long)
    suspend fun delete(id: Long, deleteFile: Boolean)
    suspend fun setPriority(id: Long, priority: DownloadPriority)
    suspend fun pauseAll()
    suspend fun resumeAll()

    /** Replaces an expired link; downloaded parts are kept if the file is unchanged. */
    suspend fun updateLink(id: Long, url: String): UrlRejection?
}
