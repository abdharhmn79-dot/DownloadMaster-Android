package com.downloadmaster.core.files

import com.downloadmaster.core.common.FileCategory
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A second kind of file system (like a picked folder): no native move, separate address space. */
class PrefixFileSystem(private val root: File) : FileSystem {
    private val local = LocalFileSystem()
    private fun path(ref: String) = root.absolutePath + ref.removePrefix("x:")
    private fun Node.outward() = copy(ref = "x:" + ref.removePrefix(root.absolutePath))

    override fun handles(ref: String) = ref.startsWith("x:")
    override fun node(ref: String) = local.node(path(ref))?.outward()
    override fun list(ref: String) = local.list(path(ref)).map { it.outward() }
    override fun createDirectory(parent: String, name: String) = local.createDirectory(path(parent), name).outward()
    override fun createFile(parent: String, name: String) = local.createFile(path(parent), name).outward()
    override fun input(ref: String) = local.input(path(ref))
    override fun output(ref: String) = local.output(path(ref))
    override fun rename(ref: String, name: String) = local.rename(path(ref), name).outward()
    override fun delete(ref: String) = local.delete(path(ref))
    override fun move(ref: String, targetDirectory: String): Node? = null
}

class FileOpsTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var a: File
    private lateinit var b: File
    private lateinit var other: File
    private lateinit var ops: FileOps

    @Before fun setUp() {
        a = folder.newFolder("a")
        b = folder.newFolder("b")
        other = folder.newFolder("other")
        ops = FileOps(FileSystems(listOf(LocalFileSystem(), PrefixFileSystem(other))))
    }

    private fun file(parent: File, name: String, text: String = name) =
        File(parent, name).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test fun listsFoldersFirstInNaturalOrderAndHidesDotFiles() {
        listOf("file10.txt", "file2.txt", ".parts", "b.zip").forEach { file(a, it) }
        File(a, "zz").mkdir()
        assertEquals(listOf("zz", "b.zip", "file2.txt", "file10.txt"), ops.list(a.path).map { it.name })
        assertEquals(listOf("zz", "file10.txt", "file2.txt", "b.zip"), ops.list(a.path, ascending = false).map { it.name })
        file(a, "big.bin", "x".repeat(100))
        assertEquals("big.bin", ops.list(a.path, SortKey.SIZE, ascending = false)[1].name)
    }

    @Test fun copyKeepsBothAndCopiesFolders() {
        file(a, "مجلد/داخلي/ملف عربي.txt", "محتوى")
        file(a, "n.txt", "1")
        file(b, "n.txt", "old")
        val moved = ops.copy(listOf("${a.path}/مجلد", "${a.path}/n.txt"), b.path)
        assertEquals("محتوى", File(b, "مجلد/داخلي/ملف عربي.txt").readText())
        assertEquals("old", File(b, "n.txt").readText())
        assertEquals("1", File(b, "n (1).txt").readText())
        assertEquals("${b.path}/n (1).txt", moved[1].to)
        assertTrue(File(a, "n.txt").exists())
    }

    @Test fun refusesToPutAFolderInsideItself() {
        file(a, "d/e/f.txt")
        assertThrows(IOException::class.java) { ops.copy(listOf("${a.path}/d"), "${a.path}/d/e") }
        assertThrows(IOException::class.java) { ops.move(listOf("${a.path}/d"), "${a.path}/d") }
        assertTrue(File(a, "d/e/f.txt").exists())
    }

    @Test fun movesWithinAndAcrossFileSystems() {
        file(a, "d/1.txt")
        file(a, "2.txt")
        ops.move(listOf("${a.path}/d"), b.path)
        assertTrue(File(b, "d/1.txt").exists() && !File(a, "d").exists())
        ops.move(listOf("${b.path}/d", "${a.path}/2.txt"), "x:")
        assertTrue(File(other, "d/1.txt").exists() && File(other, "2.txt").exists())
        assertFalse(File(b, "d").exists() || File(a, "2.txt").exists())
        // Moving into the folder it is already in changes nothing.
        assertEquals(emptyList<Moved>(), ops.move(listOf("x:/2.txt"), "x:"))
        ops.move(listOf("x:/d"), a.path)
        assertEquals("d/1.txt", File(a, "d/1.txt").readText())
    }

    @Test fun cancelledCopyLeavesTheSourceAndNoPartialFile() {
        file(a, "big.bin", "x".repeat(600_000))
        val stop = Progress { bytes, _ -> if (bytes > 100_000) throw IOException("cancelled") }
        assertThrows(IOException::class.java) { ops.move(listOf("${a.path}/big.bin"), "x:", stop) }
        assertEquals(600_000, File(a, "big.bin").length())
        assertEquals(0, other.list()!!.size)
    }

    @Test fun createRenameAndDelete() {
        val made = ops.createFolder(a.path, " جديد ")
        assertEquals("جديد", made.name)
        assertThrows(IOException::class.java) { ops.createFolder(a.path, "جديد") }
        listOf("", "..", "x/y").forEach { assertThrows(IOException::class.java) { ops.createFolder(a.path, it) } }
        file(a, "one.txt")
        file(a, "two.txt")
        assertThrows(IOException::class.java) { ops.rename("${a.path}/one.txt", "two.txt") }
        assertEquals("two.txt", File(a, "two.txt").readText())
        assertEquals("${a.path}/ONE.txt", ops.rename("${a.path}/one.txt", "ONE.txt").to)
        file(File(made.ref), "deep/x.txt")
        ops.delete(listOf(made.ref, "${a.path}/two.txt"))
        assertEquals(listOf("ONE.txt"), a.list()!!.toList())
    }

    @Test fun searchIgnoresCaseAndArabicMarksAcrossRoots() {
        file(a, "s/أَحْمَد.pdf")
        file(a, "Report.PDF")
        file(other, "مدرسة.txt")
        file(a, ".parts/احمد.tmp")
        assertEquals(listOf("أَحْمَد.pdf"), ops.search(listOf(a.path), "احمد").map { it.name })
        assertEquals(listOf("Report.PDF"), ops.search(listOf(a.path), "report").map { it.name })
        assertEquals(1, ops.search(listOf(a.path, "x:"), "مدرسه").size)
        assertEquals(0, ops.search(listOf(a.path), "  ").size)
    }

    @Test fun groupsByCategory() {
        listOf("v.mkv", "s.mp3", "p.webp", "d.pdf", "z.rar", "app.apkm", "other.bin").forEach { file(a, "sub/$it") }
        val groups = ops.byCategory(listOf(a.path))
        assertEquals(FileCategory.entries.toSet(), groups.keys)
        assertEquals("app.apkm", groups.getValue(FileCategory.APP).single().name)

        // A download saved elsewhere appears too, once; a deleted one does not.
        val elsewhere = file(b, "movie.mp4")
        val extra = listOf(elsewhere.path, "${a.path}/sub/v.mkv", "${b.path}/gone.mp4")
        val videos = ops.byCategory(listOf(a.path), extra).getValue(FileCategory.VIDEO)
        assertEquals(setOf("movie.mp4", "v.mkv"), videos.map { it.name }.toSet())
        assertEquals(2, videos.size)
    }
}
