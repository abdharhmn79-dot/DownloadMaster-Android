package com.downloadmaster.core.engine.media

import com.downloadmaster.core.common.MediaAnalysis
import com.downloadmaster.core.common.MediaAnalyzer
import com.downloadmaster.core.common.MediaBlock
import com.downloadmaster.core.common.MediaVariant
import com.downloadmaster.core.common.StreamSpec
import com.downloadmaster.core.common.StreamType
import com.downloadmaster.core.common.WebTextFetcher
import com.downloadmaster.core.engine.EngineHttp
import com.downloadmaster.core.engine.failureFor
import com.downloadmaster.core.engine.headersFor
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import okhttp3.HttpUrl
import okhttp3.Response

private const val MAX_MANIFEST = 8L * 1024 * 1024
private const val MAX_IMAGE = 3L * 1024 * 1024
private const val MAX_TEXT = 20L * 1024 * 1024

internal data class ResolvedStream(
    val video: TrackPlan?,
    val audio: TrackPlan?,
    /** Distinguishes qualities whose segment names are the same. */
    val identity: String,
)

/** Reads playlists and manifests, for listing qualities and for downloading one of them. */
internal class StreamResolver(private val http: EngineHttp) : MediaAnalyzer, WebTextFetcher {

    override suspend fun fetchText(url: String): Result<String> = try {
        Result.success(http.get(url, emptyMap(), emptyMap()) { String(body(it, MAX_TEXT), Charsets.UTF_8) })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private fun body(response: Response, limit: Long): ByteArray {
        if (!response.isSuccessful) throw failureFor(response)
        val source = response.body?.source() ?: throw IOException("Empty response")
        if (source.request(limit + 1)) throw StreamBlocked(MediaBlock.UNSUPPORTED, "The response is too large")
        return source.buffer.readByteArray()
    }

    private suspend fun text(url: String, headers: Map<String, String>): Pair<String, HttpUrl> =
        http.get(url, headers, emptyMap()) { response ->
            String(body(response, MAX_MANIFEST), Charsets.UTF_8) to response.request.url
        }

    private suspend fun playlist(url: String, source: String, headers: Map<String, String>): HlsPlaylist {
        val (text, base) = text(url, headersFor(url, source, headers))
        if (!HlsParser.isPlaylist(text)) throw StreamBlocked(MediaBlock.UNSUPPORTED, "Not an HLS playlist")
        return HlsParser.parseMedia(text, base)
    }

    override suspend fun fetchImage(url: String, headers: Map<String, String>): ByteArray? = try {
        http.get(url, headers, emptyMap()) { body(it, MAX_IMAGE) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    override suspend fun analyze(url: String, headers: Map<String, String>): Result<MediaAnalysis> {
        val hint = StreamSpec.forUrl(url)?.let(StreamSpec::decode)?.type
        var type = hint
        return try {
            if (type == null) {
                val probe = http.probe(url, headers)
                type = when (probe.mimeType?.lowercase()) {
                    "application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl" -> StreamType.HLS
                    "application/dash+xml" -> StreamType.DASH
                    "text/html" -> throw StreamBlocked(MediaBlock.UNSUPPORTED, "This is a web page, not a media file")
                    else -> null
                }
                if (type == null) {
                    return Result.success(file(url, probe.mimeType, probe.totalBytes))
                }
            }
            Result.success(if (type == StreamType.HLS) hls(url, headers) else dash(url, headers))
        } catch (blocked: StreamBlocked) {
            Result.success(MediaAnalysis(type, emptyList(), blocked = blocked.block))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private fun file(url: String, mime: String?, size: Long?): MediaAnalysis {
        val name = url.substringBefore('#').substringBefore('?').substringAfterLast('/')
        val extension = name.substringAfterLast('.', "").lowercase().takeIf { it.length in 2..4 }
            ?: when (mime) {
                "video/webm" -> "webm"
                "audio/mpeg" -> "mp3"
                "audio/mp4" -> "m4a"
                "audio/aac" -> "aac"
                "audio/wav", "audio/x-wav" -> "wav"
                else -> "mp4"
            }
        val audio = mime?.startsWith("audio/") == true || extension in setOf("mp3", "m4a", "aac", "wav")
        return MediaAnalysis(null, listOf(MediaVariant(null, extension, audio, sizeBytes = size)))
    }

    private fun estimate(bitsPerSecond: Long, seconds: Double): Long? =
        (bitsPerSecond * seconds / 8).toLong().takeIf { it > 0 }

    private suspend fun hls(url: String, headers: Map<String, String>): MediaAnalysis {
        val (text, base) = text(url, headers)
        if (!HlsParser.isPlaylist(text)) throw StreamBlocked(MediaBlock.UNSUPPORTED, "Not an HLS playlist")
        if (!HlsParser.isMaster(text)) {
            val media = HlsParser.parseMedia(text, base)
            val variant = MediaVariant(StreamSpec(StreamType.HLS, null, null).encode(), extensionOf(media.plan), false)
            return MediaAnalysis(StreamType.HLS, listOf(variant), media.seconds.toLong())
        }
        val master = HlsParser.parseMaster(text, base)
        if (master.variants.isEmpty()) throw StreamBlocked(MediaBlock.UNSUPPORTED, "No qualities listed")
        // The best quality tells the duration and whether the stream is encrypted or live.
        val sample = playlist(master.variants.maxBy { it.bandwidth }.url, url, headers)
        val videos = master.variants.sortedByDescending { it.bandwidth }.map { variant ->
            MediaVariant(
                StreamSpec(StreamType.HLS, variant.key, null).encode(), extensionOf(sample.plan), false,
                variant.width, variant.height, variant.bandwidth, variant.codecs,
                sizeBytes = estimate(variant.bandwidth, sample.seconds),
            )
        }
        val audios = master.audios.filter { it.url != null }.distinctBy { it.key }.map { audio ->
            MediaVariant(
                StreamSpec(StreamType.HLS, null, audio.key, audioOnly = true).encode(), "m4a", true,
                language = audio.language ?: audio.name,
            )
        }
        val children = master.variants.map { it.url } + master.audios.mapNotNull { it.url }
        return MediaAnalysis(StreamType.HLS, videos + audios, sample.seconds.toLong(), children = children)
    }

    private fun extensionOf(plan: TrackPlan): String {
        if (plan.init != null) return "mp4"
        val name = plan.pieces.first().url.substringBefore('?').lowercase()
        return when {
            name.endsWith(".aac") -> "aac"
            name.endsWith(".mp3") -> "mp3"
            else -> "ts"
        }
    }

    private suspend fun dash(url: String, headers: Map<String, String>): MediaAnalysis {
        val (text, base) = text(url, headers)
        val manifest = DashParser.parse(text, base)
        val bestAudio = manifest.tracks.filter { it.isAudio }.maxByOrNull { it.bandwidth }
        val variants = manifest.tracks.sortedWith(compareBy<DashTrack> { it.isAudio }.thenByDescending { it.bandwidth })
            .map { track ->
                val spec = StreamSpec(
                    StreamType.DASH,
                    track.id.takeUnless { track.isAudio },
                    track.id.takeIf { track.isAudio },
                    audioOnly = track.isAudio,
                )
                val bits = track.bandwidth + if (track.isAudio) 0 else bestAudio?.bandwidth ?: 0
                val webm = track.mimeType.endsWith("webm")
                MediaVariant(
                    spec.encode(), if (webm) "webm" else if (track.isAudio) "m4a" else "mp4", track.isAudio,
                    track.width, track.height, bits, track.codecs, track.language,
                    estimate(bits, manifest.seconds),
                )
            }
        return MediaAnalysis(StreamType.DASH, variants, manifest.seconds.toLong())
    }

    /** Turns a saved selection into requests. Re-read on every run, so segment links stay fresh. */
    suspend fun resolve(url: String, headers: Map<String, String>, spec: StreamSpec): ResolvedStream {
        val (text, base) = text(url, headers)
        if (spec.type == StreamType.DASH) {
            val tracks = DashParser.parse(text, base).tracks
            val videos = tracks.filter { !it.isAudio }
            val audios = tracks.filter { it.isAudio }
            val video = if (spec.audioOnly) null else {
                videos.firstOrNull { it.id == spec.video } ?: videos.maxByOrNull { it.bandwidth }
            }
            val audio = audios.firstOrNull { it.id == spec.audio } ?: audios.maxByOrNull { it.bandwidth }
            return ResolvedStream(video?.plan, audio?.plan, "${video?.id}/${video?.bandwidth}/${audio?.id}")
        }
        if (!HlsParser.isPlaylist(text)) throw StreamBlocked(MediaBlock.UNSUPPORTED, "Not an HLS playlist")
        if (!HlsParser.isMaster(text)) return ResolvedStream(HlsParser.parseMedia(text, base).plan, null, "media")

        val master = HlsParser.parseMaster(text, base)
        if (spec.audioOnly) {
            val audio = master.audios.firstOrNull { it.key == spec.audio && it.url != null }
                ?: throw StreamBlocked(MediaBlock.UNSUPPORTED, "That audio track is no longer offered")
            return ResolvedStream(null, playlist(audio.url!!, url, headers).plan, audio.key)
        }
        val wantedHeight = spec.video?.substringBefore('@')?.toIntOrNull()
        val variant = master.variants.firstOrNull { it.key == spec.video }
            ?: master.variants.filter { it.height == wantedHeight }.maxByOrNull { it.bandwidth }
            ?: master.variants.maxByOrNull { it.bandwidth }
            ?: throw StreamBlocked(MediaBlock.UNSUPPORTED, "No qualities listed")
        val group = master.audios.filter { it.group == variant.audioGroup }
        val rendition = group.firstOrNull { it.key == spec.audio } ?: group.firstOrNull { it.isDefault }
            ?: group.firstOrNull()
        // A rendition without a URI means the sound is already inside the video segments.
        val audio = rendition?.url?.let { playlist(it, url, headers).plan }
        return ResolvedStream(playlist(variant.url, url, headers).plan, audio, "${variant.key}/${rendition?.key}")
    }
}
