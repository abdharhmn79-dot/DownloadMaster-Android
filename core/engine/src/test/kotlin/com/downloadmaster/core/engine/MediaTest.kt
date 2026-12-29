package com.downloadmaster.core.engine

import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadError
import com.downloadmaster.core.common.DownloadOptions
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.MediaBlock
import com.downloadmaster.core.common.MediaVariant
import com.downloadmaster.core.common.StreamSpec
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** HLS, DASH and direct files made by ffmpeg, downloaded by the real engine and then decoded. */
class MediaTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var server: TestServer
    private val harnesses = mutableListOf<Harness>()

    @Before fun setUp() {
        assumeTrue("ffmpeg is needed for the media tests", Fixtures.available)
        server = TestServer()
    }

    @After fun tearDown() {
        harnesses.forEach { it.abandon() }
        if (::server.isInitialized) server.stop()
    }

    private fun serve(name: String, configure: (Resource) -> Unit = {}) =
        server.serve("/$name", Fixtures.folder(name), configure)

    private fun harness() = Harness(folder.newFolder()).also { harnesses += it }

    private suspend fun variants(h: Harness, path: String): List<MediaVariant> =
        h.engine.analyzer.analyze(server.url(path), emptyMap()).getOrThrow().let {
            assertEquals(null, it.blocked)
            it.variants
        }

    private suspend fun fetch(h: Harness, path: String, variant: MediaVariant, name: String = "clip"): Download {
        val options = DownloadOptions(connections = 4, stream = variant.stream)
        return h.finish(h.add(server.url(path), "$name.${variant.extension}", options), 60_000)
    }

    private fun assertMovie(download: Download, height: Int, video: String = "h264", audio: String = "aac") {
        val file = File(download.finalPath!!)
        assertEquals(listOf("audio:$audio:", "video:$video:$height"), Fixtures.inspect(file))
        assertEquals(150, Fixtures.videoFrames(file))
        assertEquals(6.0, Fixtures.seconds(file), 0.3)
    }

    @Test fun hlsMasterListsQualitiesAndDownloadsTheChosenOne() = runBlocking {
        serve("hls-ts")
        val h = harness()
        val list = variants(h, "/hls-ts/master.m3u8")
        assertEquals(listOf(360, 180), list.map { it.height })
        assertEquals(listOf(640, 320), list.map { it.width })
        assertTrue(list.all { it.sizeBytes!! > 0 && it.extension == "ts" })
        for (variant in list) {
            val done = fetch(h, "/hls-ts/master.m3u8", variant, "q${variant.height}")
            assertEquals("q${variant.height}.ts", done.fileName)
            assertEquals(done.partsTotal, done.partsDone)
            assertMovie(done, variant.height!!)
        }
    }

    @Test fun hlsFmp4WithSeparateAudioIsMergedIntoOneMp4() = runBlocking {
        serve("hls-fmp4")
        val h = harness()
        val list = variants(h, "/hls-fmp4/master.m3u8")
        assertEquals(listOf(360, 180), list.filter { !it.audioOnly }.map { it.height })
        val done = fetch(h, "/hls-fmp4/master.m3u8", list.first())
        assertEquals("clip.mp4", done.fileName)
        assertMovie(done, 360)
        assertEquals(1, h.output.list()!!.size)
        val sound = fetch(h, "/hls-fmp4/master.m3u8", list.single { it.audioOnly }, "sound")
        assertEquals(listOf("audio:aac:"), Fixtures.inspect(File(sound.finalPath!!)))
    }

    @Test fun separateTsAudioWithoutPlatformMuxerIsKeptAsTwoFiles() = runBlocking {
        serve("hls-ts-split")
        val h = harness()
        val done = fetch(h, "/hls-ts-split/master.m3u8", variants(h, "/hls-ts-split/master.m3u8").first())
        // The note is recorded right after completion.
        assertTrue(h.await(done.id) { it.errorDetail != null }.errorDetail!!.contains("two files"))
        assertEquals(2, h.output.list()!!.size)
        assertEquals(listOf("video:h264:360"), Fixtures.inspect(File(done.finalPath!!)))
    }

    @Test fun hlsByteRanges() = runBlocking {
        serve("hls-range")
        val h = harness()
        val done = fetch(h, "/hls-range/index.m3u8", variants(h, "/hls-range/index.m3u8").single())
        assertMovie(done, 360)
    }

    @Test fun dashTemplatesSegmentListAndNumbering() = runBlocking {
        for (name in listOf("dash", "dash-number", "dash-single")) {
            serve(name)
            val h = harness()
            val list = variants(h, "/$name/out.mpd")
            assertEquals(name, listOf(360, 180), list.filter { !it.audioOnly }.map { it.height })
            assertEquals(name, 1, list.count { it.audioOnly })
            for (variant in list.filter { !it.audioOnly }) {
                assertMovie(fetch(h, "/$name/out.mpd", variant, "q${variant.height}"), variant.height!!)
            }
            val sound = fetch(h, "/$name/out.mpd", list.single { it.audioOnly }, "sound")
            assertEquals("sound.m4a", sound.fileName)
            assertEquals(listOf("audio:aac:"), Fixtures.inspect(File(sound.finalPath!!)))
        }
    }

    @Test fun dashSingleFileRepresentationsAreSplitByRangeAndMerged() = runBlocking {
        serve("dash-base")
        val h = harness()
        val done = fetch(h, "/dash-base/out.mpd", variants(h, "/dash-base/out.mpd").first())
        assertMovie(done, 360)
        assertTrue("several ranges per file: ${done.partsTotal}", done.partsTotal > 2)
    }

    @Test fun pastedManifestLinkDownloadsTheVideo() = runBlocking {
        serve("dash")
        val h = harness()
        val url = server.url("/dash/out.mpd")
        val done = h.finish(h.add(url, "movie", DownloadOptions(stream = StreamSpec.forUrl(url))))
        assertEquals("movie.mp4", done.fileName)
        assertMovie(done, 360)
    }

    @Test fun webmDashTracks() = runBlocking {
        serve("dash-webm")
        val h = harness()
        val list = variants(h, "/dash-webm/out.mpd")
        val picture = fetch(h, "/dash-webm/out.mpd", list.first { !it.audioOnly })
        // Without the Android muxer the two WebM tracks stay separate, and both must be valid.
        assertEquals(listOf("video:vp9:360"), Fixtures.inspect(File(picture.finalPath!!)))
        val sound = h.output.listFiles()!!.single { "(audio)" in it.name }
        assertEquals(listOf("audio:opus:"), Fixtures.inspect(sound))
    }

    @Test fun directMediaFiles() = runBlocking {
        serve("files")
        val h = harness()
        for (source in Fixtures.folder("files").listFiles()!!) {
            val path = "/files/${source.name}"
            val variant = variants(h, path).single()
            assertEquals(source.extension, variant.extension)
            assertEquals(source.length(), variant.sizeBytes)
            val done = h.finish(h.add(server.url(path)))
            assertEquals(source.sha(), File(done.finalPath!!).sha())
            Fixtures.inspect(File(done.finalPath!!))
        }
    }

    @Test fun streamPausesAndResumesWithoutFetchingFinishedSegments() = runBlocking {
        var slow = 40L
        serve("hls-ts") { if (it.mime == "application/octet-stream") it.delayMillis = slow }
        val h = harness()
        val variant = variants(h, "/hls-ts/master.m3u8").first()
        val id = h.add(server.url("/hls-ts/master.m3u8"), "r.ts", DownloadOptions(connections = 1, stream = variant.stream))
        h.await(id) { it.partsDone >= 2 }
        h.engine.pause(id)
        assertEquals(DownloadStatus.PAUSED, h.store.find(id)!!.status)
        slow = 0
        server.resources.values.forEach { it.delayMillis = 0 }
        server.requests.clear()
        h.engine.resume(id)
        assertMovie(h.finish(id), 360)
        val fetched = server.requests.map { it.first }.filter { it.endsWith(".ts") }
        assertTrue("first segment was kept: $fetched", "/hls-ts/s0_000.ts" !in fetched)
    }

    @Test fun expiredSegmentsKeepWhatWasDownloaded() = runBlocking {
        serve("dash")
        val h = harness()
        val variant = variants(h, "/dash/out.mpd").first()
        val late = server.resources.filterKeys { it.contains("chunk-stream0-00004") }.values.single()
        late.failureStatus = 403
        late.failures.set(1000)
        val id = h.add(server.url("/dash/out.mpd"), "e.mp4", DownloadOptions(connections = 4, stream = variant.stream))
        val failed = h.await(id) { it.status == DownloadStatus.FAILED }
        assertEquals(DownloadError.LINK_EXPIRED, failed.error)
        assertTrue(failed.partsDone > 0)
        late.failures.set(0)
        server.requests.clear()
        h.engine.retry(id)
        assertMovie(h.finish(id), 360)
        assertTrue(server.requests.count { it.first.endsWith(".m4s") } < failed.partsTotal - failed.partsDone + 1)
    }

    @Test fun protectedAndLiveStreamsAreRefused() = runBlocking {
        serve("hls-aes")
        serve("dash")
        val h = harness()
        val protectedMpd = File(Fixtures.folder("dash"), "out.mpd").readText().replaceFirst(
            "<Representation",
            "<ContentProtection schemeIdUri=\"urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed\"/><Representation",
        )
        val live = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXTINF:2,\na.ts\n"
        val fairPlay = "#EXTM3U\n#EXT-X-KEY:METHOD=SAMPLE-AES,URI=\"skd://k\",KEYFORMAT=\"com.apple.streamingkeydelivery\"\n" +
            "#EXTINF:2,\na.ts\n#EXT-X-ENDLIST\n"
        mapOf("/drm.mpd" to protectedMpd, "/live.m3u8" to live, "/fp.m3u8" to fairPlay).forEach { (path, text) ->
            server.add(path, Resource(text.toByteArray().size.toLong(), body = text.toByteArray()))
        }
        val cases = mapOf(
            "/hls-aes/index.m3u8" to MediaBlock.PROTECTED,
            "/drm.mpd" to MediaBlock.PROTECTED,
            "/fp.m3u8" to MediaBlock.PROTECTED,
            "/live.m3u8" to MediaBlock.LIVE,
        )
        for ((path, block) in cases) {
            val analysis = h.engine.analyzer.analyze(server.url(path), emptyMap()).getOrThrow()
            assertEquals(path, block, analysis.blocked)
            assertTrue(analysis.variants.isEmpty())
            val id = h.add(server.url(path), "x.mp4", DownloadOptions(stream = StreamSpec.forUrl(path)))
            val failed = h.await(id) { it.status == DownloadStatus.FAILED }
            val expected = if (block == MediaBlock.PROTECTED) DownloadError.PROTECTED else DownloadError.UNSUPPORTED
            assertEquals(path, expected, failed.error)
        }
        assertTrue("the key is never requested", server.requests.none { it.first.endsWith("key.bin") })
        delay(10)
    }

    @Test fun credentialsDoNotFollowSegmentsToAnotherHost() = runBlocking {
        serve("hls-ts")
        // Same content, but the playlist points at its segments through a different host name.
        val playlist = File(Fixtures.folder("hls-ts"), "v0.m3u8").readLines().joinToString("\n") {
            if (it.endsWith(".ts")) server.url("/hls-ts/$it", "localhost") else it
        }.toByteArray()
        server.add("/other.m3u8", Resource(playlist.size.toLong(), body = playlist))
        val h = harness()
        val headers = mapOf(
            "Cookie" to "s=1", "Authorization" to "Bearer t", "X-Api-Key" to "k", "Referer" to "http://page.example/",
        )
        val url = server.url("/other.m3u8")
        val options = DownloadOptions(headers = headers, stream = StreamSpec.forUrl(url))
        assertMovie(h.finish(h.add(url, "o.ts", options)), 360)
        assertEquals("s=1", server.requests.first { it.first == "/other.m3u8" }.second["cookie"])
        val segments = server.requests.filter { it.first.endsWith(".ts") }
        assertTrue(segments.isNotEmpty())
        segments.forEach { (_, sent) ->
            assertEquals("http://page.example/", sent["referer"])
            assertTrue("leaked: $sent", listOf("cookie", "authorization", "x-api-key").none { it in sent })
        }
    }

    @Test fun relativeAddressesCookiesAndHeadersReachEverySegment() = runBlocking {
        serve("hls-ts") { it.require = mapOf("Cookie" to "s=1", "Referer" to "http://page.example/") }
        val h = harness()
        val headers = mapOf("Cookie" to "s=1", "Referer" to "http://page.example/")
        val variant = h.engine.analyzer.analyze(server.url("/hls-ts/master.m3u8"), headers).getOrThrow().variants.first()
        val options = DownloadOptions(headers = headers, stream = variant.stream)
        assertMovie(h.finish(h.add(server.url("/hls-ts/master.m3u8"), "h.ts", options)), 360)
    }
}
