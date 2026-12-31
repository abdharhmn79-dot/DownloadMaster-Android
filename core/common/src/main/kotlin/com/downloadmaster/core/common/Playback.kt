package com.downloadmaster.core.common

import kotlinx.coroutines.flow.Flow

data class PlaybackPosition(
    val uri: String,
    val title: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long = 0,
)

interface PlaybackRepository {
    /** Most recently played first. */
    val recent: Flow<List<PlaybackPosition>>
    suspend fun position(uri: String): PlaybackPosition?
    suspend fun save(position: PlaybackPosition)
    suspend fun forget(uri: String)
}

/** Small secrets such as refresh tokens; implementations encrypt them at rest. */
interface SecretStore {
    suspend fun get(key: String): String?
    suspend fun put(key: String, value: String?)
}

/** A fresh, authorized address for a download whose link or token expires. */
data class ResolvedLink(val url: String, val headers: Map<String, String> = emptyMap())

interface LinkResolver {
    suspend fun resolve(source: String): ResolvedLink
}
