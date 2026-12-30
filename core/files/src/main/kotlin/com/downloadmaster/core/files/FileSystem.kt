package com.downloadmaster.core.files

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** [ref] is an absolute path or a content URI; only the owning [FileSystem] interprets it. */
data class Node(
    val ref: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val modified: Long,
)

interface FileSystem {
    fun handles(ref: String): Boolean
    fun node(ref: String): Node?
    fun list(ref: String): List<Node>

    /** Fails if [name] already exists. */
    fun createDirectory(parent: String, name: String): Node
    fun createFile(parent: String, name: String): Node
    fun input(ref: String): InputStream
    fun output(ref: String): OutputStream
    fun rename(ref: String, name: String): Node

    /** Deletes a file, or a folder that is already empty. */
    fun delete(ref: String)

    /** Moves without copying, or returns null when this file system cannot. */
    fun move(ref: String, targetDirectory: String): Node?
}

class FileSystems(private val systems: List<FileSystem>) {
    fun of(ref: String): FileSystem =
        systems.firstOrNull { it.handles(ref) } ?: throw IOException("Unsupported location")
}

class LocalFileSystem : FileSystem {
    override fun handles(ref: String) = ref.startsWith("/")

    private fun File.toNode() = Node(absolutePath, name, isDirectory, if (isDirectory) 0 else length(), lastModified())

    override fun node(ref: String): Node? = File(ref).takeIf { it.exists() }?.toNode()

    override fun list(ref: String): List<Node> =
        (File(ref).listFiles() ?: throw IOException("Cannot open this folder")).map { it.toNode() }

    override fun createDirectory(parent: String, name: String): Node {
        val directory = File(parent, name)
        if (!directory.mkdir()) throw IOException("Cannot create the folder")
        return directory.toNode()
    }

    override fun createFile(parent: String, name: String): Node {
        val file = File(parent, name)
        if (!file.createNewFile()) throw IOException("The file already exists")
        return file.toNode()
    }

    override fun input(ref: String): InputStream = File(ref).inputStream()

    override fun output(ref: String): OutputStream = File(ref).outputStream()

    override fun rename(ref: String, name: String): Node {
        val source = File(ref)
        val target = File(source.parentFile, name)
        // renameTo would silently replace an existing file.
        val sameEntry = target.name.equals(source.name, ignoreCase = true)
        if ((target.exists() && !sameEntry) || !source.renameTo(target)) throw IOException("Cannot rename")
        return target.toNode()
    }

    override fun delete(ref: String) {
        val file = File(ref)
        if (file.exists() && !file.delete()) throw IOException("Cannot delete ${file.name}")
    }

    override fun move(ref: String, targetDirectory: String): Node? {
        val source = File(ref)
        val target = File(targetDirectory, source.name)
        if (target.exists()) return null
        // Fails across volumes; the caller then copies.
        return if (source.renameTo(target)) target.toNode() else null
    }
}
