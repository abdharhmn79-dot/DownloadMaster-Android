package com.downloadmaster.core.files

import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BundlesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun bundle(vararg entries: Pair<String, String>): File = folder.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            entries.forEach { (name, text) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
    }

    @Test fun readsXapkApkmAndBundletool() {
        val xapk = Bundles.read(
            bundle(
                "manifest.json" to """{"package_name":"a.b","name":"تطبيق","version_name":"1.2","version_code":"12"}""",
                "a.b.apk" to "", "config.arm64_v8a.apk" to "", "icon.png" to "", "Android/obb/a.b/main.obb" to "",
            ),
        )
        assertEquals("تطبيق", xapk.label)
        assertEquals("a.b", xapk.packageName)
        assertEquals(12L, xapk.versionCode)
        assertEquals("icon.png", xapk.iconEntry)
        assertTrue(xapk.hasExpansionFiles)

        val apkm = Bundles.read(
            bundle(
                "info.json" to """{"pname":"c.d","app_name":"App","release_version":"3.0","versioncode":300,"arches":["x86"]}""",
                "base.apk" to "", "split_config.en.apk" to "",
            ),
        )
        assertEquals(listOf("c.d", "App", "3.0", "300"), listOf(apkm.packageName, apkm.label, apkm.versionName, apkm.versionCode.toString()))

        val apks = Bundles.read(bundle("toc.pb" to "", "splits/base-master.apk" to "", "standalones/standalone.apk" to ""))
        assertEquals(listOf("splits/base-master.apk"), apks.apks)
    }

    @Test fun rejectsEncryptedEmptyAndDamagedPackages() {
        assertThrows(IOException::class.java) { Bundles.read(bundle("base.apk.enc" to "")) }
        assertThrows(IOException::class.java) { Bundles.read(bundle("readme.txt" to "")) }
        assertThrows(IOException::class.java) { Bundles.read(folder.newFile().apply { writeText("zzz") }) }
    }

    @Test fun picksOneAbiOneDensityAndTheDeviceLanguages() {
        val apks = listOf(
            "base.apk", "split_feature.apk", "split_config.arm64_v8a.apk", "split_config.armeabi_v7a.apk",
            "split_config.hdpi.apk", "split_config.xhdpi.apk", "split_config.xxhdpi.apk",
            "split_config.ar.apk", "split_config.en.apk", "split_config.fr.apk",
        )
        val phone = DeviceProfile(listOf("arm64-v8a", "armeabi-v7a"), 400, listOf("ar"))
        assertEquals(
            listOf("base.apk", "split_feature.apk", "split_config.arm64_v8a.apk", "split_config.xxhdpi.apk", "split_config.ar.apk"),
            Bundles.select(apks, phone),
        )
        val tablet = DeviceProfile(listOf("armeabi-v7a"), 640, listOf("de"))
        assertEquals(
            listOf("base.apk", "split_feature.apk", "split_config.armeabi_v7a.apk", "split_config.xxhdpi.apk", "split_config.en.apk"),
            Bundles.select(apks, tablet),
        )
        assertThrows(IOException::class.java) { Bundles.select(apks, DeviceProfile(listOf("x86"), 320, listOf("ar"))) }
        assertEquals(
            listOf("splits/base-master.apk", "splits/base-arm64_v8a.apk"),
            Bundles.select(listOf("splits/base-master.apk", "splits/base-arm64_v8a.apk", "splits/base-x86.apk"), phone),
        )
    }

    @Test fun jsonParsesNestedValues() {
        val value = Json.parse("""{"a":[1,2.5,true,null,"\u0645\n"],"b":{"c":-3}}""") as Map<*, *>
        assertEquals(listOf(1L, 2.5, true, null, "م\n"), value["a"])
        assertEquals(-3L, (value["b"] as Map<*, *>)["c"])
        assertThrows(IllegalArgumentException::class.java) { Json.parse("{\"a\":1} x") }
        assertThrows(IllegalArgumentException::class.java) { Json.parse("[".repeat(100)) }
    }
}
