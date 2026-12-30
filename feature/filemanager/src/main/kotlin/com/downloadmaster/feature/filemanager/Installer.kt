package com.downloadmaster.feature.filemanager

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

/** Installation always goes through Android's own installer, which asks the user to confirm. */
object Installer {
    fun allowed(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** The system screen where the user allows this app to request installations. */
    fun permissionSettings(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))

    fun installApk(context: Context, uri: Uri) {
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Split packages need an install session holding every selected APK. Call off the main thread. */
    fun installSplits(context: Context, bundle: File, entries: List<String>) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                ZipFile(bundle).use { zip ->
                    entries.forEachIndexed { index, name ->
                        val entry = zip.getEntry(name) ?: throw IOException("Missing $name")
                        session.openWrite("part$index.apk", 0, entry.size).use { output ->
                            zip.getInputStream(entry).use { it.copyTo(output) }
                            session.fsync(output)
                        }
                    }
                }
                // The system adds the status to this intent, so it has to be mutable.
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val status = PendingIntent.getBroadcast(
                    context,
                    id,
                    Intent(context, InstallReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or mutable,
                )
                session.commit(status.intentSender)
            }
        } catch (error: Exception) {
            runCatching { installer.abandonSession(id) }
            throw error
        }
    }
}

class InstallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS ->
                Toast.makeText(context, R.string.files_installed, Toast.LENGTH_SHORT).show()
            else -> {
                val reason = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                Toast.makeText(context, context.getString(R.string.files_install_failed, reason), Toast.LENGTH_LONG)
                    .show()
            }
        }
    }
}
