package com.downloadmaster.core.background

import android.content.Context
import com.downloadmaster.core.engine.DownloadEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Starts the engine with the process and keeps the resume job in step with the queue. */
@Singleton
class BackgroundDownloads @Inject constructor(
    @ApplicationContext private val context: Context,
    private val engine: DownloadEngine,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start() {
        engine.start()
        scope.launch {
            engine.downloads
                .map { list -> list.any { it.status.isPending } }
                .distinctUntilChanged()
                .collect { pending ->
                    if (pending) ResumeJobService.schedule(context) else ResumeJobService.cancel(context)
                }
        }
    }
}
