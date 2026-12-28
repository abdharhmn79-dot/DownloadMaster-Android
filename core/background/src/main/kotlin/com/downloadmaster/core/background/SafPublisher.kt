package com.downloadmaster.core.background

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import com.downloadmaster.core.engine.FilePublisher
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Saves into a folder the user picked with the system picker; other targets go to [local]. */
class SafPublisher(
    private val context: Context,
    private val local: FilePublisher,
) : FilePublisher {

    override suspend fun publish(source: File, fileName: String, destination: String?): String {
        if (destination == null || !destination.startsWith("content://")) {
            return local.publish(source, fileName, destination)
        }
        return withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val tree = Uri.parse(destination)
            val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val type = MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(fileName.substringAfterLast('.', "").lowercase())
                ?: "application/octet-stream"
            val target = DocumentsContract.createDocument(resolver, folder, type, fileName)
                ?: throw IOException("The chosen folder refused the file")
            try {
                val output = resolver.openOutputStream(target) ?: throw IOException("Cannot write to the folder")
                output.use { stream -> source.inputStream().use { it.copyTo(stream) } }
            } catch (error: Exception) {
                DocumentsContract.deleteDocument(resolver, target)
                throw error
            }
            source.delete()
            target.toString()
        }
    }

    override suspend fun delete(location: String) {
        if (!location.startsWith("content://")) return local.delete(location)
        withContext(Dispatchers.IO) {
            try {
                DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(location))
            } catch (_: Exception) {
                // Already removed, or access to the folder was revoked.
            }
        }
    }
}
