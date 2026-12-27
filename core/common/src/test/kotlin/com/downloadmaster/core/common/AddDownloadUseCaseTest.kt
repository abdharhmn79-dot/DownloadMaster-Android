package com.downloadmaster.core.common

import com.downloadmaster.core.security.UrlRejection
import java.io.IOException
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class AddDownloadUseCaseTest {
    private class RecordingRepository : DownloadRepository {
        val added = mutableListOf<NewDownload>()
        val errors = mutableListOf<String>()
        override fun observeDownloads() = emptyFlow<List<Download>>()
        override suspend fun add(download: NewDownload): Long {
            added += download
            return added.size.toLong()
        }
        override suspend fun remove(id: Long) = Unit
        override suspend fun logError(source: String, message: String) {
            errors += "$source: $message"
        }
        override suspend fun pruneErrorsBefore(timestamp: Long) = 0
    }

    private fun inspector(result: Result<RemoteFileInfo>) = object : RemoteFileInspector {
        override suspend fun inspect(url: String) = result
    }

    @Test fun unreachableServerStillQueuesAndLogs() = runBlocking {
        val repository = RecordingRepository()
        val useCase = AddDownloadUseCase(repository, inspector(Result.failure(IOException("offline"))))
        assertEquals(AddDownloadResult.Added(1), useCase("https://example.com/a.zip"))
        assertEquals("a.zip", repository.added.single().fileName)
        assertEquals(listOf("example.com: offline"), repository.errors)
    }

    @Test fun torrentContentTypeIsRejected() = runBlocking {
        val repository = RecordingRepository()
        val info = RemoteFileInfo(null, "application/x-bittorrent", 1, false)
        val useCase = AddDownloadUseCase(repository, inspector(Result.success(info)))
        assertEquals(AddDownloadResult.Rejected(UrlRejection.TORRENT), useCase("https://example.com/get"))
        assertEquals(0, repository.added.size)
    }
}
