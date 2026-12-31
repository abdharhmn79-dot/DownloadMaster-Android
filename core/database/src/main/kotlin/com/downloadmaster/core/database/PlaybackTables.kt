package com.downloadmaster.core.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.downloadmaster.core.common.PlaybackPosition
import com.downloadmaster.core.common.PlaybackRepository
import com.downloadmaster.core.common.SecretStore
import com.downloadmaster.core.security.SecretCipher
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

@Entity(tableName = "playback_positions")
data class PlaybackEntity(
    @PrimaryKey val uri: String,
    val title: String,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAt: Long,
)

@Dao
interface PlaybackDao {
    @Query("SELECT * FROM playback_positions ORDER BY updatedAt DESC LIMIT 50")
    fun recent(): Flow<List<PlaybackEntity>>

    @Query("SELECT * FROM playback_positions WHERE uri = :uri")
    suspend fun find(uri: String): PlaybackEntity?

    @Upsert
    suspend fun put(entry: PlaybackEntity)

    @Query("DELETE FROM playback_positions WHERE uri = :uri")
    suspend fun delete(uri: String)
}

private fun PlaybackEntity.toModel() = PlaybackPosition(uri, title, positionMs, durationMs, updatedAt)

class RoomPlaybackRepository @Inject constructor(
    private val database: AppDatabase,
) : PlaybackRepository {
    override val recent: Flow<List<PlaybackPosition>> =
        database.playback().recent().map { rows -> rows.map { it.toModel() } }

    override suspend fun position(uri: String) = database.playback().find(uri)?.toModel()

    override suspend fun save(position: PlaybackPosition) = database.playback().put(
        PlaybackEntity(
            position.uri, position.title, position.positionMs, position.durationMs, System.currentTimeMillis(),
        ),
    )

    override suspend fun forget(uri: String) = database.playback().delete(uri)
}

/** Secrets are encrypted with the Keystore key before they reach the database. */
class RoomSecretStore @Inject constructor(
    private val database: AppDatabase,
    private val cipher: SecretCipher,
) : SecretStore {
    private fun row(key: String) = "secret.$key"

    override suspend fun get(key: String): String? =
        database.settings().value(row(key))?.let(cipher::decrypt)?.ifEmpty { null }

    override suspend fun put(key: String, value: String?) {
        if (value == null) {
            database.settings().delete(row(key))
        } else {
            database.settings().put(SettingEntity(row(key), cipher.encrypt(value)))
        }
    }
}
