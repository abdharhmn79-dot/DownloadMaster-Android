package com.downloadmaster.core.cloud

import com.downloadmaster.core.files.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Dropbox API v2: listing folders and temporary download links. */
class DropboxClient(
    private val http: OkHttpClient,
    private val base: String = "https://api.dropboxapi.com/2",
) {
    private val jsonType = "application/json".toMediaType()

    private suspend fun call(token: String, path: String, body: String) = http.json(
        Request.Builder().url("$base/$path")
            .header("Authorization", "Bearer $token")
            .post(body.toByteArray().toRequestBody(jsonType))
            .build(),
    )

    /** [folder] is "" for the root, otherwise a folder's path. */
    suspend fun list(token: String, folder: String = "", cursor: String? = null): CloudPage {
        val answer = if (cursor == null) {
            call(token, "files/list_folder", """{"path":${Json.quote(folder)},"limit":200}""")
        } else {
            call(token, "files/list_folder/continue", """{"cursor":${Json.quote(cursor)}}""")
        }
        val items = answer.objects("entries").mapNotNull { entry ->
            val name = entry.string("name") ?: return@mapNotNull null
            when (entry.string(".tag")) {
                "folder" -> CloudItem(entry.string("path_lower") ?: return@mapNotNull null, name, true)
                "file" -> CloudItem(
                    entry.string("id") ?: return@mapNotNull null, name, false, entry.string("size")?.toLongOrNull(),
                )
                else -> null
            }
        }
        return CloudPage(items, if (answer["has_more"] == true) answer.string("cursor") else null)
    }

    /** A direct link valid for a few hours that supports resuming. It needs no token. */
    suspend fun temporaryLink(token: String, id: String): String =
        call(token, "files/get_temporary_link", """{"path":${Json.quote(id)}}""").string("link")
            ?: throw CloudException(CloudProblem.REFUSED, "No download link")
}
