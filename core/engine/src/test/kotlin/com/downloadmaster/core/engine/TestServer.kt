package com.downloadmaster.core.engine

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Deterministic content that needs no memory, so large files are cheap to serve. */
fun contentByte(position: Long, seed: Int): Byte = ((position * 31 + (position shr 11) * 7 + seed) % 251).toByte()

fun expectedSha(size: Long, seed: Int = 0): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var position = 0L
    while (position < size) {
        val count = minOf(buffer.size.toLong(), size - position).toInt()
        for (i in 0 until count) buffer[i] = contentByte(position + i, seed)
        digest.update(buffer, 0, count)
        position += count
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

class Resource(
    var size: Long,
    var seed: Int = 0,
    var ranges: Boolean = true,
    var etag: String? = "\"v1\"",
    var lastModified: String? = null,
    var disposition: String? = null,
    var mime: String = "application/octet-stream",
    /** Pause after each 16 KiB block, to make a transfer slow enough to interrupt. */
    @Volatile var delayMillis: Long = 0,
    /** Cut this many responses after [dropAfter] bytes. */
    val drops: AtomicInteger = AtomicInteger(),
    var dropAfter: Long = 100_000,
    /** Answer this status while [failures] is above zero. */
    val failures: AtomicInteger = AtomicInteger(),
    var failureStatus: Int = 503,
    /** Required request headers; a mismatch answers 401. */
    var require: Map<String, String> = emptyMap(),
    /** Simultaneous transfers allowed before answering [failureStatus]. */
    var connectionLimit: Int = Int.MAX_VALUE,
    /** Like many download proxies: a new ETag and Last-Modified on every response, If-Range ignored. */
    var unstableValidators: Boolean = false,
    /** Honours Range but answers the whole file whenever If-Range is present. */
    var rejectsIfRange: Boolean = false,
    /** Real bytes to serve instead of generated content. */
    var body: ByteArray? = null,
) {
    val version = AtomicInteger()
    val open = AtomicInteger()
    val refused = AtomicInteger()
}

class TestServer(private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 100)) {
    val resources = HashMap<String, Resource>()
    val redirects = HashMap<String, Pair<String, String?>>()
    val requests: MutableList<Pair<String, Map<String, String>>> = Collections.synchronizedList(mutableListOf())
    private val executor = Executors.newCachedThreadPool()

    init {
        server.executor = executor
        server.createContext("/") { handle(it) }
        server.start()
    }

    val port get() = server.address.port

    fun url(path: String, host: String = "127.0.0.1") = "http://$host:$port$path"

    fun add(path: String, resource: Resource) = resource.also { resources[path] = it }

    fun rangeStarts(path: String): List<Long> = synchronized(requests) {
        requests.filter { it.first == path }.mapNotNull {
            it.second["range"]?.removePrefix("bytes=")?.substringBefore('-')?.toLong()
        }
    }

    /** Serves every file of [directory] under [prefix]; [configure] can slow a file down or break it. */
    fun serve(prefix: String, directory: File, configure: (Resource) -> Unit = {}) {
        directory.listFiles()!!.filter { it.isFile }.forEach { file ->
            val bytes = file.readBytes()
            val mime = when (file.extension) {
                "m3u8" -> "application/vnd.apple.mpegurl"
                "mpd" -> "application/dash+xml"
                "mp4", "m4s" -> "video/mp4"
                else -> "application/octet-stream"
            }
            resources["$prefix/${file.name}"] =
                Resource(bytes.size.toLong(), body = bytes, mime = mime).also(configure)
        }
    }

    fun stop() {
        server.stop(0)
        executor.shutdownNow()
    }

    private fun handle(exchange: HttpExchange) {
        try {
            respond(exchange)
        } catch (_: Exception) {
            // The client went away; expected when pausing.
        } finally {
            exchange.close()
        }
    }

    private fun respond(exchange: HttpExchange) {
        val path = exchange.requestURI.rawPath
        val headers = exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.first() }
        requests += path to headers
        redirects[path]?.let { (location, cookie) ->
            exchange.responseHeaders.add("Location", location)
            if (cookie != null) exchange.responseHeaders.add("Set-Cookie", cookie)
            exchange.sendResponseHeaders(302, -1)
            return
        }
        val resource = resources[path] ?: return exchange.sendResponseHeaders(404, -1)
        if (resource.require.any { headers[it.key.lowercase()] != it.value }) {
            return exchange.sendResponseHeaders(401, -1)
        }
        if (resource.failures.getAndDecrement() > 0) return exchange.sendResponseHeaders(resource.failureStatus, -1)

        if (resource.open.incrementAndGet() > resource.connectionLimit) {
            resource.open.decrementAndGet()
            resource.refused.incrementAndGet()
            return exchange.sendResponseHeaders(resource.failureStatus, -1)
        }
        try {
            send(exchange, resource, headers)
        } finally {
            resource.open.decrementAndGet()
        }
    }

    private fun send(exchange: HttpExchange, resource: Resource, headers: Map<String, String>) {
        val out = exchange.responseHeaders
        out.add("Content-Type", resource.mime)
        if (resource.unstableValidators) {
            val number = resource.version.incrementAndGet()
            out.add("ETag", "\"r$number\"")
            out.add("Last-Modified", "Mon, 28 Dec 2026 10:00:${"%02d".format(number % 60)} GMT")
        } else {
            resource.etag?.let { out.add("ETag", it) }
            resource.lastModified?.let { out.add("Last-Modified", it) }
        }
        resource.disposition?.let { out.add("Content-Disposition", it) }
        var start = 0L
        var end = resource.size - 1
        var status = 200
        val range = headers["range"]?.takeIf { resource.ranges }
        val ifRange = headers["if-range"]
        val accepted = ifRange == null || resource.unstableValidators ||
            (!resource.rejectsIfRange && (ifRange == resource.etag || ifRange == resource.lastModified))
        if (range != null && accepted) {
            val (from, to) = range.removePrefix("bytes=").split('-')
            start = from.toLong()
            if (to.isNotEmpty()) end = minOf(end, to.toLong())
            status = 206
            out.add("Content-Range", "bytes $start-$end/${resource.size}")
        }
        val length = end - start + 1
        exchange.sendResponseHeaders(status, if (length == 0L) -1 else length)
        if (length == 0L) return
        val drop = length > resource.dropAfter && resource.drops.getAndDecrement() > 0
        val limit = if (drop) resource.dropAfter else length
        val buffer = ByteArray(16 * 1024)
        var sent = 0L
        while (sent < limit) {
            val count = minOf(buffer.size.toLong(), limit - sent).toInt()
            val body = resource.body
            if (body != null) {
                body.copyInto(buffer, 0, (start + sent).toInt(), (start + sent + count).toInt())
            } else {
                for (i in 0 until count) buffer[i] = contentByte(start + sent + i, resource.seed)
            }
            exchange.responseBody.write(buffer, 0, count)
            sent += count
            if (resource.delayMillis > 0) {
                exchange.responseBody.flush()
                Thread.sleep(resource.delayMillis)
            }
        }
        exchange.responseBody.flush()
    }
}
