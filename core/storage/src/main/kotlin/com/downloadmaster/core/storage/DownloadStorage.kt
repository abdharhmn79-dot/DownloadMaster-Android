package com.downloadmaster.core.storage

import android.content.Context
import android.os.Environment
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class StorageUsage(val totalBytes: Long, val freeBytes: Long) {
    val usedFraction: Float
        get() = if (totalBytes > 0) 1f - freeBytes.toFloat() / totalBytes else 0f
}

/** App-specific download folder: needs no storage permission on any supported version. */
class DownloadStorage @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private fun directory(): File =
        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, "downloads").apply { mkdirs() }

    suspend fun files(): List<File> = withContext(Dispatchers.IO) {
        directory().listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
    }

    suspend fun delete(file: File): Boolean = withContext(Dispatchers.IO) {
        file.canonicalFile.parentFile == directory().canonicalFile && file.delete()
    }

    suspend fun usage(): StorageUsage = withContext(Dispatchers.IO) {
        val stats = StatFs(directory().path)
        StorageUsage(stats.totalBytes, stats.availableBytes)
    }
}
