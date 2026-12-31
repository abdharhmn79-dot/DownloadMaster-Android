package com.downloadmaster.core.background

import android.content.Context
import com.downloadmaster.core.common.DownloadController
import com.downloadmaster.core.common.EngineStore
import com.downloadmaster.core.common.LinkResolver
import com.downloadmaster.core.common.MediaAnalyzer
import com.downloadmaster.core.common.SettingsRepository
import com.downloadmaster.core.common.WebTextFetcher
import com.downloadmaster.core.engine.DirectoryPublisher
import com.downloadmaster.core.engine.DownloadEngine
import com.downloadmaster.core.engine.FilePublisher
import com.downloadmaster.core.engine.NetworkMonitor
import com.downloadmaster.core.engine.TrackMuxer
import com.downloadmaster.core.storage.DownloadStorage
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
object EngineModule {
    @Provides
    @Singleton
    fun networkMonitor(@ApplicationContext context: Context): NetworkMonitor = AndroidNetworkMonitor(context)

    @Provides
    @Singleton
    fun publisher(@ApplicationContext context: Context, storage: DownloadStorage): FilePublisher =
        SafPublisher(context, DirectoryPublisher { storage.directory() })

    @Provides
    fun trackMuxer(): TrackMuxer = AndroidTrackMuxer()

    @Provides
    fun mediaAnalyzer(engine: DownloadEngine): MediaAnalyzer = engine.analyzer

    @Provides
    fun textFetcher(engine: DownloadEngine): WebTextFetcher = engine.textFetcher

    @Provides
    @Singleton
    fun engine(
        store: EngineStore,
        client: OkHttpClient,
        storage: DownloadStorage,
        publisher: FilePublisher,
        network: NetworkMonitor,
        settings: SettingsRepository,
        muxer: TrackMuxer,
        links: LinkResolver,
    ): DownloadEngine = DownloadEngine(
        store = store,
        client = client,
        workDirectory = File(storage.directory(), ".parts"),
        publisher = publisher,
        network = network,
        settings = settings.settings,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        muxer = muxer,
        links = links,
    )

    @Provides
    fun controller(engine: DownloadEngine): DownloadController = engine
}
