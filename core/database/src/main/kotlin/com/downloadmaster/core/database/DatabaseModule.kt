package com.downloadmaster.core.database

import android.content.Context
import androidx.room.Room
import com.downloadmaster.core.common.BrowserRepository
import com.downloadmaster.core.common.DownloadLocations
import com.downloadmaster.core.common.DownloadRepository
import com.downloadmaster.core.common.PlaybackRepository
import com.downloadmaster.core.common.SecretStore
import com.downloadmaster.core.common.EngineStore
import com.downloadmaster.core.common.SettingsRepository
import com.downloadmaster.core.security.SecretCipher
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "downloadmaster.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
            .build()

    @Provides
    @Singleton
    fun secretCipher(): SecretCipher = SecretCipher { KeystoreKey.get() }

    @Provides
    @Singleton
    fun playback(repository: RoomPlaybackRepository): PlaybackRepository = repository

    @Provides
    @Singleton
    fun secrets(store: RoomSecretStore): SecretStore = store

    @Provides
    @Singleton
    fun browser(repository: RoomBrowserRepository): BrowserRepository = repository

    @Provides
    fun locations(repository: RoomDownloadRepository): DownloadLocations = repository

    @Provides
    @Singleton
    fun downloads(repository: RoomDownloadRepository): DownloadRepository = repository

    @Provides
    @Singleton
    fun engineStore(repository: RoomDownloadRepository): EngineStore = repository

    @Provides
    @Singleton
    fun settings(repository: RoomSettingsRepository): SettingsRepository = repository
}
