package com.downloadmaster.core.files

import com.downloadmaster.core.security.FileNames
import com.github.junrar.Archive
import com.github.junrar.exception.RarException
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

enum class ArchiveType { ZIP, RAR, RAR5 }

enum class ArchiveProblem { PASSWORD, RAR5, DAMAGED, TOO_BIG }

class ArchiveException(val problem: ArchiveProblem) : IOException(problem.name)

/** [path] uses '/' and has no leading or trailing slash. */
data class ArchiveEntry(val path: String, val isDirectory: Boolean, val size: Long)

/** ZIP (java.util.zip) creation and extraction, and RAR extraction (junrar). */
class Archives(private val systems: FileSystems) {

    fun typeOf(file: File): ArchiveType? {
        val head = ByteArray(8)
        val read = file.inputStream().use { it.read(head) }
        if (read >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() &&
            (head[2] == 3.toByte() || head[2] == 5.toByte())
        ) {
            return ArchiveType.ZIP
        }
        if (read >= 7 && String(head, 0, 4, Charsets.ISO_8859_1) == "Rar!") {
            return if (read == 8 && head[6] == 1.toByte() && head[7] == 0.toByte()) ArchiveType.RAR5 else ArchiveType.RAR
        }
        return null
    }

    fun list(file: File): List<ArchiveEntry> {
        val entries = mutableListOf<ArchiveEntry>()
        read(file) { path, isDirectory, size, _ -> entries += ArchiveEntry(path, isDirectory, size) }
        return entries
    }

    /**
     * Extracts everything, or only the folder or file [within], below [target].
     * Entry names can never escape the target; existing files are not overwritten.
     */
    fun extract(
        file: File,
        target: String,
        within: String = "",
        progress: Progress = Progress { _, _ -> },
        maxBytes: Long = Long.MAX_VALUE,
    ): Int {
        val system = systems.of(target)
        val folders = HashMap<String, String>()
        folders[""] = target
        val names = HashMap<String, MutableSet<String>>()
        fun taken(directory: String) =
            names.getOrPut(directory) { system.list(directory).mapTo(HashSet()) { it.name } }

        fun folder(parts: List<String>): String {
            var current = target
            var key = ""
            for (part in parts) {
                key += "/$part"
                current = folders.getOrPut(key) {
                    val existing = system.list(current).firstOrNull { it.name == part }
                    when {
                        existing?.isDirectory == true -> existing.ref
                        else -> {
                            val name = FileOps.unusedName(taken(current), part, isDirectory = true)
                            taken(current) += name
                            system.createDirectory(current, name).ref
                        }
                    }
                }
            }
            return current
        }

        val base = within.trim('/')
        // Extracting "a/b" produces "b" and its contents, not the whole path.
        val strip = base.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        var files = 0
        var written = 0L
        read(file) { path, isDirectory, _, open ->
            if (base.isNotEmpty() && path != base && !path.startsWith("$base/")) return@read
            val parts = path.removePrefix(strip).split('/').map { FileNames.sanitize(it) }
            if (isDirectory) {
                folder(parts)
                return@read
            }
            val directory = folder(parts.dropLast(1))
            val name = FileOps.unusedName(taken(directory), parts.last())
            taken(directory) += name
            val created = system.createFile(directory, name)
            try {
                system.output(created.ref).use { out ->
                    val counted = object : FilterOutputStream(out) {
                        override fun write(b: ByteArray, off: Int, len: Int) {
                            written += len
                            // Guards against archives that expand far beyond the free space.
                            if (written > maxBytes) throw ArchiveException(ArchiveProblem.TOO_BIG)
                            progress.report(written, name)
                            out.write(b, off, len)
                        }

                        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                    }
                    open(counted)
                }
            } catch (error: Throwable) {
                runCatching { system.delete(created.ref) }
                throw error
            }
            files++
        }
        return files
    }

    /** Writes [sources] (files and whole folders) into a new ZIP with UTF-8 names. */
    fun createZip(
        sources: List<String>,
        targetDirectory: String,
        name: String,
        progress: Progress = Progress { _, _ -> },
    ): Node {
        val target = systems.of(targetDirectory)
        val zipName = FileOps.checkName(if (name.endsWith(".zip", true)) name else "$name.zip")
        val unused = FileOps.unusedName(target.list(targetDirectory).mapTo(HashSet()) { it.name }, zipName)
        val items = sources.map { systems.of(it).node(it) ?: throw IOException("The item no longer exists") }
        val created = target.createFile(targetDirectory, unused)
        try {
            ZipOutputStream(target.output(created.ref).buffered(), Charsets.UTF_8).use { zip ->
                val used = HashSet<String>()
                fun add(node: Node, path: String) {
                    // The archive being written must not be packed into itself.
                    if (node.ref == created.ref) return
                    if (node.isDirectory) {
                        zip.putNextEntry(ZipEntry("$path/").apply { time = node.modified })
                        zip.closeEntry()
                        systems.of(node.ref).list(node.ref).forEach { add(it, "$path/${it.name}") }
                    } else {
                        zip.putNextEntry(ZipEntry(path).apply { time = node.modified })
                        systems.of(node.ref).input(node.ref).use { FileOps.pipe(it, zip, node.name, progress) }
                        zip.closeEntry()
                    }
                }
                items.forEach { item ->
                    val entry = FileOps.unusedName(used, item.name, item.isDirectory)
                    used += entry
                    add(item, entry)
                }
            }
        } catch (error: Throwable) {
            runCatching { target.delete(created.ref) }
            throw error
        }
        return target.node(created.ref) ?: created
    }

    private fun interface Visitor {
        fun visit(path: String, isDirectory: Boolean, size: Long, open: (OutputStream) -> Unit)
    }

    private fun read(file: File, visitor: Visitor) {
        when (typeOf(file)) {
            ArchiveType.ZIP -> readZip(file, visitor)
            ArchiveType.RAR -> readRar(file, visitor)
            ArchiveType.RAR5 -> throw ArchiveException(ArchiveProblem.RAR5)
            null -> throw ArchiveException(ArchiveProblem.DAMAGED)
        }
    }

    private fun clean(name: String): String? {
        val parts = name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        // ".." would leave the target folder.
        return if (parts.isEmpty() || ".." in parts) null else parts.joinToString("/")
    }

    private fun readZip(file: File, visitor: Visitor) {
        if (isEncryptedZip(file)) throw ArchiveException(ArchiveProblem.PASSWORD)
        // Names are UTF-8 when flagged; old Arabic Windows tools wrote Windows-1256.
        val zip = openZip(file, Charsets.UTF_8) ?: openZip(file, Charset.forName("windows-1256"))
            ?: throw ArchiveException(ArchiveProblem.DAMAGED)
        zip.use {
            try {
                it.entries().asSequence().forEach { entry ->
                    val path = clean(entry.name) ?: return@forEach
                    visitor.visit(path, entry.isDirectory, entry.size.coerceAtLeast(0)) { out ->
                        it.getInputStream(entry).use { input -> input.copyTo(out) }
                    }
                }
            } catch (error: ZipException) {
                throw ArchiveException(ArchiveProblem.DAMAGED)
            }
        }
    }

    /** Returns null if the names cannot be decoded with [charset] or the file is damaged. */
    private fun openZip(file: File, charset: Charset): ZipFile? {
        var zip: ZipFile? = null
        return try {
            zip = ZipFile(file, charset)
            // Some Java versions decode names lazily, so read them all here.
            zip.entries().asSequence().forEach { if ('\uFFFD' in it.name) throw IllegalArgumentException() }
            zip
        } catch (_: ZipException) {
            zip?.close()
            null
        } catch (_: IllegalArgumentException) {
            zip?.close()
            null
        }
    }

    private fun isEncryptedZip(file: File): Boolean = file.inputStream().use { input ->
        val header = ByteArray(8)
        input.read(header) == 8 && header[2] == 3.toByte() && header[6].toInt() and 1 != 0
    }

    private fun readRar(file: File, visitor: Visitor) {
        try {
            Archive(file).use { archive ->
                if (archive.isEncrypted) throw ArchiveException(ArchiveProblem.PASSWORD)
                for (header in archive.fileHeaders) {
                    if (header.isEncrypted) throw ArchiveException(ArchiveProblem.PASSWORD)
                    val path = clean(header.fileName) ?: continue
                    visitor.visit(path, header.isDirectory, header.fullUnpackSize) { out ->
                        archive.extractFile(header, out)
                    }
                }
            }
        } catch (error: RarException) {
            // junrar wraps exceptions thrown by the output stream.
            throw generateSequence<Throwable>(error) { it.cause }.filterIsInstance<ArchiveException>().firstOrNull()
                ?: ArchiveException(ArchiveProblem.DAMAGED)
        }
    }
}
