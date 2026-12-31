package com.ytrust.android.data

import android.content.Context
import com.ytrust.android.notifications.NewVideoFeed
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import uniffi.yt_core_ffi.AndroidVideoItem

/**
 * The newest uploads from the channels he imported, read from each channel's own feed. Cached, so
 * opening the app shows the list immediately and only a refresh goes back to YouTube.
 */
object MyChannelsFeed {

    data class Entry(
        val id: String,
        val title: String,
        val channelId: String,
        val channelName: String,
        val publishedMs: Long,
    )

    private const val PREFS = "merotube_my_channels_feed"
    private const val KEY_ITEMS = "items"
    private const val KEY_TIME = "fetched_at"
    private const val PER_CHANNEL = 3
    private const val CONCURRENCY = 4

    private val client by lazy {
        AppNetwork.sharedOkHttp.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    fun cached(context: Context): List<Entry> {
        val raw = prefs(context).getString(KEY_ITEMS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id")
                if (id.isBlank()) return@mapNotNull null
                Entry(
                    id = id,
                    title = item.optString("title"),
                    channelId = item.optString("channelId"),
                    channelName = item.optString("channel"),
                    publishedMs = item.optLong("published"),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun cachedAt(context: Context): Long = prefs(context).getLong(KEY_TIME, 0L)

    private fun save(context: Context, entries: List<Entry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("title", entry.title)
                    put("channelId", entry.channelId)
                    put("channel", entry.channelName)
                    put("published", entry.publishedMs)
                },
            )
        }
        prefs(context).edit()
            .putString(KEY_ITEMS, array.toString())
            .putLong(KEY_TIME, System.currentTimeMillis())
            .apply()
    }

    /** Reads every channel's feed, merges, newest first, and caches the result. */
    suspend fun refresh(
        context: Context,
        channels: List<LocalChannel>,
    ): List<Entry> = withContext(Dispatchers.IO) {
        if (channels.isEmpty()) {
            save(context, emptyList())
            return@withContext emptyList()
        }
        val semaphore = Semaphore(CONCURRENCY)
        val perChannel = coroutineScope {
            channels.map { channel ->
                async {
                    semaphore.withPermit {
                        channel to runCatching { readFeed(channel.id) }.getOrDefault(emptyList())
                    }
                }
            }.awaitAll()
        }
        val merged = perChannel.flatMap { (channel, videos) ->
            videos.take(PER_CHANNEL).map { video ->
                Entry(
                    id = video.id,
                    title = video.title,
                    channelId = channel.id,
                    channelName = channel.title,
                    publishedMs = parsePublished(video.published),
                )
            }
        }
            .distinctBy { it.id }
            .sortedByDescending { it.publishedMs }
        save(context, merged)
        merged
    }

    private fun readFeed(channelId: String): List<com.ytrust.android.notifications.FeedVideo> {
        val request = Request.Builder()
            .url(NewVideoFeed.url(channelId))
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
                    "Chrome/124.0.0.0 Mobile Safari/537.36",
            )
            .build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            NewVideoFeed.parse(response.body?.string().orEmpty())
        }
    }

    private fun parsePublished(raw: String): Long {
        if (raw.isBlank()) return 0L
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).parse(raw)?.time ?: 0L
        }.getOrDefault(0L)
    }

    fun toItem(entry: Entry): AndroidVideoItem = AndroidVideoItem(
        id = entry.id,
        title = entry.title,
        channel = entry.channelName,
        channelId = entry.channelId,
        channelAvatarUrl = null,
        viewsText = "",
        publishedText = relativeTime(entry.publishedMs),
        durationText = "",
        thumbnailUrl = "https://i.ytimg.com/vi/${entry.id}/hqdefault.jpg",
        isLive = false,
        isShort = false,
        isUpcoming = false,
        upcomingText = "",
        isMembersOnly = false,
        watchedPercent = null,
        playlistBrowseId = null,
        mixPlaylistId = null,
        playlistSetVideoId = null,
        notInterestedToken = null,
        dontRecommendChannelToken = null,
    )

    private fun relativeTime(publishedMs: Long): String {
        if (publishedMs <= 0L) return ""
        val minutes = (System.currentTimeMillis() - publishedMs) / 60_000L
        return when {
            minutes < 1 -> "now"
            minutes < 60 -> "${minutes}m ago"
            minutes < 60 * 24 -> "${minutes / 60}h ago"
            minutes < 60 * 24 * 7 -> "${minutes / (60 * 24)}d ago"
            minutes < 60 * 24 * 30 -> "${minutes / (60 * 24 * 7)}w ago"
            else -> "${minutes / (60 * 24 * 30)}mo ago"
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
