package com.downloadmaster.feature.videograbber

enum class MediaType { VIDEO, AUDIO, STREAM_PLAYLIST }

/** Classifies a network resource as downloadable media from its URL path or MIME type. */
object MediaDetector {
    private val video = setOf("mp4", "webm", "mkv", "mov", "3gp")
    private val audio = setOf("mp3", "m4a", "aac", "ogg", "opus", "flac", "wav")
    private val playlistExtensions = setOf("m3u8", "mpd")
    private val playlistMimes = setOf(
        "application/vnd.apple.mpegurl",
        "application/x-mpegurl",
        "application/dash+xml",
    )

    private val segmentExtensions = setOf("ts", "m4s", "cmfv", "cmfa", "key")

    /** Pieces of a stream; the playlist or manifest that lists them is what gets offered. */
    fun isSegment(url: String): Boolean = extensionOf(url) in segmentExtensions

    private fun extensionOf(url: String) = url.substringBefore('#').substringBefore('?')
        .substringAfterLast('/').substringAfterLast('.', "").lowercase()

    fun detect(url: String, mimeType: String? = null): MediaType? {
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase()
        val extension = extensionOf(url)
        return when {
            mime in playlistMimes || extension in playlistExtensions -> MediaType.STREAM_PLAYLIST
            mime?.startsWith("video/") == true || extension in video -> MediaType.VIDEO
            mime?.startsWith("audio/") == true || extension in audio -> MediaType.AUDIO
            else -> null
        }
    }
}
