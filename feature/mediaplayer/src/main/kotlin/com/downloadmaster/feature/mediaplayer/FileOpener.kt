package com.downloadmaster.feature.mediaplayer

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File

/** Hands a downloaded file to an installed viewer or player. A Media3 player comes later. */
object FileOpener {
    /** [location] is a file path or a document URI from a folder the user chose. */
    fun open(context: Context, location: String): Boolean {
        if (!location.startsWith("content://")) return open(context, File(location))
        val uri = Uri.parse(location)
        return view(context, uri, context.contentResolver.getType(uri) ?: "*/*")
    }

    fun open(context: Context, file: File): Boolean {
        if (!file.exists()) return false
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
        return view(context, uri, type)
    }

    private fun view(context: Context, uri: Uri, type: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}
