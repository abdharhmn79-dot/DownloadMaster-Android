package com.downloadmaster.core.engine

import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadError
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.EngineStore
import com.downloadmaster.core.common.LiveStats
import com.downloadmaster.core.common.StreamSpec
import com.downloadmaster.core.engine.media.Fmp4Muxer
import com.downloadmaster.core.engine.media.StreamPiece
import com.downloadmaster.core.engine.media.StreamResolver
import com.downloadmaster.core.engine.media.TrackPlan
import com.downloadmaster.core.security.FileNames
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Response

private val mediaExtensions = setOf("ts", "mp4", "m4a", "webm", "aac", "mp3", "mkv")

/**
 * Downloads an HLS or DASH selection. Every segment is its own file, renamed into
 * place only when complete, so whatever exists on disk can be trusted on resume.
 */
internal class StreamRunner(
    private val store: EngineStore,
    private val http: EngineHttp,
    private val resolver: StreamResolver,
    private val parts: PartFiles,
    private val publisher: FilePublisher,
    private val muxer: TrackMuxer?,
    private val live: MutableStateFlow<Map<Long, LiveStats>>,
    private val config: EngineConfig,
) {
    private class Job(val piece: StreamPiece, val file: File)

    private val keyCache = ConcurrentHashMap<String, ByteArray>()

    private suspend fun resolveKey(uri: String, task: Download): ByteArray {
        keyCache[uri]?.let { return it }
        val keyHeaders = headersFor(uri, task.url, task.headers)
        val fetched = http.get(uri, keyHeaders, emptyMap()) { response ->
            if (!response.isSuccessful) throw failureFor(response)
            val data = response.body?.bytes() ?: throw IOException("Empty AES key")
            if (data.size != 16) throw DownloadFailure(DownloadError.PROTECTED, "Invalid AES-128 key length")
            data
        }
        keyCache[uri] = fetched
        return fetched
    }

    private class Track(val directory: File, val output: File, val jobs: List<Job>)

    suspend fun run(task: Download, spec: StreamSpec, connections: Int) {
        val id = task.id
        val resolved = retrying(config, { 0 }) { resolver.resolve(task.url, task.headers, spec) }
        val video = resolved.video?.let { complete(it, task) }
        val audio = resolved.audio?.let { complete(it, task) }
        if (video == null && audio == null) {
            throw DownloadFailure(DownloadError.UNSUPPORTED, "The selected track does not exist")
        }

        val root = File(parts.directory(id), "stream")
        // Query strings carry tokens that change, so only names, ranges and counts identify the content.
        val signature = buildString {
            append(resolved.identity).append('\n')
            listOf(video, audio).forEach { plan ->
                (listOfNotNull(plan?.init) + plan?.pieces.orEmpty()).forEach {
                    append(it.url.substringBefore('?').substringAfterLast('/')).append(' ').append(it.range).append('\n')
                }
                append("--\n")
            }
        }
        val saved = File(root, "plan")
        if (!saved.isFile || saved.readText() != signature) {
            root.deleteRecursively()
            if (!root.mkdirs()) throw DownloadFailure(DownloadError.STORAGE, "Cannot create temporary folder")
            saved.writeText(signature)
        }

        fun track(plan: TrackPlan, label: String): Track {
            val directory = File(root, label)
            directory.mkdirs()
            val jobs = listOfNotNull(plan.init?.let { Job(it, File(directory, "init")) }) +
                plan.pieces.mapIndexed { index, piece -> Job(piece, File(directory, index.toString().padStart(5, '0'))) }
            return Track(directory, File(root, "$label.track"), jobs)
        }
        val tracks = listOfNotNull(video?.let { track(it, "video") }, audio?.let { track(it, "audio") })

        download(task, tracks, connections)

        store.setStatus(id, DownloadStatus.MERGING)
        val files = withContext(ioDispatcher) { tracks.map { join(it) { ensureActive() } } }
        finish(task, root, files, audioOnly = video == null)
    }

    /** A track that is one big file is split into byte ranges, so it can run in parallel and resume. */
    private suspend fun complete(plan: TrackPlan, task: Download): TrackPlan {
        val url = plan.singleFile ?: return plan
        val probe = retrying(config, { 0 }) { http.probe(url, headersFor(url, task.url, task.headers)) }
        val total = probe.totalBytes
        if (!probe.supportsRanges || total == null || total <= 0) return TrackPlan(null, listOf(StreamPiece(url)))
        val pieces = (0 until total step config.streamChunkBytes).map {
            StreamPiece(url, it..minOf(total, it + config.streamChunkBytes) - 1)
        }
        return TrackPlan(null, pieces)
    }

    private suspend fun download(task: Download, tracks: List<Track>, connections: Int) {
        val id = task.id
        // A track that was already joined has no segment files left.
        val jobs = tracks.filter { !it.output.isFile }.flatMap { it.jobs }
        val total = tracks.sumOf { it.jobs.size }
        val (ready, pending) = jobs.partition { it.file.isFile }
        val done = AtomicInteger(total - pending.size)
        val bytes = AtomicLong(
            ready.sumOf { it.file.length() } + tracks.filter { it.output.isFile }.sumOf { it.output.length() },
        )
        val active = AtomicInteger()
        suspend fun save() = store.saveStreamProgress(id, bytes.get(), done.get(), total)

        save()
        store.setStatus(id, DownloadStatus.DOWNLOADING)
        try {
            coroutineScope {
                val ticker = launch {
                    val window = ArrayDeque<Pair<Long, Long>>()
                    var savedAt = System.nanoTime()
                    while (isActive) {
                        val now = System.nanoTime()
                        val count = bytes.get()
                        window.addLast(now to count)
                        while (window.size > 2 && now - window.first().first > 3_000_000_000) window.removeFirst()
                        val (since, from) = window.first()
                        val speed = if (now > since) ((count - from) * 1e9 / (now - since)).toLong() else 0
                        val stats = LiveStats(
                            count, speed.coerceAtLeast(0), active.get(), emptyList(), done.get(), total,
                        )
                        live.update { it + (id to stats) }
                        if (now - savedAt >= config.saveMillis * 1_000_000) {
                            save()
                            savedAt = now
                        }
                        delay(config.tickMillis)
                    }
                }
                val gate = Semaphore(connections.coerceIn(1, 32))
                pending.map { job ->
                    launch {
                        gate.withPermit {
                            val headers = headersFor(job.piece.url, task.url, task.headers)
                            retrying(config, bytes::get) { fetch(job, task, headers, bytes, active, total) }
                            done.incrementAndGet()
                        }
                    }
                }.joinAll()
                ticker.cancel()
            }
        } finally {
            withContext(NonCancellable) { save() }
            live.update { it - id }
        }
    }

    private suspend fun fetch(
        job: Job,
        task: Download,
        headers: Map<String, String>,
        bytes: AtomicLong,
        active: AtomicInteger,
        total: Int,
    ) {
        val segKey = job.piece.key
        val rawKey = if (segKey != null) resolveKey(segKey.uri, task) else null
        val range = job.piece.range
        val extra = if (range == null) emptyMap() else mapOf("Range" to "bytes=${range.first}-${range.last}")
        val context = currentCoroutineContext()
        http.get(job.piece.url, headers, extra) { response ->
            check(response, range, total)
            val temporary = File(job.file.path + ".tmp")
            var written = 0L
            active.incrementAndGet()
            try {
                val source = response.body?.source() ?: throw IOException("Empty response")
                if (rawKey != null) {
                    val encrypted = source.readByteArray()
                    written = encrypted.size.toLong()
                    bytes.addAndGet(written)
                    if (range != null && written != range.last - range.first + 1) throw IOException("Segment is incomplete")
                    val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                    val iv = segKey?.iv ?: ByteArray(16)
                    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(rawKey, "AES"), IvParameterSpec(iv))
                    val decrypted = cipher.doFinal(encrypted)
                    disk {
                        temporary.outputStream().use { out ->
                            out.write(decrypted)
                            out.fd.sync()
                        }
                    }
                } else {
                    val output = disk { temporary.outputStream() }
                    output.use {
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            context.ensureActive()
                            val read = source.read(buffer)
                            if (read < 0) break
                            disk { output.write(buffer, 0, read) }
                            written += read
                            bytes.addAndGet(read.toLong())
                        }
                        disk { output.fd.sync() }
                    }
                    if (range != null && written != range.last - range.first + 1) throw IOException("Segment is incomplete")
                }
                if (!temporary.renameTo(job.file)) throw DownloadFailure(DownloadError.STORAGE, "Cannot save a segment")
            } catch (error: Exception) {
                bytes.addAndGet(-written)
                temporary.delete()
                throw error
            } finally {
                active.decrementAndGet()
            }
        }
    }

    private fun check(response: Response, range: LongRange?, total: Int) {
        when {
            response.code == 403 && total > 1 ->
                throw RetryLater("HTTP 403", null, DownloadError.LINK_EXPIRED)
            range != null && response.code == 200 ->
                throw DownloadFailure(DownloadError.UNSUPPORTED, "The server ignores byte ranges")
            response.code != (if (range == null) 200 else 206) -> throw failureFor(response)
            response.header("Content-Type")?.startsWith("text/html") == true ->
                throw DownloadFailure(DownloadError.LINK_EXPIRED, "The server returned a web page instead of a segment")
        }
    }

    private inline fun <T> disk(block: () -> T): T = try {
        block()
    } catch (error: IOException) {
        val kind = if (parts.usableSpace() < 4 * 1024 * 1024) DownloadError.NO_SPACE else DownloadError.STORAGE
        throw DownloadFailure(kind, error.message ?: "Storage error")
    }

    /** Concatenates the init segment and media segments, then removes them. */
    private fun join(track: Track, checkActive: () -> Unit): File {
        if (!track.output.isFile) {
            if (parts.usableSpace() < track.jobs.sumOf { it.file.length() }) {
                throw DownloadFailure(DownloadError.NO_SPACE, "Not enough free storage")
            }
            val temporary = File(track.output.path + ".tmp")
            disk {
                temporary.outputStream().use { output ->
                    track.jobs.forEach { job ->
                        checkActive()
                        job.file.inputStream().use { it.copyTo(output) }
                    }
                    output.fd.sync()
                }
            }
            if (!temporary.renameTo(track.output)) throw DownloadFailure(DownloadError.STORAGE, "Cannot join segments")
        }
        track.directory.deleteRecursively()
        return track.output
    }

    /** The real container, read from the first bytes rather than trusted from the address. */
    private fun extensionOf(file: File, audioOnly: Boolean): String {
        val head = ByteArray(12)
        val read = file.inputStream().use { it.read(head) }
        val text = String(head, Charsets.ISO_8859_1)
        return when {
            read < 4 -> "bin"
            head[0] == 0x47.toByte() -> "ts"
            text.substring(4, 8) in setOf("ftyp", "styp", "moof") -> if (audioOnly) "m4a" else "mp4"
            head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() -> "webm"
            // Packed audio usually starts with an ID3 timestamp tag, followed by AAC or MP3 frames.
            text.startsWith("ID3") -> if (isAacAfterTag(file)) "aac" else "mp3"
            head[0] == 0xFF.toByte() && head[1].toInt() and 0xF6 == 0xF0 -> "aac"
            head[0] == 0xFF.toByte() -> "mp3"
            else -> "bin"
        }
    }

    private fun isAacAfterTag(file: File): Boolean = file.inputStream().use { input ->
        val tag = ByteArray(10)
        if (input.read(tag) < 10) return false
        val size = (6..9).fold(0) { total, i -> (total shl 7) or (tag[i].toInt() and 0x7F) }
        if (input.skip(size.toLong()) != size.toLong()) return false
        input.read() == 0xFF && input.read() and 0xF6 == 0xF0
    }

    private fun isEncrypted(file: File): Boolean {
        val head = ByteArray(minOf(file.length(), 256L * 1024).toInt())
        file.inputStream().use { it.read(head) }
        val text = String(head, Charsets.ISO_8859_1)
        return listOf("pssh", "encv", "enca").any { it in text }
    }

    private suspend fun finish(task: Download, root: File, files: List<File>, audioOnly: Boolean) {
        if (files.any { extensionOf(it, false) == "mp4" && isEncrypted(it) }) {
            parts.clear(task.id)
            throw DownloadFailure(DownloadError.PROTECTED, "The content is protected by DRM")
        }
        var outputs = files.map { it to extensionOf(it, audioOnly) }
        var note: String? = null
        if (files.size == 2) {
            val (video, audio) = files
            val kinds = extensionOf(video, false) to extensionOf(audio, true)
            val extension = if (kinds.first == "webm" && kinds.second == "webm") "webm" else "mp4"
            val merged = File(root, "merged.$extension")
            if (parts.usableSpace() < video.length() + audio.length()) {
                throw DownloadFailure(DownloadError.NO_SPACE, "Not enough free storage to merge")
            }
            val joined = withContext(ioDispatcher) {
                disk { Fmp4Muxer.mux(video, audio, merged) { ensureActive() } }
            } || muxer?.mux(video, audio, merged, extension) == true
            if (joined) {
                outputs = listOf(merged to extension)
            } else {
                merged.delete()
                note = "Audio and video could not be merged and were saved as two files"
                outputs = listOf(video to extensionOf(video, false), audio to extensionOf(audio, true))
            }
        }
        val name = FileNames.sanitize(task.fileName)
        val stem = if (name.substringAfterLast('.', "").lowercase() in mediaExtensions + setOf("m3u8", "mpd")) {
            name.substringBeforeLast('.')
        } else {
            name
        }
        withContext(NonCancellable) {
            var size = 0L
            val locations = outputs.mapIndexed { index, (file, extension) ->
                size += file.length()
                val fileName = if (index == 0) "$stem.$extension" else "$stem (audio).$extension"
                if (index == 0) {
                    store.setMetadata(task.id, fileName, null, null, false, null, null)
                }
                try {
                    publisher.publish(file, fileName, task.destination)
                } catch (error: Exception) {
                    throw DownloadFailure(DownloadError.STORAGE, "Cannot save the file: ${error.message}")
                }
            }
            store.markCompleted(task.id, locations.first(), size, System.currentTimeMillis())
            note?.let { store.setStatus(task.id, DownloadStatus.COMPLETED, detail = it) }
            parts.clear(task.id)
        }
    }
}
