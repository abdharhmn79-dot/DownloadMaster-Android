package com.downloadmaster.core.cloud

import java.io.IOException

enum class CloudService { DRIVE, DROPBOX }

data class CloudItem(
    val id: String,
    val name: String,
    val isFolder: Boolean,
    val size: Long? = null,
    val mimeType: String? = null,
    /** For Google Docs files, the format they are exported to. */
    val exportType: String? = null,
)

data class CloudPage(val items: List<CloudItem>, val nextCursor: String?)

enum class CloudProblem { AUTH, NETWORK, REFUSED }

class CloudException(val problem: CloudProblem, message: String) : IOException(message)

/** What a cloud download stores instead of a link that would expire. */
data class CloudSource(val service: CloudService, val id: String, val exportType: String? = null) {
    fun encode() = listOf(service.name, id, exportType.orEmpty()).joinToString("\n")

    companion object {
        fun decode(value: String): CloudSource? {
            val fields = value.split('\n')
            val service = CloudService.entries.firstOrNull { it.name == fields[0] } ?: return null
            val id = fields.getOrNull(1)?.ifEmpty { null } ?: return null
            return CloudSource(service, id, fields.getOrNull(2)?.ifEmpty { null })
        }
    }
}
