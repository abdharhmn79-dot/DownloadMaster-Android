package com.downloadmaster.core.network

import com.downloadmaster.core.common.RemoteFileInfo
import com.downloadmaster.core.common.RemoteFileInspector
import com.downloadmaster.core.security.FileNames
import java.io.IOException
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import retrofit2.Response
import retrofit2.http.HEAD
import retrofit2.http.Headers
import retrofit2.http.Url

interface FileHeadService {
    // identity keeps Content-Length equal to the real file size.
    @Headers("Accept-Encoding: identity")
    @HEAD
    suspend fun head(@Url url: String): Response<Void>
}

class HttpFileInspector @Inject constructor(
    private val service: FileHeadService,
) : RemoteFileInspector {

    override suspend fun inspect(url: String): Result<RemoteFileInfo> = try {
        val response = service.head(url)
        if (response.isSuccessful) {
            val headers = response.headers()
            Result.success(
                RemoteFileInfo(
                    fileName = FileNames.fromContentDisposition(headers["Content-Disposition"]),
                    mimeType = headers["Content-Type"]?.substringBefore(';')?.trim(),
                    totalBytes = headers["Content-Length"]?.toLongOrNull()?.takeIf { it >= 0 },
                    supportsRanges = headers["Accept-Ranges"].equals("bytes", ignoreCase = true),
                ),
            )
        } else {
            Result.failure(IOException("HTTP ${response.code()}"))
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }
}
