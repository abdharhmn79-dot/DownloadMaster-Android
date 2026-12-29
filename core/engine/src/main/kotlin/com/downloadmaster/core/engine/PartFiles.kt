package com.downloadmaster.core.engine

import com.downloadmaster.core.common.Segment
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Splits [totalBytes] into at most [connections] ranges of at least [minPartBytes]. */
internal fun planSegments(totalBytes: Long?, ranges: Boolean, connections: Int, minPartBytes: Long): List<Segment> {
    if (!ranges || totalBytes == null || totalBytes <= 0) {
        return listOf(Segment(0, 0, if (totalBytes != null && totalBytes > 0) totalBytes - 1 else -1))
    }
    val count = minOf(connections.coerceIn(1, 32).toLong(), maxOf(1, totalBytes / minPartBytes)).toInt()
    val size = totalBytes / count
    return List(count) { index ->
        val start = index * size
        Segment(index, start, if (index == count - 1) totalBytes - 1 else start + size - 1)
    }
}

/**
 * Temporary files, one per part. The length of a part on disk is the only trusted
 * progress value, so a crash can never leave the database ahead of the data.
 */
internal class PartFiles(private val root: File) {
    fun directory(id: Long) = File(root, id.toString())

    fun part(id: Long, index: Int) = File(directory(id), "part$index")

    fun prepare(id: Long) {
        val directory = directory(id)
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create $directory")
    }

    fun clear(id: Long) {
        directory(id).deleteRecursively()
    }

    fun usableSpace(): Long = generateSequence(root) { it.parentFile }.first { it.exists() }.usableSpace

    fun removeOrphans(known: Set<Long>) {
        root.listFiles()?.filter { it.name.toLongOrNull() !in known }?.forEach { it.deleteRecursively() }
    }

    fun progress(id: Long, segments: List<Segment>): List<Segment> {
        val first = part(id, 0).length()
        val last = segments.lastOrNull() ?: return segments
        if (last.end >= 0 && first > last.end + 1) {
            clear(id)
            return segments.map { it.copy(downloaded = 0) }
        }
        return segments.map { segment ->
            val length = segment.length
            val file = part(id, segment.index)
            val done = when {
                length == null -> file.length()
                segment.index == 0 -> minOf(first, length)
                file.exists() -> if (file.length() > length) {
                    file.delete()
                    0
                } else {
                    file.length()
                }
                // Already appended to part 0 by an interrupted merge.
                first > segment.end -> length
                else -> 0
            }
            segment.copy(downloaded = done)
        }
    }

    /** Reads saved bytes of a part, also when an interrupted merge already moved them to part 0. */
    fun read(id: Long, segment: Segment, offset: Long, count: Int): ByteArray {
        val own = part(id, segment.index)
        val (file, position) = if (own.exists()) own to offset else part(id, 0) to segment.start + offset
        return RandomAccessFile(file, "r").use { input ->
            input.seek(position)
            ByteArray(count).also(input::readFully)
        }
    }

    /**
     * Appends every part to part 0, deleting each after it is synced. At most one
     * part of extra space is needed, and an interrupted merge can simply run again.
     */
    fun merge(id: Long, segments: List<Segment>, checkActive: () -> Unit): File {
        val output = part(id, 0)
        RandomAccessFile(output, "rw").use { target ->
            val buffer = ByteArray(256 * 1024)
            for (segment in segments.drop(1)) {
                val source = part(id, segment.index)
                if (!source.exists()) {
                    if (target.length() <= segment.end) throw IOException("Part ${segment.index} is missing")
                    continue
                }
                if (source.length() != segment.length) throw IOException("Part ${segment.index} is incomplete")
                target.setLength(segment.start)
                target.seek(segment.start)
                source.inputStream().use { input ->
                    while (true) {
                        checkActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        target.write(buffer, 0, read)
                    }
                }
                target.fd.sync()
                source.delete()
            }
        }
        return output
    }
}
