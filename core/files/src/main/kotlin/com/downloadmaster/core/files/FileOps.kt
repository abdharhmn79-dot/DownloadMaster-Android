package com.downloadmaster.core.files

import com.downloadmaster.core.common.FileCategory
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

enum class SortKey { NAME, SIZE, DATE, TYPE }

/** A top-level item that changed place, so that records pointing at it can follow. */
data class Moved(val from: String, val to: String)

fun interface Progress {
    /** Called often during long work; throwing from it cancels the work. */
    fun report(bytes: Long, name: String)
}

/** File management on any [FileSystem], including between two different ones. */
class FileOps(private val systems: FileSystems) {

    fun list(directory: String, sort: SortKey = SortKey.NAME, ascending: Boolean = true): List<Node> =
        sorted(systems.of(directory).list(directory).filterNot { it.name.startsWith(".") }, sort, ascending)

    fun createFolder(parent: String, name: String): Node =
        systems.of(parent).createDirectory(parent, checkName(name))

    fun rename(ref: String, name: String): Moved =
        Moved(ref, systems.of(ref).rename(ref, checkName(name)).ref)

    fun delete(refs: List<String>, progress: Progress = Progress { _, _ -> }) {
        refs.forEach { ref -> node(ref)?.let { deleteTree(it, progress) } }
    }

    private fun deleteTree(node: Node, progress: Progress) {
        val system = systems.of(node.ref)
        progress.report(0, node.name)
        if (node.isDirectory) system.list(node.ref).forEach { deleteTree(it, progress) }
        system.delete(node.ref)
    }

    /** Never overwrites: a second "a.txt" becomes "a (1).txt". */
    fun copy(refs: List<String>, target: String, progress: Progress = Progress { _, _ -> }): List<Moved> {
        val sources = refs.map { node(it) ?: throw IOException("The item no longer exists") }
        sources.forEach { checkNotInside(it, target) }
        return sources.map { Moved(it.ref, copyTree(it, target, progress).ref) }
    }

    fun move(refs: List<String>, target: String, progress: Progress = Progress { _, _ -> }): List<Moved> {
        val sources = refs.map { node(it) ?: throw IOException("The item no longer exists") }
        sources.forEach { checkNotInside(it, target) }
        val names = systems.of(target).list(target).mapTo(HashSet()) { it.name }
        return sources.mapNotNull { source ->
            val system = systems.of(source.ref)
            // Moving something to the folder it is already in does nothing.
            if (systems.of(target).list(target).any { it.ref == source.ref }) return@mapNotNull null
            val direct = if (system === systems.of(target) && source.name !in names) {
                system.move(source.ref, target)
            } else {
                null
            }
            val result = direct ?: copyTree(source, target, progress).also {
                // The original goes only after the whole copy succeeded.
                deleteTree(source, progress)
            }
            names += result.name
            Moved(source.ref, result.ref)
        }
    }

    private fun copyTree(source: Node, targetDirectory: String, progress: Progress): Node {
        val target = systems.of(targetDirectory)
        val name = unusedName(target.list(targetDirectory).mapTo(HashSet()) { it.name }, source.name, source.isDirectory)
        if (source.isDirectory) {
            val created = target.createDirectory(targetDirectory, name)
            systems.of(source.ref).list(source.ref).forEach { copyTree(it, created.ref, progress) }
            return created
        }
        val created = target.createFile(targetDirectory, name)
        try {
            systems.of(source.ref).input(source.ref).use { input ->
                target.output(created.ref).use { output -> pipe(input, output, source.name, progress) }
            }
        } catch (error: Throwable) {
            // A half-written copy would look like a good file.
            runCatching { target.delete(created.ref) }
            throw error
        }
        return target.node(created.ref) ?: created
    }

    private fun checkNotInside(source: Node, target: String) {
        if (!source.isDirectory) return
        val pending = ArrayDeque(listOf(source.ref))
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            if (current == target) throw IOException("A folder cannot be put inside itself")
            systems.of(current).list(current).filter { it.isDirectory }.forEach { pending.add(it.ref) }
        }
    }

    fun node(ref: String): Node? = systems.of(ref).node(ref)

    /** All files under [roots] whose name contains [query], ignoring case and Arabic marks. */
    fun search(roots: List<String>, query: String, limit: Int = 500, checkActive: () -> Unit = {}): List<Node> {
        val wanted = normalize(query)
        if (wanted.isEmpty()) return emptyList()
        val found = mutableListOf<Node>()
        walk(roots, checkActive) { node ->
            if (wanted in normalize(node.name)) found += node
            found.size < limit
        }
        return found
    }

    /**
     * Files of one category, newest first: everything under [roots] plus [extra] files,
     * such as finished downloads saved elsewhere. Missing files are left out.
     */
    fun byCategory(
        roots: List<String>,
        extra: List<String> = emptyList(),
        checkActive: () -> Unit = {},
    ): Map<FileCategory, List<Node>> {
        val files = LinkedHashMap<String, Node>()
        extra.forEach { ref ->
            runCatching { node(ref) }.getOrNull()?.takeIf { !it.isDirectory }?.let { files[it.ref] = it }
        }
        walk(roots, checkActive) { node ->
            if (!node.isDirectory) files[node.ref] = node
            files.size < 5_000
        }
        return files.values.sortedByDescending { it.modified }.groupBy { FileCategory.of(it.name) }
    }

    private fun walk(roots: List<String>, checkActive: () -> Unit, visit: (Node) -> Boolean) {
        val pending = ArrayDeque(roots)
        while (pending.isNotEmpty()) {
            checkActive()
            val directory = pending.removeFirst()
            val children = runCatching { systems.of(directory).list(directory) }.getOrDefault(emptyList())
            for (child in children) {
                if (child.name.startsWith(".")) continue
                if (child.isDirectory) pending.add(child.ref)
                if (!visit(child)) return
            }
        }
    }

    companion object {
        fun sorted(nodes: List<Node>, key: SortKey, ascending: Boolean = true): List<Node> {
            val byName = Comparator<Node> { a, b -> naturalCompare(a.name, b.name) }
            val comparator = when (key) {
                SortKey.NAME -> byName
                SortKey.SIZE -> compareBy<Node> { it.size }.then(byName)
                SortKey.DATE -> compareBy<Node> { it.modified }.then(byName)
                SortKey.TYPE -> compareBy<Node> { it.name.substringAfterLast('.', "").lowercase() }.then(byName)
            }
            val ordered = if (ascending) comparator else comparator.reversed()
            return nodes.sortedWith(compareByDescending<Node> { it.isDirectory }.then(ordered))
        }

        /** "file2" comes before "file10". */
        private fun naturalCompare(a: String, b: String): Int {
            var i = 0
            var j = 0
            while (i < a.length && j < b.length) {
                if (a[i].isDigit() && b[j].isDigit()) {
                    val startA = i
                    val startB = j
                    while (i < a.length && a[i].isDigit()) i++
                    while (j < b.length && b[j].isDigit()) j++
                    val left = a.substring(startA, i).trimStart('0')
                    val right = b.substring(startB, j).trimStart('0')
                    val result = if (left.length != right.length) left.length - right.length else left.compareTo(right)
                    if (result != 0) return result
                } else {
                    val result = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                    if (result != 0) return result
                    i++
                    j++
                }
            }
            return (a.length - i) - (b.length - j)
        }

        private val marks = Regex("[\\u064B-\\u065F\\u0670\\u0640]")

        /** Makes "أحمَد" findable as "احمد". */
        fun normalize(text: String): String = text.trim().lowercase()
            .replace(marks, "")
            .replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا')
            .replace('ة', 'ه').replace('ى', 'ي')

        fun checkName(name: String): String {
            val trimmed = name.trim()
            if (trimmed.isEmpty() || trimmed == "." || trimmed == ".." ||
                trimmed.any { it == '/' || it == '\\' || it == '\u0000' } || trimmed.toByteArray().size > 240
            ) {
                throw IOException("This name is not allowed")
            }
            return trimmed
        }

        fun unusedName(taken: Set<String>, name: String, isDirectory: Boolean = false): String {
            if (name !in taken) return name
            val dot = name.lastIndexOf('.').takeIf { it > 0 && !isDirectory } ?: name.length
            var number = 1
            while (true) {
                val candidate = "${name.substring(0, dot)} (${number++})${name.substring(dot)}"
                if (candidate !in taken) return candidate
            }
        }

        fun pipe(input: InputStream, output: OutputStream, name: String, progress: Progress) {
            val buffer = ByteArray(128 * 1024)
            var total = 0L
            while (true) {
                progress.report(total, name)
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                total += read
            }
        }
    }
}
