package com.downloadmaster.core.engine.media

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Joins a fragmented-MP4 video file and audio file into one file without re-encoding:
 * one `moov` with both tracks, then the fragments of both in time order.
 */
internal object Fmp4Muxer {
    private class Box(val type: String, val offset: Long, val size: Long)

    private class Fragment(val offset: Long, val length: Long, val moofSize: Int, val seconds: Double)

    private class Input(
        val file: File,
        val ftyp: ByteArray,
        val mvhd: ByteArray,
        val trak: ByteArray,
        val trex: ByteArray,
        val fragments: List<Fragment>,
    )

    /** Returns false, leaving no output, if either input is not a single-track fragmented MP4. */
    fun mux(video: File, audio: File, output: File, checkActive: () -> Unit): Boolean {
        val inputs = try {
            listOf(read(video) ?: return false, read(audio) ?: return false)
        } catch (_: RuntimeException) {
            return false
        } catch (_: IOException) {
            // Not MP4 at all, for example MPEG-TS or WebM.
            return false
        }
        RandomAccessFile(output, "rw").use { out ->
            out.setLength(0)
            out.write(inputs[0].ftyp)
            out.write(header(inputs))
            val next = intArrayOf(0, 0)
            var sequence = 1
            while (true) {
                checkActive()
                val track = (0..1).filter { next[it] < inputs[it].fragments.size }
                    .minByOrNull { inputs[it].fragments[next[it]].seconds } ?: break
                copy(inputs[track], inputs[track].fragments[next[track]++], track + 1, sequence++, out)
            }
            out.fd.sync()
        }
        return true
    }

    private fun boxes(file: RandomAccessFile, from: Long, end: Long): List<Box> = buildList {
        var at = from
        while (at + 8 <= end) {
            file.seek(at)
            var size = file.readInt().toLong() and 0xffffffffL
            val type = String(ByteArray(4).also(file::readFully), Charsets.ISO_8859_1)
            if (size == 1L) size = file.readLong() else if (size == 0L) size = end - at
            if (size < 8 || at + size > end) throw IOException("Damaged MP4 box")
            add(Box(type, at, size))
            at += size
        }
    }

    /** Child boxes inside an in-memory box: type to (start, size). */
    private fun children(data: ByteArray, from: Int = 8, end: Int = data.size): List<Triple<String, Int, Int>> = buildList {
        val buffer = ByteBuffer.wrap(data)
        var at = from
        while (at + 8 <= end) {
            val size = buffer.getInt(at)
            if (size < 8 || at + size > end) break
            add(Triple(String(data, at + 4, 4, Charsets.ISO_8859_1), at, size))
            at += size
        }
    }

    private fun child(data: ByteArray, vararg path: String): Pair<Int, Int>? {
        var start = 0
        var size = data.size
        for (type in path) {
            val found = children(data, start + 8, start + size).firstOrNull { it.first == type } ?: return null
            start = found.second
            size = found.third
        }
        return start to size
    }

    private fun load(file: RandomAccessFile, box: Box): ByteArray {
        if (box.size > 32 * 1024 * 1024) throw IOException("MP4 header is too large")
        file.seek(box.offset)
        return ByteArray(box.size.toInt()).also(file::readFully)
    }

    private fun read(source: File): Input? = RandomAccessFile(source, "r").use { file ->
        val top = boxes(file, 0, file.length())
        val ftyp = top.firstOrNull { it.type == "ftyp" }?.let { load(file, it) } ?: return null
        val moov = top.firstOrNull { it.type == "moov" }?.let { load(file, it) } ?: return null
        val inner = children(moov)
        val traks = inner.filter { it.first == "trak" }
        if (traks.size != 1) return null
        fun cut(start: Int, size: Int) = moov.copyOfRange(start, start + size)
        val trak = cut(traks[0].second, traks[0].third)
        val mvhd = inner.firstOrNull { it.first == "mvhd" }?.let { cut(it.second, it.third) } ?: return null
        val (mvex, mvexSize) = child(moov, "mvex") ?: return null
        val trex = children(moov, mvex + 8, mvex + mvexSize).firstOrNull { it.first == "trex" }
            ?.let { cut(it.second, it.third) } ?: return null
        val (mdhd, _) = child(trak, "mdia", "mdhd") ?: return null
        val timescale = ByteBuffer.wrap(trak).getInt(mdhd + if (trak[mdhd + 8] == 1.toByte()) 28 else 20)

        val fragments = mutableListOf<Fragment>()
        top.forEachIndexed { index, box ->
            if (box.type != "moof") return@forEachIndexed
            val data = top.drop(index + 1).firstOrNull { it.type == "mdat" } ?: return null
            val moof = load(file, box)
            val time = child(moof, "traf", "tfdt")?.let { (at, _) ->
                val buffer = ByteBuffer.wrap(moof)
                if (moof[at + 8] == 1.toByte()) buffer.getLong(at + 12) else buffer.getInt(at + 12).toLong() and 0xffffffffL
            } ?: return null
            fragments += Fragment(
                box.offset, data.offset + data.size - box.offset, box.size.toInt(),
                time.toDouble() / timescale.coerceAtLeast(1),
            )
        }
        if (fragments.isEmpty()) return null
        Input(source, ftyp, mvhd, trak, trex, fragments)
    }

    private fun box(type: String, vararg content: ByteArray): ByteArray {
        val size = 8 + content.sumOf { it.size }
        val result = ByteBuffer.allocate(size).putInt(size).put(type.toByteArray(Charsets.ISO_8859_1))
        content.forEach { result.put(it) }
        return result.array()
    }

    private fun header(inputs: List<Input>): ByteArray {
        val mvhd = inputs[0].mvhd.copyOf()
        ByteBuffer.wrap(mvhd).putInt(mvhd.size - 4, 3) // next_track_ID
        val traks = inputs.mapIndexed { index, input ->
            val trak = input.trak.copyOf()
            val (tkhd, _) = child(trak, "tkhd") ?: throw IOException("Track without header")
            ByteBuffer.wrap(trak).putInt(tkhd + if (trak[tkhd + 8] == 1.toByte()) 28 else 20, index + 1)
            trak
        }
        val trexes = inputs.mapIndexed { index, input ->
            input.trex.copyOf().also { ByteBuffer.wrap(it).putInt(12, index + 1) }
        }
        return box("moov", mvhd, traks[0], traks[1], box("mvex", trexes[0], trexes[1]))
    }

    private fun copy(input: Input, fragment: Fragment, track: Int, sequence: Int, out: RandomAccessFile) {
        RandomAccessFile(input.file, "r").use { source ->
            source.seek(fragment.offset)
            val moof = ByteArray(fragment.moofSize).also(source::readFully)
            val buffer = ByteBuffer.wrap(moof)
            child(moof, "mfhd")?.let { (at, _) -> buffer.putInt(at + 12, sequence) }
            val (tfhd, _) = child(moof, "traf", "tfhd") ?: throw IOException("Fragment without track header")
            buffer.putInt(tfhd + 12, track)
            if (buffer.getInt(tfhd + 8) and 0x1 != 0) {
                // An absolute data offset has to move with the fragment.
                buffer.putLong(tfhd + 16, buffer.getLong(tfhd + 16) - fragment.offset + out.filePointer)
            }
            out.write(moof)
            var position = fragment.offset + fragment.moofSize
            val end = fragment.offset + fragment.length
            while (position < end) {
                val sent = source.channel.transferTo(position, end - position, out.channel)
                if (sent <= 0) throw IOException("Cannot copy media data")
                position += sent
            }
        }
    }
}
