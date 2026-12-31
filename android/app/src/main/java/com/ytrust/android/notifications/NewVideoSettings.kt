package com.ytrust.android.notifications

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** A video found but not yet shown, kept so a busy run never loses one. */
data class PendingVideo(
    val id: String,
    val title: String,
    val channelName: String,
    val channelId: String,
    val thumbnailUrl: String?,
)

/**
 * What the new-video check remembers between runs: whether it is on, how often, where each channel
 * was left, what was already shown, and what is still waiting to be shown.
 *
 * All of it lives on the phone, next to the imported channel list.
 */
class NewVideoSettings(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("merotube_new_videos", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        }

    var intervalMinutes: Int
        get() = prefs.getInt(KEY_INTERVAL, DEFAULT_INTERVAL).coerceIn(MIN_INTERVAL, MAX_INTERVAL)
        set(value) {
            prefs.edit().putInt(KEY_INTERVAL, value.coerceIn(MIN_INTERVAL, MAX_INTERVAL)).apply()
        }

    /** Skip a check while the phone is on mobile data. */
    var wifiOnly: Boolean
        get() = prefs.getBoolean(KEY_WIFI_ONLY, false)
        set(value) {
            prefs.edit().putBoolean(KEY_WIFI_ONLY, value).apply()
        }

    /** Hold the check back while Do Not Disturb is on. */
    var pauseInDnd: Boolean
        get() = prefs.getBoolean(KEY_PAUSE_DND, true)
        set(value) {
            prefs.edit().putBoolean(KEY_PAUSE_DND, value).apply()
        }

    /** Where the rotating sweep stopped, so a run checks a window rather than all of them. */
    var cursor: Int
        get() = prefs.getInt(KEY_CURSOR, 0)
        set(value) {
            prefs.edit().putInt(KEY_CURSOR, value).apply()
        }

    fun lastSeenId(channelId: String): String? =
        lastSeen().optString(channelId, "").takeIf { it.isNotBlank() }

    fun setLastSeenId(channelId: String, videoId: String) {
        val map = lastSeen().put(channelId, videoId)
        prefs.edit().putString(KEY_LAST_SEEN, map.toString()).apply()
    }

    fun notifiedIds(): MutableSet<String> {
        val raw = prefs.getString(KEY_NOTIFIED, null) ?: return HashSet()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNullTo(HashSet()) { array.optString(it).takeIf(String::isNotBlank) }
        }.getOrDefault(HashSet())
    }

    fun markNotified(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val current = notifiedIds()
        ids.forEach { current.add(it) }
        // Only the recent past matters: a video older than this has long left every channel's
        // first page, so it can never be offered twice anyway.
        val trimmed = current.toList().takeLast(MAX_REMEMBERED)
        prefs.edit().putString(KEY_NOTIFIED, JSONArray(trimmed).toString()).apply()
    }

    fun pending(): MutableList<PendingVideo> {
        val raw = prefs.getString(KEY_PENDING, null) ?: return mutableListOf()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNullTo(mutableListOf()) { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNullTo null
                val id = item.optString("id")
                if (id.isBlank()) return@mapNotNullTo null
                PendingVideo(
                    id = id,
                    title = item.optString("title"),
                    channelName = item.optString("channel"),
                    channelId = item.optString("channelId"),
                    thumbnailUrl = item.optString("thumb").takeIf { it.isNotBlank() },
                )
            }
        }.getOrDefault(mutableListOf())
    }

    fun savePending(videos: List<PendingVideo>) {
        val array = JSONArray()
        videos.takeLast(MAX_PENDING).forEach { video ->
            array.put(
                JSONObject().apply {
                    put("id", video.id)
                    put("title", video.title)
                    put("channel", video.channelName)
                    put("channelId", video.channelId)
                    put("thumb", video.thumbnailUrl ?: "")
                },
            )
        }
        prefs.edit().putString(KEY_PENDING, array.toString()).apply()
    }

    private fun lastSeen(): JSONObject {
        val raw = prefs.getString(KEY_LAST_SEEN, null) ?: return JSONObject()
        return runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
    }

    companion object {
        /** WorkManager will not run a periodic check faster than every 15 minutes. */
        const val MIN_INTERVAL = 15
        const val MAX_INTERVAL = 1440
        const val DEFAULT_INTERVAL = 30

        val INTERVALS = listOf(15, 30, 60, 180, 360, 720, 1440)

        private const val KEY_ENABLED = "enabled"
        private const val KEY_INTERVAL = "interval_minutes"
        private const val KEY_CURSOR = "cursor"
        private const val KEY_WIFI_ONLY = "wifi_only"
        private const val KEY_PAUSE_DND = "pause_in_dnd"
        private const val KEY_LAST_SEEN = "last_seen"
        private const val KEY_NOTIFIED = "notified"
        private const val KEY_PENDING = "pending"
        private const val MAX_REMEMBERED = 500
        private const val MAX_PENDING = 120

        fun label(minutes: Int): String = when {
            minutes < 60 -> "$minutes min"
            minutes == 60 -> "1 hour"
            minutes % 1440 == 0 -> "${minutes / 1440} day"
            else -> "${minutes / 60} hours"
        }
    }
}
