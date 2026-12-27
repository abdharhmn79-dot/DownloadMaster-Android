package com.downloadmaster.core.common

import com.downloadmaster.core.security.FileNames
import com.downloadmaster.core.security.UrlCheck
import com.downloadmaster.core.security.UrlRejection
import com.downloadmaster.core.security.UrlValidator
import javax.inject.Inject

sealed interface AddDownloadResult {
    data class Added(val id: Long) : AddDownloadResult
    data class Rejected(val reason: UrlRejection) : AddDownloadResult
}

class AddDownloadUseCase @Inject constructor(
    private val downloads: DownloadRepository,
    private val inspector: RemoteFileInspector,
) {
    suspend operator fun invoke(
        rawUrl: String,
        suggestedName: String? = null,
        mimeType: String? = null,
    ): AddDownloadResult {
        val check = when (val result = UrlValidator.validate(rawUrl)) {
            is UrlCheck.Rejected -> return AddDownloadResult.Rejected(result.reason)
            is UrlCheck.Valid -> result
        }
        // Inspection is best effort: an unreachable server must not lose the user's link.
        val info: RemoteFileInfo? = inspector.inspect(check.url).getOrElse { error ->
            downloads.logError(check.host, error.message ?: error.javaClass.simpleName)
            null
        }
        val name = FileNames.sanitize(suggestedName ?: info?.fileName ?: FileNames.fromUrl(check.url))
        val type = info?.mimeType ?: mimeType
        if (UrlValidator.isTorrent(name, type)) return AddDownloadResult.Rejected(UrlRejection.TORRENT)
        val id = downloads.add(
            NewDownload(check.url, name, type, info?.totalBytes, info?.supportsRanges ?: false),
        )
        return AddDownloadResult.Added(id)
    }
}
