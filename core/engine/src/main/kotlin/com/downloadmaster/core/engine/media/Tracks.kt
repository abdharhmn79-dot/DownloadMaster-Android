package com.downloadmaster.core.engine.media

import com.downloadmaster.core.common.MediaBlock

/** One request: a whole URL or an inclusive byte range of it. */
internal data class SegmentKey(val uri: String, val iv: ByteArray?)
internal data class StreamPiece(val url: String, val range: LongRange? = null, val key: SegmentKey? = null)

internal data class TrackPlan(
    val init: StreamPiece?,
    val pieces: List<StreamPiece>,
    /** Set when the whole track is one file without a segment index; it is split by byte ranges. */
    val singleFile: String? = null,
)

internal class StreamBlocked(val block: MediaBlock, message: String) : Exception(message)

internal const val MAX_PIECES = 20_000
