package com.downloadmaster.core.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

enum class RootKind { DOWNLOADS, SD_CARD, PICKED }

data class StorageRoot(val ref: String, val kind: RootKind, val name: String)

private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

class StorageRoots @Inject constructor(
    @ApplicationContext private val context: Context,
    private val downloads: DownloadStorage,
    private val saf: SafFileSystem,
) {
    /** The app's own folders need no permission; anything else is granted by the user. */
    fun list(): List<StorageRoot> {
        val own = StorageRoot(downloads.directory().absolutePath, RootKind.DOWNLOADS, "")
        val cards = context.getExternalFilesDirs(null).drop(1).filterNotNull()
            .map { StorageRoot(it.absolutePath, RootKind.SD_CARD, "") }
        val picked = context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
            .mapNotNull { permission ->
                val root = DocumentsContract.buildDocumentUriUsingTree(
                    permission.uri,
                    DocumentsContract.getTreeDocumentId(permission.uri),
                ).toString()
                saf.node(root)?.let { StorageRoot(root, RootKind.PICKED, it.name) }
            }
        return listOf(own) + cards + picked
    }

    fun add(tree: Uri) {
        context.contentResolver.takePersistableUriPermission(tree, ACCESS)
    }

    fun remove(root: String) {
        context.contentResolver.persistedUriPermissions
            .firstOrNull { root.startsWith(it.uri.toString()) }
            ?.let { runCatching { context.contentResolver.releasePersistableUriPermission(it.uri, ACCESS) } }
    }
}
