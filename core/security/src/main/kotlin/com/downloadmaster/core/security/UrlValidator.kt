package com.downloadmaster.core.security

enum class UrlRejection { EMPTY, INVALID, UNSUPPORTED_SCHEME, TORRENT }

sealed interface UrlCheck {
    data class Valid(val url: String, val host: String) : UrlCheck
    data class Rejected(val reason: UrlRejection) : UrlCheck
}

/** Accepts plain http/https links only. Torrent and magnet links are refused by design. */
object UrlValidator {
    private val webUrl = Regex("""^https?://([^/?#\s]+)(\S*)$""", RegexOption.IGNORE_CASE)
    private const val TORRENT_MIME = "application/x-bittorrent"

    fun validate(raw: String): UrlCheck {
        val url = raw.trim()
        if (url.isEmpty()) return UrlCheck.Rejected(UrlRejection.EMPTY)
        if (url.startsWith("magnet:", ignoreCase = true)) return UrlCheck.Rejected(UrlRejection.TORRENT)
        val match = webUrl.matchEntire(url)
        if (match == null) {
            val reason = if ("://" in url && !url.startsWith("http", ignoreCase = true)) {
                UrlRejection.UNSUPPORTED_SCHEME
            } else {
                UrlRejection.INVALID
            }
            return UrlCheck.Rejected(reason)
        }
        val path = match.groupValues[2].substringBefore('?').substringBefore('#')
        if (isTorrent(path, null)) return UrlCheck.Rejected(UrlRejection.TORRENT)
        val host = match.groupValues[1].substringAfterLast('@')
        if (host.isEmpty() || host.startsWith(":")) return UrlCheck.Rejected(UrlRejection.INVALID)
        return UrlCheck.Valid(url, host)
    }

    fun isTorrent(fileName: String?, mimeType: String?): Boolean =
        fileName?.endsWith(".torrent", ignoreCase = true) == true ||
            mimeType?.substringBefore(';')?.trim().equals(TORRENT_MIME, ignoreCase = true)
}
