package com.downloadmaster.core.cloud

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

private const val FOLDER = "application/vnd.google-apps.folder"
private const val SHORTCUT = "application/vnd.google-apps.shortcut"
private const val OFFICE = "application/vnd.openxmlformats-officedocument."

/** Google Drive API v3: listing folders and building download requests. */
class DriveClient(
    private val http: OkHttpClient,
    private val base: String = "https://www.googleapis.com/drive/v3",
) {
    /** Google's own document types have no file content; they are exported to these. */
    private val exports = mapOf(
        "application/vnd.google-apps.document" to (OFFICE + "wordprocessingml.document" to "docx"),
        "application/vnd.google-apps.spreadsheet" to (OFFICE + "spreadsheetml.sheet" to "xlsx"),
        "application/vnd.google-apps.presentation" to (OFFICE + "presentationml.presentation" to "pptx"),
    )

    suspend fun list(token: String, folderId: String = "root", cursor: String? = null): CloudPage {
        val escaped = folderId.replace("\\", "\\\\").replace("'", "\\'")
        val url = "$base/files".toHttpUrl().newBuilder()
            .addQueryParameter("q", "'$escaped' in parents and trashed = false")
            .addQueryParameter("fields", "nextPageToken,files(id,name,mimeType,size,shortcutDetails)")
            .addQueryParameter("orderBy", "folder,name_natural")
            .addQueryParameter("pageSize", "100")
            .addQueryParameter("supportsAllDrives", "true")
            .addQueryParameter("includeItemsFromAllDrives", "true")
            .apply { if (cursor != null) addQueryParameter("pageToken", cursor) }
            .build()
        val answer = http.json(Request.Builder().url(url).header("Authorization", "Bearer $token").build())
        return CloudPage(answer.objects("files").mapNotNull(::item), answer.string("nextPageToken"))
    }

    private fun item(file: Map<*, *>): CloudItem? {
        var id = file.string("id") ?: return null
        var mime = file.string("mimeType").orEmpty()
        var name = file.string("name").orEmpty()
        if (mime == SHORTCUT) {
            val target = file["shortcutDetails"] as? Map<*, *> ?: return null
            id = target.string("targetId") ?: return null
            mime = target.string("targetMimeType").orEmpty()
        }
        if (mime == FOLDER) return CloudItem(id, name, isFolder = true)
        val export = exports[mime]
        if (export != null) {
            if (!name.endsWith(".${export.second}", ignoreCase = true)) name += ".${export.second}"
            return CloudItem(id, name, false, mimeType = export.first, exportType = export.first)
        }
        // Forms, sites and similar have nothing that can be downloaded.
        if (mime.startsWith("application/vnd.google-apps.")) return null
        return CloudItem(id, name, false, file.string("size")?.toLongOrNull(), mime)
    }

    /** The request needs the Authorization header; large files support HTTP ranges. */
    fun downloadUrl(id: String, exportType: String?): String {
        val url = "$base/files".toHttpUrl().newBuilder().addPathSegment(id)
        if (exportType != null) {
            url.addPathSegment("export").addQueryParameter("mimeType", exportType)
        } else {
            url.addQueryParameter("alt", "media").addQueryParameter("supportsAllDrives", "true")
        }
        return url.build().toString()
    }
}
