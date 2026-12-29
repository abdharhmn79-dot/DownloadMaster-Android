package com.downloadmaster.core.engine

import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

data class NetworkState(val connected: Boolean, val unmetered: Boolean)

interface NetworkMonitor {
    val state: StateFlow<NetworkState>
}

/** Moves a finished file to its final location and returns that location. */
interface FilePublisher {
    suspend fun publish(source: File, fileName: String, destination: String?): String
    suspend fun delete(location: String)
}

class DirectoryPublisher(private val defaultDirectory: () -> File) : FilePublisher {
    private val lock = Any()

    override suspend fun publish(source: File, fileName: String, destination: String?): String =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val directory = destination?.let(::File) ?: defaultDirectory()
                if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create $directory")
                val target = unused(directory, fileName)
                if (!source.renameTo(target)) {
                    source.copyTo(target)
                    source.delete()
                }
                target.absolutePath
            }
        }

    override suspend fun delete(location: String) {
        withContext(Dispatchers.IO) { File(location).delete() }
    }

    /** "name.ext", then "name (1).ext", and so on; existing files are never overwritten. */
    private fun unused(directory: File, name: String): File {
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        var candidate = File(directory, name)
        var number = 1
        while (candidate.exists()) {
            candidate = File(directory, "${name.substring(0, dot)} (${number++})${name.substring(dot)}")
        }
        return candidate
    }
}

/** Joins separate video and audio files that the built-in MP4 joiner cannot handle. */
interface TrackMuxer {
    /** Writes [output] as [extension] ("mp4" or "webm"); returns false if the tracks are incompatible. */
    suspend fun mux(video: File, audio: File, output: File, extension: String): Boolean
}

data class EngineConfig(
    val maxRetries: Int = 6,
    val retryBaseMillis: Long = 1_000,
    val retryMaxMillis: Long = 30_000,
    /** Files are not split into parts smaller than this. */
    val minPartBytes: Long = 512 * 1024,
    val tickMillis: Long = 500,
    val saveMillis: Long = 1_000,
    val readTimeoutMillis: Long = 30_000,
    /** Request size when a stream track is one large file. */
    val streamChunkBytes: Long = 2L * 1024 * 1024,
)
