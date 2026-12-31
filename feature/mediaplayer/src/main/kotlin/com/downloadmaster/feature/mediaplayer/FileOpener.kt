package com.downloadmaster.feature.mediaplayer

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File

/** Opens a file in the built-in player or an installed app. */
object FileOpener {
    /** [location] is a file path or a document URI from a folder the user chose. */
    fun open(context: Context, location: String): Boolean {
        if (!location.startsWith("content://")) {
            val file = File(location)
            // Video and audio play inside the app; other files go to an installed app.
            if (file.exists() && PlayerLogic.isPlayable(file.name)) return play(context, location)
            return open(context, file)
        }
        val uri = Uri.parse(location)
        val type = context.contentResolver.getType(uri) ?: "*/*"
        if (type.startsWith("video/") || type.startsWith("audio/")) return play(context, location)
        return view(context, uri, type)
    }

    private fun play(context: Context, location: String): Boolean {
        context.startActivity(PlayerActivity.intent(context, location))
        return true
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
