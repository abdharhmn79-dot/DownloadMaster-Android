package com.downloadmaster.core.engine

import com.downloadmaster.core.common.DownloadError
import com.downloadmaster.core.security.FileNames
import com.downloadmaster.core.security.UrlValidator
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response

/** A failure that retrying cannot fix. */
internal class DownloadFailure(val error: DownloadError, message: String) : Exception(message)

/** A temporary server answer such as 429 or 503. */
internal class RetryLater(
    message: String,
    val afterMillis: Long?,
    val exhausted: DownloadError = DownloadError.NETWORK,
) : IOException(message)

/** The file on the server is no longer the one the saved parts came from. */
internal class RemoteChanged : Exception()

internal data class Probe(
    val totalBytes: Long?,
    val supportsRanges: Boolean,
    val etag: String?,
    val lastModified: String?,
    val mimeType: String?,
    val dispositionName: String?,
    val finalUrl: String,
)

internal val ioDispatcher = Dispatchers.IO.limitedParallelism(128)

private val redirectCodes = setOf(301, 302, 303, 307, 308)

/** Headers that may follow a redirect to another origin. Credentials never do. */
private val portableHeaders = setOf("user-agent", "accept", "accept-language", "referer")

internal class EngineHttp(base: OkHttpClient, config: EngineConfig) {
    private val client = base.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        // A whole-call timeout would abort large files.
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .readTimeout(config.readTimeoutMillis, TimeUnit.MILLISECONDS)
        // HTTP/2 would multiplex every part over one TCP connection.
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectionPool(ConnectionPool(32, 1, TimeUnit.MINUTES))
        .build()

    /** Runs a GET, following redirects. Cancelling the coroutine aborts the socket. */
    suspend fun <T> get(
        url: String,
        headers: Map<String, String>,
        extra: Map<String, String>,
        block: (Response) -> T,
    ): T = coroutineScope {
        val current = AtomicReference<Call?>()
        val canceller = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                current.get()?.cancel()
            }
        }
        try {
            withContext(ioDispatcher) {
                val origin = url.toHttpUrlOrNull()
                    ?: throw DownloadFailure(DownloadError.BAD_REQUEST, "Invalid URL")
                var target: HttpUrl = origin
                val cookies = mutableListOf<Cookie>()
                repeat(20) {
                    val call = client.newCall(request(origin, target, headers, extra, cookies))
                    current.set(call)
                    ensureActive()
                    call.execute().use { response ->
                        if (response.code !in redirectCodes) return@withContext block(response)
                        cookies.addAll(Cookie.parseAll(target, response.headers))
                        target = redirectTarget(target, response.header("Location"))
                    }
                }
                throw DownloadFailure(DownloadError.HTTP, "Too many redirects")
            }
        } finally {
            canceller.cancel()
        }
    }

    /** Asks for the first byte: works with GET-only signed links and reveals Range support. */
    suspend fun probe(url: String, headers: Map<String, String>): Probe =
        get(url, headers, mapOf("Range" to "bytes=0-0")) { response ->
            val range = response.header("Content-Range")
            val total: Long?
            val ranges: Boolean
            when (response.code) {
                206 -> {
                    total = range?.substringAfter('/')?.trim()?.toLongOrNull()
                    ranges = total != null
                }
                200 -> {
                    total = response.body?.contentLength()?.takeIf { it >= 0 }
                    ranges = false
                }
                416 -> {
                    if (range?.substringAfter('/')?.trim() != "0") throw failureFor(response)
                    total = 0
                    ranges = false
                }
                else -> throw failureFor(response)
            }
            Probe(
                totalBytes = total,
                supportsRanges = ranges,
                etag = response.header("ETag"),
                lastModified = response.header("Last-Modified"),
                mimeType = response.header("Content-Type")?.substringBefore(';')?.trim(),
                dispositionName = FileNames.fromContentDisposition(response.header("Content-Disposition")),
                finalUrl = response.request.url.toString(),
            )
        }

    private fun request(
        origin: HttpUrl,
        target: HttpUrl,
        headers: Map<String, String>,
        extra: Map<String, String>,
        jar: List<Cookie>,
    ): Request = try {
        val upgraded = origin.host == target.host && !origin.isHttps && target.isHttps &&
            origin.port == 80 && target.port == 443
        val sameOrigin = upgraded ||
            (origin.host == target.host && origin.port == target.port && origin.scheme == target.scheme)
        val builder = Request.Builder().url(target)
            .header("User-Agent", "DownloadMaster/0.2")
            .header("Accept", "*/*")
        var userCookie: String? = null
        headers.forEach { (name, value) ->
            when {
                name.equals("Cookie", true) -> if (sameOrigin) userCookie = value
                sameOrigin || name.lowercase() in portableHeaders ->
                    builder.header(
                        name,
                        if (name.equals("Referer", true)) value.toHttpUrlOrNull()?.toString() ?: value else value,
                    )
            }
        }
        val cookie = (listOfNotNull(userCookie) + jar.filter { it.matches(target) }.map { "${it.name}=${it.value}" })
            .joinToString("; ")
        if (cookie.isNotEmpty()) builder.header("Cookie", cookie)
        builder.header("Accept-Encoding", "identity")
        extra.forEach { (name, value) -> builder.header(name, value) }
        builder.build()
    } catch (error: IllegalArgumentException) {
        // OkHttp's message can quote the header value, so it is not passed on.
        throw DownloadFailure(DownloadError.BAD_REQUEST, "A request header has invalid characters")
    }

    private fun redirectTarget(from: HttpUrl, location: String?): HttpUrl {
        if (location?.startsWith("magnet:", true) == true) {
            throw DownloadFailure(DownloadError.TORRENT, "Redirected to a magnet link")
        }
        val next = location?.let { from.resolve(it) }
            ?: throw DownloadFailure(DownloadError.HTTP, "Unsupported redirect")
        if (UrlValidator.isTorrent(next.encodedPath, null)) {
            throw DownloadFailure(DownloadError.TORRENT, "Redirected to a torrent file")
        }
        return next
    }
}

/**
 * Headers for a resource that a playlist or manifest points to. Cookies, authorization and
 * custom headers stay with the host they were given for.
 */
internal fun headersFor(url: String, source: String, headers: Map<String, String>): Map<String, String> {
    val target = url.toHttpUrlOrNull()
    val origin = source.toHttpUrlOrNull()
    val same = target != null && origin != null && target.host == origin.host && target.port == origin.port &&
        (target.isHttps || !origin.isHttps)
    return if (same) headers else headers.filterKeys { it.lowercase() in portableHeaders || it.equals("Origin", true) }
}

internal fun failureFor(response: Response): Exception {
    val message = "HTTP ${response.code}"
    return when (response.code) {
        401, 407 -> DownloadFailure(DownloadError.AUTH_REQUIRED, message)
        403, 404, 410 -> DownloadFailure(DownloadError.LINK_EXPIRED, message)
        408, 425, 429, 500, 502, 503, 504 -> RetryLater(
            message,
            response.header("Retry-After")?.toLongOrNull()?.coerceIn(0, 60)?.times(1000),
        )
        else -> DownloadFailure(DownloadError.HTTP, message)
    }
}
