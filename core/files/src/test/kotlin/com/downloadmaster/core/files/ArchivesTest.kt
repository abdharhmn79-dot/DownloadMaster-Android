package com.downloadmaster.core.files

import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchivesTest {
    @get:Rule val folder = TemporaryFolder()
    private val systems = FileSystems(listOf(LocalFileSystem()))
    private val archives = Archives(systems)
    private lateinit var source: File
    private lateinit var out: File

    @Before fun setUp() {
        source = folder.newFolder("source")
        out = folder.newFolder("out")
    }

    private fun file(name: String, text: String = name) =
        File(source, name).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun zip(vararg entries: Pair<String, String>, charset: Charset = Charsets.UTF_8): File {
        val file = folder.newFile()
        ZipOutputStream(file.outputStream(), charset).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }

    private fun files(root: File) = root.walk().filter { it.isFile }.map { it.relativeTo(root).path }.sorted().toList()

    private fun problemOf(block: () -> Unit) = assertThrows(ArchiveException::class.java) { block() }.problem

    @Test fun createsListsAndExtractsArabicFolders() {
        file("مجلد/صور/صورة ١.jpg", "image")
        file("مجلد/ملاحظات.txt", "نص")
        file("single.bin", "b")
        File(source, "مجلد/فارغ").mkdir()
        val made = archives.createZip(listOf("${source.path}/مجلد", "${source.path}/single.bin"), source.path, "أرشيف")
        assertEquals("أرشيف.zip", made.name)
        val zip = File(made.ref)
        val names = archives.list(zip).map { it.path }
        assertEquals(
            setOf("single.bin", "مجلد", "مجلد/صور", "مجلد/صور/صورة ١.jpg", "مجلد/ملاحظات.txt", "مجلد/فارغ"),
            names.toSet(),
        )
        assertEquals(3, archives.extract(zip, out.path))
        assertEquals("نص", File(out, "مجلد/ملاحظات.txt").readText())
        assertEquals(true, File(out, "مجلد/فارغ").isDirectory)
    }

    @Test fun extractsOneFolderAndNeverOverwrites() {
        val zip = zip("a/b/one.txt" to "1", "a/b/c/two.txt" to "2", "a/other.txt" to "3")
        File(out, "b").mkdir()
        File(out, "b/one.txt").writeText("mine")
        assertEquals(2, archives.extract(zip, out.path, within = "a/b"))
        assertEquals("mine", File(out, "b/one.txt").readText())
        assertEquals(listOf("b/c/two.txt", "b/one (1).txt", "b/one.txt"), files(out))
    }

    @Test fun entriesCannotEscapeTheTarget() {
        val zip = zip("../evil.txt" to "x", "/abs.txt" to "y", "ok/../../up.txt" to "z", "a\\..\\..\\win.txt" to "w")
        archives.extract(zip, out.path)
        assertEquals(listOf("abs.txt"), files(out))
        assertFalse(File(out.parentFile, "evil.txt").exists() || File(out.parentFile, "up.txt").exists())
    }

    @Test fun readsOldArabicWindowsNames() {
        val zip = zip("تقرير/ملف.txt" to "1", charset = Charset.forName("windows-1256"))
        assertEquals(listOf("تقرير/ملف.txt"), archives.list(zip).map { it.path })
    }

    @Test fun stopsAtTheSizeLimitAndRemovesThePartialFile() {
        val zip = zip("big.txt" to "x".repeat(100_000))
        assertEquals(ArchiveProblem.TOO_BIG, problemOf { archives.extract(zip, out.path, maxBytes = 1_000) })
        assertEquals(emptyList<String>(), files(out))
    }

    @Test fun reportsUnsupportedAndDamagedArchives() {
        val rar5 = folder.newFile().apply { writeBytes("Rar!".toByteArray() + byteArrayOf(0x1A, 7, 1, 0)) }
        assertEquals(ArchiveProblem.RAR5, problemOf { archives.list(rar5) })
        val junk = folder.newFile().apply { writeText("not an archive") }
        assertEquals(ArchiveProblem.DAMAGED, problemOf { archives.list(junk) })
        val brokenRar = folder.newFile().apply { writeBytes("Rar!".toByteArray() + byteArrayOf(0x1A, 7, 0, 9, 9)) }
        assertThrows(IOException::class.java) { archives.extract(brokenRar, out.path) }
    }

    @Test fun passwordZipIsReported() {
        file("secret.txt")
        val target = File(folder.root, "locked.zip")
        val made = runCatching {
            ProcessBuilder("zip", "-q", "-P", "pw", target.path, "secret.txt").directory(source).start().waitFor()
        }
        assumeTrue("needs the zip command", made.getOrNull() == 0)
        assertEquals(ArchiveProblem.PASSWORD, problemOf { archives.list(target) })
    }
}
