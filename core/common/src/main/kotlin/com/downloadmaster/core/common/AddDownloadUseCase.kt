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
        options: DownloadOptions = DownloadOptions(),
    ): AddDownloadResult {
        val check = when (val result = UrlValidator.validate(rawUrl)) {
            is UrlCheck.Rejected -> return AddDownloadResult.Rejected(result.reason)
            is UrlCheck.Valid -> result
        }
        // Inspection is best effort: an unreachable server must not lose the user's link.
        // Links that need cookies or authorization are probed by the engine, which protects those headers.
        // A pasted playlist or manifest link means "download the video", not the text file.
        val stream = options.stream ?: StreamSpec.forUrl(check.url)
        val info: RemoteFileInfo? = if (options.headers.isNotEmpty() || stream != null || options.source != null) {
            null
        } else {
            inspector.inspect(check.url).getOrElse { error ->
                downloads.logError(check.host, error.message ?: error.javaClass.simpleName)
                null
            }
        }
        val chosen = suggestedName?.takeIf { it.isNotBlank() }
        val name = FileNames.sanitize(chosen ?: info?.fileName ?: FileNames.fromUrl(check.url))
        val type = info?.mimeType ?: mimeType
        if (UrlValidator.isTorrent(name, type)) return AddDownloadResult.Rejected(UrlRejection.TORRENT)
        val id = downloads.add(
            NewDownload(
                check.url, name, type, info?.totalBytes, info?.supportsRanges ?: false,
                nameFixed = chosen != null, options = options.copy(stream = stream),
            ),
        )
        return AddDownloadResult.Added(id)
    }
}
