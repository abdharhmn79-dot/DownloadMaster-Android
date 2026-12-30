package com.downloadmaster.core.files

import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** An APKS, XAPK or APKM file: a ZIP holding a base APK and its splits. */
data class Bundle(
    val label: String?,
    val packageName: String?,
    val versionName: String?,
    val versionCode: Long?,
    /** Entry names of the APKs inside. */
    val apks: List<String>,
    val iconEntry: String?,
    /** XAPK game data that the app cannot put in place. */
    val hasExpansionFiles: Boolean,
)

data class DeviceProfile(
    /** Preferred first, as in Build.SUPPORTED_ABIS. */
    val abis: List<String>,
    val densityDpi: Int,
    val languages: List<String>,
)

object Bundles {
    val extensions = setOf("apks", "xapk", "apkm")

    private val abis = setOf("arm64_v8a", "armeabi_v7a", "armeabi", "x86", "x86_64", "mips", "mips64")
    private val densities = mapOf(
        "ldpi" to 120, "mdpi" to 160, "tvdpi" to 213, "hdpi" to 240,
        "xhdpi" to 320, "xxhdpi" to 480, "xxxhdpi" to 640,
    )
    private val language = Regex("[a-z]{2,3}(-r[A-Z]{2})?")

    fun read(file: File): Bundle = try {
        ZipFile(file).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            fun json(name: String): Map<*, *>? = zip.getEntry(name)?.let { entry ->
                // Manifests are small; a huge one is not a manifest.
                if (entry.size > 1024 * 1024) return null
                runCatching { Json.parse(zip.getInputStream(entry).use { it.readBytes() }.decodeToString()) }
                    .getOrNull() as? Map<*, *>
            }
            val xapk = json("manifest.json")
            val apkm = json("info.json")
            val sai = json("meta.sai_v2.json") ?: json("meta.sai_v1.json")
            var apks = names.filter { it.endsWith(".apk", ignoreCase = true) }
            // bundletool keeps split APKs in splits/ and full alternatives in standalones/.
            if (apks.any { it.startsWith("splits/") }) apks = apks.filter { it.startsWith("splits/") }
            if (apks.isEmpty()) {
                if (apkm == null && names.any { it.endsWith(".enc", true) }) {
                    throw IOException("This package is encrypted and cannot be opened")
                }
                throw IOException("No APK inside this package")
            }
            fun text(map: Map<*, *>?, vararg keys: String): String? =
                keys.firstNotNullOfOrNull { map?.get(it)?.toString()?.takeIf(String::isNotBlank) }
            Bundle(
                label = text(xapk, "name") ?: text(apkm, "app_name", "apk_title") ?: text(sai, "label"),
                packageName = text(xapk, "package_name") ?: text(apkm, "pname") ?: text(sai, "package"),
                versionName = text(xapk, "version_name") ?: text(apkm, "release_version")
                    ?: text(sai, "version_name"),
                versionCode = (text(xapk, "version_code") ?: text(apkm, "versioncode") ?: text(sai, "version_code"))
                    ?.toLongOrNull(),
                apks = apks,
                iconEntry = names.firstOrNull { it == "icon.png" || it == "icon.webp" },
                hasExpansionFiles = names.any { it.endsWith(".obb", ignoreCase = true) },
            )
        }
    } catch (error: ZipException) {
        throw IOException("This package file is damaged")
    }

    /** "splits/base-arm64_v8a.apk" and "split_config.arm64_v8a.apk" both give "arm64_v8a". */
    private fun qualifier(entry: String): String? {
        val name = entry.substringAfterLast('/').removeSuffix(".apk")
        return when {
            name.startsWith("split_config.") -> name.removePrefix("split_config.")
            name.startsWith("config.") -> name.removePrefix("config.")
            name.startsWith("base-") && entry.startsWith("splits/") -> name.removePrefix("base-")
            else -> null
        }?.takeUnless { it == "master" }
    }

    /** The APKs this device needs: everything general, one ABI, one density, and its languages. */
    fun select(apks: List<String>, device: DeviceProfile): List<String> {
        val byQualifier = apks.associateWith { qualifier(it) }
        fun kind(value: String?) = when {
            value == null -> null
            value in abis -> "abi"
            value in densities -> "density"
            language.matches(value) -> "language"
            else -> null
        }
        val general = apks.filter { kind(byQualifier[it]) == null }

        val nativeSplits = apks.filter { kind(byQualifier[it]) == "abi" }
        val abi = if (nativeSplits.isEmpty()) {
            emptyList()
        } else {
            val wanted = device.abis.map { it.replace('-', '_') }
            val best = wanted.firstOrNull { abi -> nativeSplits.any { byQualifier[it] == abi } }
                ?: throw IOException("This package has no code for this device's processor")
            nativeSplits.filter { byQualifier[it] == best }
        }

        val screens = apks.filter { kind(byQualifier[it]) == "density" }
        val density = screens.map { densities.getValue(byQualifier.getValue(it)!!) }.sorted().let { offered ->
            offered.firstOrNull { it >= device.densityDpi } ?: offered.lastOrNull()
        }

        val languageSplits = apks.filter { kind(byQualifier[it]) == "language" }
        fun speaks(codes: List<String>) = languageSplits.filter { split ->
            byQualifier.getValue(split)!!.substringBefore('-') in codes
        }
        val languages = speaks(device.languages).ifEmpty { speaks(listOf("en")) }

        return general + abi + screens.filter { densities[byQualifier[it]] == density } + languages
    }
}
