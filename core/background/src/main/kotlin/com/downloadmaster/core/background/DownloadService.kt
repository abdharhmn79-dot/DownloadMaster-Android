package com.downloadmaster.core.background

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.text.format.Formatter
import com.downloadmaster.core.common.Download
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.LiveStats
import com.downloadmaster.core.engine.DownloadEngine
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch

private const val CHANNEL_PROGRESS = "progress"
private const val CHANNEL_RESULTS = "results"
private const val ONGOING_ID = 1
private const val RESULT_ID_BASE = 1000
private const val ACTION_PAUSE_ALL = "com.downloadmaster.action.PAUSE_ALL"
private const val WAKE_LOCK_LIMIT_MILLIS = 6L * 60 * 60 * 1000

/** Keeps the process alive, and the user informed, while downloads run. */
@AndroidEntryPoint
class DownloadService : Service() {
    @Inject
    lateinit var engine: DownloadEngine

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null
    private var lastStartId = 0
    private lateinit var notifications: NotificationManager
    private lateinit var wakeLock: PowerManager.WakeLock

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, getString(R.string.channel_progress), NotificationManager.IMPORTANCE_LOW),
        )
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_RESULTS, getString(R.string.channel_results), NotificationManager.IMPORTANCE_DEFAULT),
        )
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DownloadMaster:download")
        wakeLock.setReferenceCounted(false)
        engine.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val initial = builder().setContentTitle(getString(R.string.notification_preparing)).build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(ONGOING_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(ONGOING_ID, initial)
        }
        wakeLock.acquire(WAKE_LOCK_LIMIT_MILLIS)
        if (intent?.action == ACTION_PAUSE_ALL) scope.launch { engine.pauseAll() }
        if (watcher == null) watcher = scope.launch { watch() }
        return START_NOT_STICKY
    }

    private suspend fun watch() {
        var previous = emptyMap<Long, DownloadStatus>()
        combine(engine.downloads, engine.live) { list, live -> list to live }
            .conflate()
            .collect { (list, live) ->
                announce(previous, list)
                previous = list.associate { it.id to it.status }
                val running = list.filter { it.status.isRunnable }
                if (running.isEmpty()) {
                    finish()
                } else {
                    notifications.notify(ONGOING_ID, progressNotification(running, live))
                    delay(1_000)
                }
            }
    }

    private fun announce(previous: Map<Long, DownloadStatus>, list: List<Download>) {
        list.forEach { download ->
            val before = previous[download.id] ?: return@forEach
            if (before == download.status) return@forEach
            val title = when (download.status) {
                DownloadStatus.COMPLETED -> R.string.notification_completed
                DownloadStatus.FAILED -> R.string.notification_failed
                else -> return@forEach
            }
            val notification = Notification.Builder(this, CHANNEL_RESULTS)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(getString(title))
                .setContentText(download.fileName)
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build()
            notifications.notify(RESULT_ID_BASE + download.id.toInt(), notification)
        }
    }

    private fun progressNotification(running: List<Download>, live: Map<Long, LiveStats>): Notification {
        // Files are measured in bytes and streams in segments, so average their fractions.
        val fractions = running.mapNotNull { download ->
            val stats = live[download.id]
            val total = download.totalBytes
            when {
                stats != null && stats.partsTotal > 0 -> stats.partsDone.toFloat() / stats.partsTotal
                download.partsTotal > 0 -> download.partsDone.toFloat() / download.partsTotal
                total != null && total > 0 -> (stats?.downloadedBytes ?: download.downloadedBytes).toFloat() / total
                else -> null
            }
        }
        val percent = if (fractions.isEmpty()) 0 else (fractions.average() * 100).toInt().coerceIn(0, 100)
        val speed = Formatter.formatShortFileSize(this, live.values.sumOf { it.bytesPerSecond })
        val pause = PendingIntent.getService(
            this,
            1,
            Intent(this, DownloadService::class.java).setAction(ACTION_PAUSE_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return builder()
            .setContentTitle(getString(R.string.notification_active, running.size))
            .setContentText(getString(R.string.notification_speed, speed))
            .setProgress(100, percent, fractions.isEmpty())
            .addAction(
                Notification.Action.Builder(null, getString(R.string.notification_pause_all), pause).build(),
            )
            .build()
    }

    private fun builder(): Notification.Builder = Notification.Builder(this, CHANNEL_PROGRESS)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentIntent(openApp())
        .setOngoing(true)
        .setOnlyAlertOnce(true)

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        packageManager.getLaunchIntentForPackage(packageName) ?: Intent(),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun finish() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(lastStartId)
    }

    /** Android 15 limits how long a data-sync service may run in the background. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        // Downloads stay queued; the resume job and the next app launch continue them.
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    companion object {
        /** Call only while the app is in the foreground. */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, DownloadService::class.java))
            } catch (_: IllegalStateException) {
                // The system refused a background start; the resume job covers this case.
            }
        }
    }
}
