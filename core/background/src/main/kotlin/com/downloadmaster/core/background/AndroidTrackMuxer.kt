package com.downloadmaster.core.background

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.downloadmaster.core.engine.TrackMuxer
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Remuxes separate tracks with the platform's MediaMuxer, without re-encoding.
 * Used for WebM and MPEG-TS; which codecs are accepted depends on the Android version.
 */
class AndroidTrackMuxer : TrackMuxer {
    override suspend fun mux(video: File, audio: File, output: File, extension: String): Boolean =
        withContext(Dispatchers.IO) {
            val extractors = listOf(MediaExtractor(), MediaExtractor())
            var muxer: MediaMuxer? = null
            var success = false
            try {
                val formats = listOf(video to "video/", audio to "audio/").mapIndexed { index, (file, prefix) ->
                    val extractor = extractors[index]
                    extractor.setDataSource(file.path)
                    val track = (0 until extractor.trackCount).first {
                        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith(prefix)
                    }
                    extractor.selectTrack(track)
                    extractor.getTrackFormat(track)
                }
                val container = if (extension == "webm") {
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
                } else {
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
                }
                val writer = MediaMuxer(output.path, container).also { muxer = it }
                val targets = formats.map { writer.addTrack(it) }
                writer.start()

                val largest = formats.maxOf {
                    if (it.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) it.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
                }
                val buffer = ByteBuffer.allocate(maxOf(largest, 4 * 1024 * 1024))
                val info = MediaCodec.BufferInfo()
                // Both tracks keep their offset to each other; MPEG-TS clocks do not start at zero.
                val origin = extractors.minOf { it.sampleTime.coerceAtLeast(0) }
                while (true) {
                    ensureActive()
                    val index = extractors.indices.filter { extractors[it].sampleTime >= 0 }
                        .minByOrNull { extractors[it].sampleTime } ?: break
                    val extractor = extractors[index]
                    val size = extractor.readSampleData(buffer, 0)
                    if (size < 0) break
                    val flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else {
                        0
                    }
                    info.set(0, size, (extractor.sampleTime - origin).coerceAtLeast(0), flags)
                    writer.writeSampleData(targets[index], buffer, info)
                    extractor.advance()
                }
                writer.stop()
                success = true
            } catch (_: IllegalArgumentException) {
                // A codec this container does not support.
            } catch (_: IllegalStateException) {
            } catch (_: java.io.IOException) {
            } catch (_: NoSuchElementException) {
                // An input without the expected track.
            } finally {
                extractors.forEach { it.release() }
                runCatching { muxer?.release() }
                if (!success) output.delete()
            }
            success
        }
}
