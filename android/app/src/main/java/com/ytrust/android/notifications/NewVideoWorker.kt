package com.ytrust.android.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ytrust.android.MainActivity
import com.ytrust.android.R
import com.ytrust.android.YtRustApp
import com.ytrust.android.data.AppNetwork
import com.ytrust.android.data.LocalChannel
import com.ytrust.android.data.LocalSubscriptions
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Looks at the imported channels and posts one notification per video he has not been told about.
 *
 * This is the whole of what "push" can be here: no server, no Google account. Android decides
 * when the check actually runs, so a check can arrive late or not at all while the phone is idle.
 */
class NewVideoWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val settings = NewVideoSettings(context)
        if (!settings.enabled) return Result.success()
        if (context !is YtRustApp) return Result.success()
        val channels = LocalSubscriptions.load(context)
        if (channels.isEmpty()) return Result.success()

        if (settings.wifiOnly && isMetered(context)) return Result.success()

        collectNewVideos(settings, channels)

        // Nothing is shown while Do Not Disturb is on or notifications are off. The queue is kept
        // as it is, so those videos arrive on the next run that is allowed to speak.
        if (!mayPost(context, settings)) return Result.success()

        val queue = settings.pending()
        if (queue.isEmpty()) return Result.success()
        val posted = queue.take(MAX_NOTIFY_PER_RUN)
        posted.forEach { video -> post(context, video) }
        settings.markNotified(posted.map { it.id })
        settings.savePending(queue.drop(posted.size))
        return Result.success()
    }

    private suspend fun collectNewVideos(
        settings: NewVideoSettings,
        channels: List<LocalChannel>,
    ) {
        // The feed is a few kilobytes, so every channel is asked on every check.
        val window = channels

        val known = settings.notifiedIds()
        val queue = settings.pending()
        val queued = queue.mapTo(HashSet()) { it.id }
        val semaphore = Semaphore(MAX_CONCURRENT_CHANNELS)
        var touched = false

        val results = coroutineScope {
            window.map { channel ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        delay(60L)
                        channel to runCatching { fetchFeed(channel.id) }.getOrNull()
                    }
                }
            }.awaitAll()
        }

        for ((channel, feed) in results) {
            val items = feed.orEmpty().filter { it.id.isNotBlank() }
            val newest = items.firstOrNull()?.id ?: continue
            val channelName = channel.title
            val lastSeen = settings.lastSeenId(channel.id)
            if (lastSeen == null) {
                // First sight of this channel: remember where it is instead of announcing its
                // back catalogue.
                settings.setLastSeenId(channel.id, newest)
                touched = true
                continue
            }
            val fresh = NewVideoScan.newVideoIds(items.map { it.id }, lastSeen, MAX_PER_CHANNEL)
            for (video in items.filter { it.id in fresh }) {
                if (video.id !in known && queued.add(video.id)) {
                    queue.add(
                        PendingVideo(
                            id = video.id,
                            title = video.title.ifBlank { "New video" },
                            channelName = channelName,
                            channelId = channel.id,
                            thumbnailUrl = "https://i.ytimg.com/vi/${video.id}/hqdefault.jpg",
                        ),
                    )
                    touched = true
                }
            }
            if (newest != lastSeen) {
                settings.setLastSeenId(channel.id, newest)
                touched = true
            }
        }

        if (touched) settings.savePending(queue)
    }

    /** One small request per channel: the channel's own upload feed. */
    private fun fetchFeed(channelId: String): List<FeedVideo> {
        val request = okhttp3.Request.Builder()
            .url(NewVideoFeed.url(channelId))
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                    "Chrome/124.0.0.0 Mobile Safari/537.36",
            )
            .build()
        return feedClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val body = response.body?.string().orEmpty()
            NewVideoFeed.parse(body)
        }
    }

    private fun isMetered(context: Context): Boolean {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun mayPost(context: Context, settings: NewVideoSettings): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        if (!settings.pauseInDnd) return true
        // Reading the filter needs no special access; a priority-only or silent mode counts as
        // Do Not Disturb, and we wait rather than break through it.
        return manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL
    }

    private fun post(context: Context, video: PendingVideo) {
        ensureChannel(context)
        val intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(Uri.parse("https://www.youtube.com/watch?v=${video.id}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val open = PendingIntent.getActivity(
            context,
            video.id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.media3_notification_small_icon)
            .setContentTitle(video.title)
            .setContentText(video.channelName)
            .setSubText(video.channelName)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setGroup(GROUP)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setWhen(System.currentTimeMillis())

        val picture = loadThumbnail(video.thumbnailUrl)
        if (picture != null) {
            builder.setLargeIcon(picture)
            builder.setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(picture)
                    .bigLargeIcon(null as Bitmap?),
            )
        }

        runCatching {
            NotificationManagerCompat.from(context).notify(video.id.hashCode(), builder.build())
        }
    }

    private fun loadThumbnail(url: String?): Bitmap? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                instanceFollowRedirects = true
            }
            connection.inputStream.use { stream -> BitmapFactory.decodeStream(stream) }
                ?.let { bitmap ->
                    val maxWidth = 720
                    if (bitmap.width <= maxWidth) {
                        bitmap
                    } else {
                        val height = (bitmap.height * (maxWidth.toFloat() / bitmap.width)).toInt()
                        Bitmap.createScaledBitmap(bitmap, maxWidth, height, true)
                    }
                }
        }.getOrNull()
    }

    companion object {
        const val CHANNEL_ID = "merotube_new_videos"
        const val GROUP = "merotube_new_videos_group"
        private const val MAX_CONCURRENT_CHANNELS = 4

        private val feedClient by lazy {
            AppNetwork.sharedOkHttp.newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
        }
        private const val MAX_PER_CHANNEL = 3
        private const val MAX_NOTIFY_PER_RUN = 8

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "New videos",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Videos from the channels you imported"
                enableVibration(true)
            }
            manager.createNotificationChannel(channel)
        }
    }
}

/** Arms, re-times or stops the periodic check. */
object NewVideoScheduler {
    private const val WORK_NAME = "merotube_new_video_check"

    fun apply(context: Context) {
        val settings = NewVideoSettings(context)
        val manager = WorkManager.getInstance(context.applicationContext)
        if (!settings.enabled) {
            manager.cancelUniqueWork(WORK_NAME)
            return
        }
        NewVideoWorker.ensureChannel(context.applicationContext)
        val request = PeriodicWorkRequestBuilder<NewVideoWorker>(
            settings.intervalMinutes.toLong(),
            TimeUnit.MINUTES,
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        // UPDATE keeps the next fire time when only the prompt changes, and re-times it when the
        // interval does.
        manager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun checkNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<NewVideoWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()
        WorkManager.getInstance(context.applicationContext).enqueue(request)
    }
}
