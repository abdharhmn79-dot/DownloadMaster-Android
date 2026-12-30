package com.downloadmaster.core.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.webkit.MimeTypeMap
import com.downloadmaster.core.files.FileSystem
import com.downloadmaster.core.files.Node
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import javax.inject.Inject

private val columns = arrayOf(
    Document.COLUMN_DOCUMENT_ID,
    Document.COLUMN_DISPLAY_NAME,
    Document.COLUMN_MIME_TYPE,
    Document.COLUMN_SIZE,
    Document.COLUMN_LAST_MODIFIED,
)

/** Folders the user picked with the Storage Access Framework, on internal storage or an SD card. */
class SafFileSystem @Inject constructor(
    @ApplicationContext private val context: Context,
) : FileSystem {
    private val resolver get() = context.contentResolver

    override fun handles(ref: String) = ref.startsWith("content://")

    private fun query(uri: Uri, tree: Uri): List<Node> {
        val cursor = resolver.query(uri, columns, null, null, null) ?: throw IOException("Cannot open this folder")
        return cursor.use {
            buildList {
                while (it.moveToNext()) {
                    add(
                        Node(
                            ref = DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0)).toString(),
                            name = it.getString(1).orEmpty(),
                            isDirectory = it.getString(2) == Document.MIME_TYPE_DIR,
                            size = it.getLong(3),
                            modified = it.getLong(4),
                        ),
                    )
                }
            }
        }
    }

    override fun node(ref: String): Node? = try {
        val uri = Uri.parse(ref)
        query(uri, uri).firstOrNull()?.copy(ref = ref)
    } catch (_: Exception) {
        // Deleted, or access to the folder was revoked.
        null
    }

    override fun list(ref: String): List<Node> {
        val uri = Uri.parse(ref)
        return try {
            val children =
                DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri))
            query(children, uri)
        } catch (error: SecurityException) {
            throw IOException("Access to this folder was removed")
        }
    }

    private fun create(parent: String, mime: String, name: String): Node {
        val uri = DocumentsContract.createDocument(resolver, Uri.parse(parent), mime, name)
            ?: throw IOException("Cannot create $name")
        return node(uri.toString()) ?: throw IOException("Cannot create $name")
    }

    override fun createDirectory(parent: String, name: String): Node {
        if (list(parent).any { it.name == name }) throw IOException("The name already exists")
        return create(parent, Document.MIME_TYPE_DIR, name)
    }

    override fun createFile(parent: String, name: String): Node {
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        return create(parent, mime ?: "application/octet-stream", name)
    }

    override fun input(ref: String): InputStream =
        resolver.openInputStream(Uri.parse(ref)) ?: throw IOException("Cannot read the file")

    override fun output(ref: String): OutputStream =
        resolver.openOutputStream(Uri.parse(ref), "wt") ?: throw IOException("Cannot write the file")

    override fun rename(ref: String, name: String): Node {
        val renamed = DocumentsContract.renameDocument(resolver, Uri.parse(ref), name)
            ?: throw IOException("Cannot rename")
        return node(renamed.toString()) ?: throw IOException("Cannot rename")
    }

    override fun delete(ref: String) {
        if (!DocumentsContract.deleteDocument(resolver, Uri.parse(ref))) throw IOException("Cannot delete")
    }

    /** The framework needs the source's parent for a native move, so items are copied instead. */
    override fun move(ref: String, targetDirectory: String): Node? = null
}
