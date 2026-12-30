package com.downloadmaster.feature.filemanager

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject

enum class SignatureState {
    /** The APK's signature was read; no app with this package is installed. */
    VERIFIED_NEW,
    VERIFIED_MATCHES_INSTALLED,
    /** An update would be refused: a different key signed it. */
    DIFFERS_FROM_INSTALLED,
    NOT_VERIFIED,
}

data class ApkDetails(
    val label: String,
    val packageName: String,
    val versionName: String?,
    val versionCode: Long,
    val icon: Bitmap?,
    /** SHA-256 of each signing certificate. */
    val certificates: List<String>,
    val signature: SignatureState,
    val installedVersion: String?,
)

private const val ICON_PIXELS = 144

class ApkInspector @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    @Suppress("DEPRECATION")
    private val flags: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Some versions leave signingInfo empty for files, so the old field is asked for too.
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }

    /** Null if Android cannot parse the file as an APK. */
    fun inspect(file: File): ApkDetails? {
        val manager = context.packageManager
        val info = manager.getPackageArchiveInfo(file.path, flags) ?: return null
        val application = info.applicationInfo ?: return null
        // Needed so that the label and icon are read from this file.
        application.sourceDir = file.path
        application.publicSourceDir = file.path
        val certificates = certificates(info)
        val installed = try {
            manager.getPackageInfo(info.packageName, flags)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        val signature = when {
            certificates.isEmpty() -> SignatureState.NOT_VERIFIED
            installed == null -> SignatureState.VERIFIED_NEW
            certificates(installed).any { it in certificates } -> SignatureState.VERIFIED_MATCHES_INSTALLED
            else -> SignatureState.DIFFERS_FROM_INSTALLED
        }
        return ApkDetails(
            label = application.loadLabel(manager).toString(),
            packageName = info.packageName,
            versionName = info.versionName,
            versionCode = versionCode(info),
            icon = runCatching { bitmap(application.loadIcon(manager)) }.getOrNull(),
            certificates = certificates,
            signature = signature,
            installedVersion = installed?.versionName,
        )
    }

    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun certificates(info: PackageInfo): List<String> {
        val modern = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            null
        }
        val signatures = modern?.takeIf { it.isNotEmpty() } ?: info.signatures ?: return emptyList()
        return signatures.map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                .joinToString(":") { "%02X".format(java.util.Locale.ROOT, it) }
        }
    }

    private fun bitmap(drawable: Drawable): Bitmap {
        val bitmap = Bitmap.createBitmap(ICON_PIXELS, ICON_PIXELS, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, ICON_PIXELS, ICON_PIXELS)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }
}
