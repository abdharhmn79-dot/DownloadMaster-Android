package com.downloadmaster.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.downloadmaster.core.background.BackgroundDownloads
import com.downloadmaster.core.database.SecretsMigration
import com.downloadmaster.feature.scheduler.MaintenanceScheduler
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@HiltAndroidApp
class DownloadMasterApp : Application(), Configuration.Provider {
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var backgroundDownloads: BackgroundDownloads

    @Inject
    lateinit var secretsMigration: SecretsMigration

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        MaintenanceScheduler.schedule(this)
        backgroundDownloads.start()
        CoroutineScope(Dispatchers.IO).launch { secretsMigration.run() }
    }
}
