package com.downloadmaster.feature.scheduler

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.downloadmaster.core.common.BlockListUpdater
import com.downloadmaster.core.common.DownloadRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

private const val RETENTION_DAYS = 30L

/** Daily housekeeping: drops old error log entries and refreshes an old ad block list. */
@HiltWorker
class MaintenanceWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val repository: DownloadRepository,
    private val blockList: BlockListUpdater,
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        repository.pruneErrorsBefore(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(RETENTION_DAYS))
        blockList.updateIfStale()
        return Result.success()
    }
}

object MaintenanceScheduler {
    fun schedule(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "maintenance",
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<MaintenanceWorker>(1, TimeUnit.DAYS).build(),
        )
    }
}
