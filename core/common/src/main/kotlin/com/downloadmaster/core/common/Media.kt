package com.downloadmaster.core.common

enum class StreamType { HLS, DASH }

/** Which tracks of a playlist or manifest a download wants. Null keys mean "best". */
data class StreamSpec(val type: StreamType, val video: String?, val audio: String?, val audioOnly: Boolean = false) {
    fun encode(): String = listOf(type.name, video.orEmpty(), audio.orEmpty(), if (audioOnly) "audio" else "")
        .joinToString("\n")

    companion object {
        fun decode(value: String): StreamSpec? {
            val fields = value.split('\n')
            val type = StreamType.entries.firstOrNull { it.name == fields[0] } ?: return null
            return StreamSpec(
                type,
                fields.getOrNull(1)?.ifEmpty { null },
                fields.getOrNull(2)?.ifEmpty { null },
                fields.getOrNull(3) == "audio",
            )
        }

        fun forUrl(url: String): String? {
            val path = url.substringBefore('#').substringBefore('?').lowercase()
            val type = when {
                path.endsWith(".m3u8") -> StreamType.HLS
                path.endsWith(".mpd") -> StreamType.DASH
                else -> return null
            }
            return StreamSpec(type, null, null).encode()
        }
    }
}

/** Why a detected item cannot be downloaded. */
enum class MediaBlock { PROTECTED, LIVE, UNSUPPORTED }

data class MediaVariant(
    /** [StreamSpec] for HLS and DASH; null for a plain file. */
    val stream: String?,
    val extension: String,
    val audioOnly: Boolean,
    val width: Int? = null,
    val height: Int? = null,
    val bitsPerSecond: Long? = null,
    val codecs: String? = null,
    val language: String? = null,
    /** An estimate from the bitrate for streams, exact for files. */
    val sizeBytes: Long? = null,
)

data class MediaAnalysis(
    val type: StreamType?,
    val variants: List<MediaVariant>,
    val durationSeconds: Long? = null,
    val blocked: MediaBlock? = null,
    /** Playlists listed by this one, so they are not offered a second time. */
    val children: List<String> = emptyList(),
)

interface MediaAnalyzer {
    suspend fun analyze(url: String, headers: Map<String, String>): Result<MediaAnalysis>

    /** Small resources such as thumbnails; null if unavailable or larger than the limit. */
    suspend fun fetchImage(url: String, headers: Map<String, String>): ByteArray?
}
