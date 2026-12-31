package com.downloadmaster.core.engine

import com.downloadmaster.core.common.AppSettings
import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadError
import com.downloadmaster.core.common.DownloadOptions
import com.downloadmaster.core.common.DownloadPriority
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.Segment
import java.io.File
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val MB = 1024L * 1024

class DownloadEngineTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var server: TestServer
    private val harnesses = mutableListOf<Harness>()

    @Before fun setUp() {
        server = TestServer()
    }

    @After fun tearDown() {
        harnesses.forEach { it.abandon() }
        server.stop()
    }

    private fun harness(store: InMemoryStore = InMemoryStore(), settings: AppSettings = AppSettings()) =
        Harness(folder.newFolder(), store, kotlinx.coroutines.flow.MutableStateFlow(settings)).also { harnesses += it }

    private fun connections(count: Int) = DownloadOptions(connections = count)

    private fun assertContent(path: String?, size: Long, seed: Int = 0) {
        val file = File(path!!)
        assertEquals(size, file.length())
        assertEquals(expectedSha(size, seed), file.sha())
    }

    private suspend fun Harness.awaitBytes(id: Long, bytes: Long) = await(id) { it.downloadedBytes >= bytes }

    @Test fun smallFile() = runBlocking {
        server.add("/a.bin", Resource(1000))
        val h = harness()
        val done = h.finish(h.add(server.url("/a.bin")))
        assertEquals("a.bin", done.fileName)
        assertContent(done.finalPath, 1000)
        assertNotNull(done.startedAt)
        // Temporary files are removed right after completion is recorded.
        repeat(100) { if (File(h.work, "${done.id}").exists()) delay(10) }
        assertFalse(File(h.work, "${done.id}").exists())
    }

    @Test fun emptyFile() = runBlocking {
        server.add("/e", Resource(0))
        val h = harness()
        assertContent(h.finish(h.add(server.url("/e"))).finalPath, 0)
    }

    @Test fun largeFile() = runBlocking {
        server.add("/big", Resource(96 * MB))
        val h = harness()
        assertContent(h.finish(h.add(server.url("/big"), options = connections(8)), 120_000).finalPath, 96 * MB)
    }

    @Test fun everyPartCountDownloadsEveryRange() = runBlocking {
        for (count in listOf(2, 4, 8, 16, 32)) {
            val path = "/p$count"
            server.add(path, Resource(4 * MB + 7))
            val h = harness()
            assertContent(h.finish(h.add(server.url(path), options = connections(count))).finalPath, 4 * MB + 7)
            // One probe at offset 0 plus one request per part.
            assertEquals(count, server.rangeStarts(path).drop(1).distinct().size)
        }
    }

    @Test fun serverWithoutRangesUsesOneConnection() = runBlocking {
        server.add("/n", Resource(2 * MB, ranges = false))
        val h = harness()
        val done = h.finish(h.add(server.url("/n"), options = connections(8)))
        assertContent(done.finalPath, 2 * MB)
        assertFalse(done.supportsRanges)
        assertEquals(1, h.store.segments(done.id).size)
        assertEquals(2, server.requests.size)
    }

    @Test fun pauseAndResumeContinuesFromDisk() = runBlocking {
        val resource = server.add("/r", Resource(2 * MB, delayMillis = 15))
        val h = harness()
        val id = h.add(server.url("/r"), options = connections(4))
        h.awaitBytes(id, 200_000)
        h.engine.pause(id)
        val saved = h.store.segments(id).sumOf { it.downloaded }
        assertEquals(DownloadStatus.PAUSED, h.store.find(id)!!.status)
        assertEquals(saved, File(h.work, "$id").listFiles()!!.sumOf { it.length() })
        val before = server.requests.size
        delay(200)
        assertEquals("nothing runs while paused", before, server.requests.size)

        resource.delayMillis = 0
        server.requests.clear()
        h.engine.resume(id)
        assertContent(h.finish(id).finalPath, 2 * MB)
        val offsets = server.rangeStarts("/r").drop(1)
        assertTrue("resumed inside parts: $offsets", offsets.any { it % (MB / 2) != 0L })
    }

    @Test fun networkLossWaitsAndThenContinues() = runBlocking {
        server.add("/w", Resource(2 * MB, delayMillis = 10))
        val h = harness()
        val id = h.add(server.url("/w"), options = connections(4))
        h.awaitBytes(id, 100_000)
        h.network.state.value = NetworkState(connected = false, unmetered = false)
        h.await(id) { it.status == DownloadStatus.WAITING_NETWORK }
        delay(150)
        assertEquals(DownloadStatus.WAITING_NETWORK, h.store.find(id)!!.status)
        h.network.state.value = NetworkState(connected = true, unmetered = true)
        assertContent(h.finish(id).finalPath, 2 * MB)
    }

    @Test fun wifiOnlyWaitsOnMeteredNetwork() = runBlocking {
        server.add("/m", Resource(1000))
        val h = harness(settings = AppSettings(wifiOnly = true))
        h.network.state.value = NetworkState(connected = true, unmetered = false)
        val id = h.add(server.url("/m"))
        h.await(id) { it.status == DownloadStatus.WAITING_NETWORK }
        h.settings.value = AppSettings(wifiOnly = false)
        assertContent(h.finish(id).finalPath, 1000)
    }

    @Test fun droppedConnectionsAreRetried() = runBlocking {
        server.add("/d", Resource(2 * MB, drops = AtomicInteger(6)))
        val h = harness()
        assertContent(h.finish(h.add(server.url("/d"), options = connections(4))).finalPath, 2 * MB)
    }

    @Test fun temporaryServerErrorsAreRetried() = runBlocking {
        server.add("/t", Resource(1000, failures = AtomicInteger(2)))
        val h = harness()
        assertContent(h.finish(h.add(server.url("/t"))).finalPath, 1000)
    }

    @Test fun serverThatLimitsConnectionsStillCompletes() = runBlocking {
        for (status in listOf(503, 403)) {
            val path = "/limit$status"
            val resource = server.add(
                path,
                Resource(2 * MB, delayMillis = 10, connectionLimit = 2, failureStatus = status),
            )
            val h = harness()
            assertContent(h.finish(h.add(server.url(path), options = connections(8)), 60_000).finalPath, 2 * MB)
            assertTrue("limit was hit", resource.refused.get() > 0)
        }
    }

    @Test fun unreachableServerFailsThenRetrySucceeds() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val h = harness()
        val id = h.add("http://127.0.0.1:$port/x")
        val failed = h.await(id) { it.status == DownloadStatus.FAILED }
        assertEquals(DownloadError.NETWORK, failed.error)
        assertTrue(h.store.errors.isNotEmpty())
        server.add("/x", Resource(500))
        h.engine.updateLink(id, server.url("/x"))
        assertContent(h.finish(id).finalPath, 500)
    }

    @Test fun expiredLinkKeepsPartsForANewLink() = runBlocking {
        val old = server.add("/old", Resource(2 * MB, delayMillis = 10))
        val h = harness()
        val id = h.add(server.url("/old"), "f.bin", connections(4))
        h.awaitBytes(id, 200_000)
        h.engine.pause(id)
        val kept = h.store.segments(id).sumOf { it.downloaded }
        old.failureStatus = 403
        old.failures.set(1000)
        h.engine.resume(id)
        val failed = h.await(id) { it.status == DownloadStatus.FAILED }
        assertEquals(DownloadError.LINK_EXPIRED, failed.error)
        assertEquals(kept, File(h.work, "$id").listFiles()!!.sumOf { it.length() })

        server.add("/new", Resource(2 * MB))
        h.engine.updateLink(id, server.url("/new"))
        assertContent(h.finish(id).finalPath, 2 * MB)
        assertTrue(server.rangeStarts("/new").drop(1).any { it % (MB / 2) != 0L })
    }

    @Test fun changedFileRestartsInsteadOfMixingVersions() = runBlocking {
        val resource = server.add("/c", Resource(2 * MB, delayMillis = 10))
        val h = harness()
        val id = h.add(server.url("/c"), options = connections(4))
        h.awaitBytes(id, 200_000)
        h.engine.pause(id)
        resource.seed = 9
        resource.etag = "\"v2\""
        resource.delayMillis = 0
        h.engine.resume(id)
        assertContent(h.finish(id).finalPath, 2 * MB, seed = 9)
    }

    /** Pauses midway, lets [change] alter the server, resumes and returns the finished download. */
    private suspend fun pauseThenResume(path: String, resource: Resource, change: () -> Unit = {}): Download {
        val h = harness()
        val id = h.add(server.url(path), options = connections(4))
        h.awaitBytes(id, 400_000)
        h.engine.pause(id)
        assertTrue(h.store.segments(id).sumOf { it.downloaded } >= 400_000)
        resource.delayMillis = 0
        change()
        server.requests.clear()
        h.engine.resume(id)
        return h.finish(id)
    }

    /** True if some request continued from inside a part instead of from its first byte. */
    private fun continuedMidPart(path: String) =
        server.rangeStarts(path).drop(1).any { it % (MB / 2) != 0L }

    private fun bytesRequested(path: String): Long = synchronized(server.requests) {
        server.requests.filter { it.first == path }.mapNotNull { it.second["range"] }.drop(1).sumOf {
            val (from, to) = it.removePrefix("bytes=").split('-')
            to.toLong() - from.toLong() + 1
        }
    }

    @Test fun serverWithoutValidatorsResumesAfterComparingBytes() = runBlocking {
        val resource = server.add("/v", Resource(2 * MB, etag = null, delayMillis = 15))
        assertContent(pauseThenResume("/v", resource).finalPath, 2 * MB)
        assertTrue(continuedMidPart("/v"))
        assertTrue("did not fetch the whole file again", bytesRequested("/v") < 2 * MB)
    }

    @Test fun serverWithChangingValidatorsResumes() = runBlocking {
        val resource = server.add("/u", Resource(2 * MB, unstableValidators = true, delayMillis = 15))
        assertContent(pauseThenResume("/u", resource).finalPath, 2 * MB)
        assertTrue(continuedMidPart("/u"))
        assertTrue("did not fetch the whole file again", bytesRequested("/u") < 2 * MB)
    }

    @Test fun serverThatRejectsIfRangeResumes() = runBlocking {
        val resource = server.add("/i", Resource(2 * MB, delayMillis = 15))
        // It starts rejecting the header only once there is something to resume.
        assertContent(pauseThenResume("/i", resource) { resource.rejectsIfRange = true }.finalPath, 2 * MB)
        assertTrue(continuedMidPart("/i"))
        assertTrue("never fell back to a fresh full download", server.requests.all { "range" in it.second })
    }

    @Test fun changedContentWithoutValidatorsStartsOver() = runBlocking {
        val resource = server.add("/cv", Resource(2 * MB, etag = null, delayMillis = 15))
        val done = pauseThenResume("/cv", resource) { resource.seed = 9 }
        assertContent(done.finalPath, 2 * MB, seed = 9)
    }

    @Test fun restartRecoversAnInterruptedDownload() = runBlocking {
        val resource = server.add("/s", Resource(2 * MB, delayMillis = 10))
        val store = InMemoryStore()
        val first = harness(store)
        val id = first.add(server.url("/s"), options = connections(4))
        first.awaitBytes(id, 200_000)
        first.abandon()
        assertEquals(DownloadStatus.DOWNLOADING, store.find(id)!!.status)
        resource.delayMillis = 0
        server.requests.clear()
        val second = Harness(first.root, store).also { harnesses += it }
        assertContent(second.finish(id).finalPath, 2 * MB)
        assertTrue(server.rangeStarts("/s").drop(1).any { it % (MB / 2) != 0L })
    }

    @Test fun killedProcessResumes() = runBlocking {
        val resource = server.add("/k", Resource(4 * MB, delayMillis = 15))
        val root = folder.newFolder()
        val process = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").path,
            "-cp", System.getProperty("java.class.path"),
            CrashMain::class.java.name, server.url("/k"), root.path,
        ).inheritIO().apply { environment()["LANG"] = "C.UTF-8" }.start()
        val part = File(root, "parts/1/part0")
        val deadline = System.currentTimeMillis() + 30_000
        while (part.length() < 100_000 && System.currentTimeMillis() < deadline) delay(20)
        process.destroyForcibly().waitFor()
        assertTrue("child made progress", part.length() >= 100_000)

        resource.delayMillis = 0
        server.requests.clear()
        val h = Harness(root, InMemoryStore(File(root, "store.bin"))).also { harnesses += it }
        assertContent(h.finish(1).finalPath, 4 * MB)
        assertTrue(server.rangeStarts("/k").drop(1).any { it % (MB / 2) != 0L })
    }

    @Test fun interruptedMergeIsCompleted() {
        val root = folder.newFolder()
        val parts = PartFiles(root)
        val segments = planSegments(300, true, 3, 1)
        parts.prepare(1)
        fun bytes(from: Int, to: Int) = ByteArray(to - from) { contentByte((from + it).toLong(), 0) }
        // Part 1 was merged and deleted; part 2 was only half appended when the process died.
        parts.part(1, 0).writeBytes(bytes(0, 250))
        parts.part(1, 2).writeBytes(bytes(200, 300))
        val restored = parts.progress(1, segments)
        assertTrue(restored.all(Segment::isComplete))
        assertEquals(expectedSha(300), parts.merge(1, restored) {}.sha())
    }

    @Test fun redirectKeepsCookiesButNotCredentialsAcrossOrigins() = runBlocking {
        server.add("/cdn", Resource(1000, require = mapOf("Cookie" to "session=abc", "Referer" to "http://page.example/")))
        server.redirects["/start"] = server.url("/hop", "localhost") to null
        server.redirects["/hop"] = "/cdn" to "session=abc; Path=/"
        val h = harness()
        val options = DownloadOptions(
            headers = mapOf(
                "Authorization" to "Bearer secret", "Cookie" to "mine=1",
                "X-Api-Key" to "k", "Referer" to "http://page.example/",
            ),
        )
        assertContent(h.finish(h.add(server.url("/start"), "r.bin", options)).finalPath, 1000)
        val first = server.requests.first { it.first == "/start" }.second
        assertEquals("Bearer secret", first["authorization"])
        assertEquals("mine=1", first["cookie"])
        server.requests.filter { it.first != "/start" }.forEach {
            assertFalse("authorization leaked", "authorization" in it.second)
            assertFalse("custom header leaked", "x-api-key" in it.second)
            assertFalse("user cookie leaked", it.second["cookie"].orEmpty().contains("mine"))
        }
    }

    @Test fun authorizationAndCustomHeadersAreSent() = runBlocking {
        server.add("/auth", Resource(3 * MB, require = mapOf("Authorization" to "Basic dXNlcjpwYXNz", "X-Token" to "7")))
        val h = harness()
        val bare = h.add(server.url("/auth"))
        assertEquals(DownloadError.AUTH_REQUIRED, h.await(bare) { it.status == DownloadStatus.FAILED }.error)
        val options = DownloadOptions(headers = mapOf("Authorization" to "Basic dXNlcjpwYXNz", "X-Token" to "7"))
        assertContent(h.finish(h.add(server.url("/auth"), "a.bin", options)).finalPath, 3 * MB)
    }

    @Test fun arabicNames() = runBlocking {
        val encoded = "%D9%85%D9%84%D9%81%20%D8%B9%D8%B1%D8%A8%D9%8A.pdf"
        server.add("/1", Resource(10, disposition = "attachment; filename*=UTF-8''$encoded"))
        server.add("/$encoded", Resource(10))
        val h = harness()
        for (path in listOf("/1", "/$encoded")) {
            val done = h.finish(h.add(server.url(path)))
            assertTrue(done.fileName == "ملف عربي.pdf")
            assertTrue(File(done.finalPath!!).name.startsWith("ملف عربي"))
        }
        assertEquals(setOf("ملف عربي.pdf", "ملف عربي (1).pdf"), h.output.list()!!.toSet())
    }

    @Test fun chosenFolderIsUsed() = runBlocking {
        server.add("/f", Resource(10))
        val h = harness()
        val target = folder.newFolder()
        val done = h.finish(h.add(server.url("/f"), "x.bin", DownloadOptions(destination = target.path)))
        assertEquals(File(target, "x.bin").path, done.finalPath)
    }

    @Test fun priorityAndConcurrencyLimit() = runBlocking {
        listOf("/q1", "/q2", "/q3").forEach { server.add(it, Resource(200_000, delayMillis = 10)) }
        val h = harness(settings = AppSettings(maxConcurrent = 1))
        val first = h.add(server.url("/q1"))
        h.await(first) { it.status.isActive }
        val normal = h.add(server.url("/q2"))
        val high = h.add(server.url("/q3"), options = DownloadOptions(priority = DownloadPriority.HIGH))
        delay(100)
        assertEquals(DownloadStatus.QUEUED, h.store.find(normal)!!.status)
        h.finish(first)
        h.finish(normal)
        assertTrue(h.store.find(high)!!.completedAt!! <= h.store.find(normal)!!.completedAt!!)
        assertTrue(server.requests.indexOfFirst { it.first == "/q3" } < server.requests.indexOfFirst { it.first == "/q2" })
    }

    @Test fun severalRunTogetherAndPauseAll() = runBlocking {
        val resources = listOf("/x1", "/x2", "/x3").map { server.add(it, Resource(MB, delayMillis = 15)) }
        val h = harness()
        val ids = listOf("/x1", "/x2", "/x3").map { h.add(server.url(it)) }
        ids.forEach { h.awaitBytes(it, 50_000) }
        assertEquals(3, h.engine.live.value.size)
        h.engine.pauseAll()
        ids.forEach { assertEquals(DownloadStatus.PAUSED, h.store.find(it)!!.status) }
        assertTrue(h.engine.live.value.isEmpty())
        resources.forEach { it.delayMillis = 0 }
        h.engine.resumeAll()
        ids.forEach { assertContent(h.finish(it).finalPath, MB) }
    }

    @Test fun cancelAndDeleteRemoveData() = runBlocking {
        val resource = server.add("/z", Resource(MB, delayMillis = 15))
        val h = harness()
        val id = h.add(server.url("/z"))
        h.awaitBytes(id, 50_000)
        h.engine.cancel(id)
        assertEquals(DownloadStatus.CANCELLED, h.store.find(id)!!.status)
        assertFalse(File(h.work, "$id").exists())
        resource.delayMillis = 0
        h.engine.retry(id)
        val path = h.finish(id).finalPath!!
        h.engine.delete(id, deleteFile = true)
        assertEquals(null, h.store.find(id))
        assertFalse(File(path).exists())
    }

    @Test fun cloudLinksAreResolvedAndRenewedWhenTheTokenExpires() = runBlocking {
        val resource = server.add("/cloud", Resource(2 * MB, require = mapOf("Authorization" to "Bearer t1"), delayMillis = 8))
        var issued = 0
        val resolver = object : com.downloadmaster.core.common.LinkResolver {
            override suspend fun resolve(source: String): com.downloadmaster.core.common.ResolvedLink {
                assertEquals("test:file", source)
                return com.downloadmaster.core.common.ResolvedLink(
                    server.url("/cloud"), mapOf("Authorization" to "Bearer t${++issued}"),
                )
            }
        }
        val h = Harness(folder.newFolder(), links = resolver).also { harnesses += it }
        val id = h.add("https://cloud.invalid/file", "c.bin", DownloadOptions(connections = 4, source = "test:file"))
        h.awaitBytes(id, 200_000)
        h.engine.pause(id)
        // The first token is no longer accepted.
        resource.require = mapOf("Authorization" to "Bearer t3")
        resource.delayMillis = 0
        h.engine.resume(id)
        val done = h.finish(id)
        assertContent(done.finalPath, 2 * MB)
        assertEquals(3, issued)
        assertTrue("temporary credentials are not stored", done.headers.isEmpty())
        assertEquals("https://cloud.invalid/file", done.url)
    }

    @Test fun redirectToTorrentIsRefused() = runBlocking {
        server.redirects["/go"] = "/file.torrent" to null
        val h = harness()
        val failed = h.await(h.add(server.url("/go"))) { it.status == DownloadStatus.FAILED }
        assertEquals(DownloadError.TORRENT, failed.error)
    }
}
