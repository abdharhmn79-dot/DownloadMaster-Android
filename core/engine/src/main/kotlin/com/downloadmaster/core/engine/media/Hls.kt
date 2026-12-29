package com.downloadmaster.core.engine.media

import com.downloadmaster.core.common.MediaBlock
import java.nio.ByteBuffer
import okhttp3.HttpUrl

internal data class HlsVariant(
    val url: String,
    val bandwidth: Long,
    val width: Int?,
    val height: Int?,
    val codecs: String?,
    val audioGroup: String?,
) {
    val key get() = "${height ?: 0}@$bandwidth"
}

internal data class HlsAudio(
    val group: String,
    val name: String,
    val language: String?,
    val url: String?,
    val isDefault: Boolean,
) {
    val key get() = "$group/$name"
}

internal data class HlsMaster(val variants: List<HlsVariant>, val audios: List<HlsAudio>)

internal data class HlsPlaylist(val plan: TrackPlan, val seconds: Double)

/** RFC 8216. Supports NONE and AES-128 (with key URI); blocks DRM / SAMPLE-AES. */
internal object HlsParser {
    private val attribute = Regex("""([A-Z0-9-]+)=("[^"]*"|[^,]*)""")

    fun isPlaylist(text: String) = text.trimStart('\uFEFF', ' ', '\n', '\r').startsWith("#EXTM3U")

    fun isMaster(text: String) = "#EXT-X-STREAM-INF" in text

    private fun attributes(line: String): Map<String, String> =
        attribute.findAll(line.substringAfter(':')).associate { it.groupValues[1] to it.groupValues[2].trim('"') }

    private fun lines(text: String) = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }

    private fun resolve(base: HttpUrl, uri: String): String = base.resolve(uri)?.toString()
        ?: throw StreamBlocked(MediaBlock.UNSUPPORTED, "The playlist uses an address that is not http or https")

    private fun parseKey(line: String, base: HttpUrl): SegmentKey? {
        val values = attributes(line)
        val method = values["METHOD"]
        if (method == null || method == "NONE") return null
        if (method != "AES-128") {
            throw StreamBlocked(MediaBlock.PROTECTED, "The stream uses unsupported encryption ($method)")
        }
        val keyFormat = values["KEYFORMAT"]
        if (keyFormat != null && keyFormat != "identity") {
            throw StreamBlocked(MediaBlock.PROTECTED, "The stream uses DRM key format ($keyFormat)")
        }
        val rawUri = values["URI"]?.takeIf { it.isNotBlank() }
            ?: throw StreamBlocked(MediaBlock.PROTECTED, "Missing AES-128 key URI")
        val resolvedUri = resolve(base, rawUri)
        val ivHex = values["IV"]?.removePrefix("0x")?.removePrefix("0X")
        val ivBytes = if (ivHex != null && ivHex.length == 32) {
            ByteArray(16) { i -> ivHex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        } else {
            null
        }
        return SegmentKey(resolvedUri, ivBytes)
    }

    private fun sequenceIv(seq: Long): ByteArray =
        ByteBuffer.allocate(16).putLong(0L).putLong(seq).array()

    fun parseMaster(text: String, base: HttpUrl): HlsMaster {
        val variants = mutableListOf<HlsVariant>()
        val audios = mutableListOf<HlsAudio>()
        var pending: Map<String, String>? = null
        for (line in lines(text)) {
            when {
                line.startsWith("#EXT-X-SESSION-KEY") -> parseKey(line, base)
                line.startsWith("#EXT-X-STREAM-INF") -> pending = attributes(line)
                line.startsWith("#EXT-X-MEDIA:") -> {
                    val values = attributes(line)
                    if (values["TYPE"] == "AUDIO") {
                        audios += HlsAudio(
                            values["GROUP-ID"].orEmpty(), values["NAME"].orEmpty(), values["LANGUAGE"],
                            values["URI"]?.let { resolve(base, it) }, values["DEFAULT"] == "YES",
                        )
                    }
                }
                !line.startsWith("#") -> pending?.let { values ->
                    val size = values["RESOLUTION"]?.split('x')
                    variants += HlsVariant(
                        resolve(base, line), values["BANDWIDTH"]?.toLongOrNull() ?: 0,
                        size?.getOrNull(0)?.toIntOrNull(), size?.getOrNull(1)?.toIntOrNull(),
                        values["CODECS"], values["AUDIO"],
                    )
                    pending = null
                }
            }
        }
        return HlsMaster(variants.distinctBy { it.url }, audios)
    }

    fun parseMedia(text: String, base: HttpUrl): HlsPlaylist {
        val pieces = mutableListOf<StreamPiece>()
        var init: StreamPiece? = null
        var seconds = 0.0
        var pendingRange: String? = null
        var ended = false
        var currentKey: SegmentKey? = null
        var mediaSequence = 0L
        val nextOffset = HashMap<String, Long>()

        fun range(spec: String, url: String): LongRange {
            val length = spec.substringBefore('@').toLong()
            val start = if ('@' in spec) spec.substringAfter('@').toLong() else nextOffset[url] ?: 0
            nextOffset[url] = start + length
            return start until start + length
        }

        for (line in lines(text)) {
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") ->
                    mediaSequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                line.startsWith("#EXT-X-KEY") -> currentKey = parseKey(line, base)
                line.startsWith("#EXTINF:") ->
                    seconds += line.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0
                line.startsWith("#EXT-X-BYTERANGE:") -> pendingRange = line.substringAfter(':')
                line.startsWith("#EXT-X-ENDLIST") || line == "#EXT-X-PLAYLIST-TYPE:VOD" -> ended = true
                line.startsWith("#EXT-X-MAP:") -> {
                    val values = attributes(line)
                    val url = resolve(base, values["URI"].orEmpty())
                    val effectiveKey = currentKey?.let { k ->
                        if (k.iv != null) k else k.copy(iv = sequenceIv(mediaSequence))
                    }
                    val map = StreamPiece(url, values["BYTERANGE"]?.let { range(it, url) }, effectiveKey)
                    if (init != null && init != map) {
                        throw StreamBlocked(MediaBlock.UNSUPPORTED, "The segments cannot be joined: their format changes")
                    }
                    init = map
                }
                !line.startsWith("#") -> {
                    val url = resolve(base, line)
                    val seq = mediaSequence + pieces.size
                    val effectiveKey = currentKey?.let { k ->
                        if (k.iv != null) k else k.copy(iv = sequenceIv(seq))
                    }
                    pieces += StreamPiece(url, pendingRange?.let { range(it, url) }, effectiveKey)
                    pendingRange = null
                    if (pieces.size > MAX_PIECES) throw StreamBlocked(MediaBlock.UNSUPPORTED, "Too many segments")
                }
            }
        }
        if (!ended) throw StreamBlocked(MediaBlock.LIVE, "Live streams are not supported")
        if (pieces.isEmpty()) throw StreamBlocked(MediaBlock.UNSUPPORTED, "The playlist is empty")
        return HlsPlaylist(TrackPlan(init, pieces), seconds)
    }
}
