package com.downloadmaster.feature.mediaplayer

import com.downloadmaster.core.common.FileCategory
import com.downloadmaster.core.files.FileOps
import com.downloadmaster.core.files.Node
import com.downloadmaster.core.files.SortKey
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

object PlayerLogic {
    private const val MINIMUM_MS = 5_000L

    fun isPlayable(name: String): Boolean =
        FileCategory.of(name).let { it == FileCategory.VIDEO || it == FileCategory.AUDIO }

    /** Where to start: the saved place, unless barely begun or practically finished. */
    fun resumeAt(savedMs: Long, durationMs: Long): Long = when {
        savedMs < MINIMUM_MS -> 0
        durationMs > 0 && savedMs >= durationMs * 95 / 100 -> 0
        else -> savedMs
    }

    /** Files of the same kind in the folder, in natural order, and where [selected] is among them. */
    fun playlist(selected: Node, folder: List<Node>): Pair<List<Node>, Int> {
        val kind = FileCategory.of(selected.name)
        val same = FileOps.sorted(folder.filter { !it.isDirectory && FileCategory.of(it.name) == kind }, SortKey.NAME)
        val index = same.indexOfFirst { it.ref == selected.ref }
        return if (index < 0) listOf(selected) to 0 else same to index
    }

    private val subtitleTypes = mapOf(
        "srt" to "application/x-subrip",
        "vtt" to "text/vtt",
        "ass" to "text/x-ssa",
        "ssa" to "text/x-ssa",
    )

    fun subtitleMime(name: String): String? = subtitleTypes[name.substringAfterLast('.', "").lowercase()]

    /** "film.srt" and "film.ar.srt" belong to "film.mkv". */
    fun sidecarSubtitles(video: String, names: List<String>): List<String> {
        val stem = video.substringBeforeLast('.').lowercase()
        return names.filter { name ->
            val own = name.substringBeforeLast('.').lowercase()
            subtitleMime(name) != null &&
                (own == stem || (own.startsWith("$stem.") && own.length - stem.length <= 8))
        }.sorted()
    }

    /** Language from "film.ar.srt", if present. */
    fun subtitleLanguage(name: String): String? =
        name.substringBeforeLast('.').substringAfterLast('.', "").lowercase().takeIf { it.length in 2..3 }

    /**
     * The player reads UTF-8 (or UTF-16 with a byte-order mark). Arabic subtitle files are
     * often Windows-1256, which would show as garbage, so they are converted.
     */
    fun toUtf8(bytes: ByteArray): ByteArray {
        if (bytes.size >= 2 && (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ||
                bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte())
        ) {
            return bytes
        }
        return try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes))
            bytes
        } catch (_: CharacterCodingException) {
            String(bytes, Charset.forName("windows-1256")).toByteArray(Charsets.UTF_8)
        }
    }
}
