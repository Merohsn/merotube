package com.ytrust.android.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ytrust.android.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Keeps downloads running while the app is in the background and shows their progress in the
 * notification shade, using the same single-colour M silhouette as the player notification.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(DownloadRepository.tasks.value),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            },
        )
        scope.launch {
            DownloadRepository.tasks.collectLatest { tasks ->
                val active = tasks.filter { it.status == DownloadStatus.RUNNING }
                if (active.isEmpty()) {
                    ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    runCatching {
                        NotificationManagerCompat.from(this@DownloadService)
                            .notify(NOTIFICATION_ID, buildNotification(tasks))
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            intent.getStringExtra(EXTRA_ID)?.let { DownloadRepository.cancel(it) }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun buildNotification(tasks: List<DownloadTask>): android.app.Notification {
        val active = tasks.filter { it.status == DownloadStatus.RUNNING }
        val current = active.firstOrNull()
        val title = when {
            current == null -> "MeroTube downloads"
            active.size > 1 -> "Downloading ${active.size} files"
            else -> current.title
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.media3_notification_small_icon)
            .setContentTitle(title)
            .setOngoing(active.isNotEmpty())
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (current != null) {
            val percent = if (current.totalBytes > 0L) {
                (current.bytes * 100L / current.totalBytes).toInt().coerceIn(0, 100)
            } else {
                0
            }
            val parts = mutableListOf<String>()
            if (current.totalBytes > 0L) {
                parts.add("$percent% of ${DownloadRepository.formatBytes(current.totalBytes)}")
            } else {
                parts.add(DownloadRepository.formatBytes(current.bytes))
            }
            DownloadRepository.formatSpeed(current.speedBytesPerSec)
                .takeIf { it.isNotEmpty() }
                ?.let { parts.add(it) }
            builder.setContentText(parts.joinToString(" · "))
            if (current.totalBytes > 0L) {
                builder.setProgress(100, percent, false)
            } else {
                builder.setProgress(0, 0, true)
            }
            val cancelIntent = Intent(this, DownloadService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_ID, current.id)
            }
            val cancelPending = PendingIntent.getService(
                this,
                1,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, "Cancel", cancelPending)
        }
        return builder.build()
    }

    companion object {
        private const val CHANNEL_ID = "merotube_downloads"
        private const val NOTIFICATION_ID = 4211
        private const val ACTION_CANCEL = "com.ytrust.android.download.CANCEL"
        private const val EXTRA_ID = "download_id"

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Downloads",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Progress of MeroTube downloads"
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }

        fun start(context: Context) {
            val intent = Intent(context, DownloadService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
