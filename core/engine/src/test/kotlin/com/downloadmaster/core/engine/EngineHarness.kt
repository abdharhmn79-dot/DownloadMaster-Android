package com.downloadmaster.core.engine

import com.downloadmaster.core.common.AppSettings
import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadOptions
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.NewDownload
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals

class FakeNetwork : NetworkMonitor {
    override val state = MutableStateFlow(NetworkState(connected = true, unmetered = true))
}

val testConfig = EngineConfig(
    maxRetries = 3, retryBaseMillis = 20, retryMaxMillis = 100,
    minPartBytes = 16 * 1024, streamChunkBytes = 32 * 1024, tickMillis = 20, saveMillis = 50, readTimeoutMillis = 5_000,
)

class Harness(
    val root: File,
    val store: InMemoryStore = InMemoryStore(),
    val settings: MutableStateFlow<AppSettings> = MutableStateFlow(AppSettings()),
    client: OkHttpClient = OkHttpClient(),
    config: EngineConfig = testConfig,
    links: com.downloadmaster.core.common.LinkResolver? = null,
) {
    val network = FakeNetwork()
    val output = File(root, "done")
    val work = File(root, "parts")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val engine = DownloadEngine(
        store, client, work, DirectoryPublisher { output }, network, settings, scope, config, links = links,
    )

    init {
        engine.start()
    }

    suspend fun add(url: String, name: String? = null, options: DownloadOptions = DownloadOptions()): Long =
        store.add(NewDownload(url, name ?: "download", null, null, false, name != null, options))

    suspend fun await(id: Long, millis: Long = 30_000, until: (Download) -> Boolean): Download = try {
        withTimeout(millis) { store.observeDownloads().first { list -> list.any { it.id == id && until(it) } } }
            .first { it.id == id }
    } catch (error: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("Timed out; last state: ${store.find(id)}")
    }

    suspend fun finish(id: Long, millis: Long = 30_000): Download {
        val result = await(id, millis) { it.status == DownloadStatus.COMPLETED || it.status == DownloadStatus.FAILED }
        assertEquals(result.errorDetail, DownloadStatus.COMPLETED, result.status)
        return result
    }

    /** Stops everything without pausing, like the process being removed. */
    fun abandon() = runBlocking {
        scope.cancel()
        scope.coroutineContext.job.join()
    }
}

fun File.sha(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
