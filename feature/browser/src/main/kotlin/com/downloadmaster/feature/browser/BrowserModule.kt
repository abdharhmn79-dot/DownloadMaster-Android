package com.downloadmaster.feature.browser

import android.content.Context
import com.downloadmaster.core.common.BlockListUpdater
import com.downloadmaster.core.common.BrowserRepository
import com.downloadmaster.core.common.WebTextFetcher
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

@Module
@InstallIn(SingletonComponent::class)
object BrowserModule {
    @Provides
    @Singleton
    fun adBlockManager(
        @ApplicationContext context: Context,
        repository: BrowserRepository,
        fetcher: WebTextFetcher,
    ): AdBlockManager = AdBlockManager(
        File(context.filesDir, "adblock/list.txt"),
        repository,
        fetcher,
        CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    @Provides
    fun blockListUpdater(manager: AdBlockManager): BlockListUpdater = manager
}
