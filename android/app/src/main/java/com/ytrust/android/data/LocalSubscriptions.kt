package com.ytrust.android.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class LocalChannel(
    val id: String,
    val title: String,
    val avatarUrl: String?,
    val handle: String = "",
)

/**
 * The channels he imported, kept on this phone so the Subscriptions tab works without a Google
 * account. Signed-in subscriptions are separate and are shown alongside these, never instead.
 */
object LocalSubscriptions {
    private const val PREFS = "merotube_local_subscriptions"
    private const val KEY = "channels"

    fun load(context: Context): List<LocalChannel> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val id = item.optString("id")
                if (id.isBlank()) return@mapNotNull null
                LocalChannel(
                    id = id,
                    title = item.optString("title").ifBlank { id },
                    avatarUrl = item.optString("avatar").takeIf { it.isNotBlank() },
                    handle = item.optString("handle"),
                )
            }
        }.getOrDefault(emptyList())
    }

    fun save(context: Context, channels: List<LocalChannel>) {
        val array = JSONArray()
        channels.forEach { channel ->
            array.put(
                JSONObject().apply {
                    put("id", channel.id)
                    put("title", channel.title)
                    put("avatar", channel.avatarUrl ?: "")
                    put("handle", channel.handle)
                },
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, array.toString())
            .apply()
    }

    /** Adds what is new, keeps the existing order, and reports how many were actually new. */
    fun add(context: Context, incoming: List<LocalChannel>): Pair<List<LocalChannel>, Int> {
        val current = load(context).toMutableList()
        val known = current.mapTo(HashSet()) { it.id }
        var added = 0
        incoming.forEach { channel ->
            if (channel.id.isNotBlank() && known.add(channel.id)) {
                current.add(channel)
                added++
            }
        }
        save(context, current)
        return current to added
    }

    fun remove(context: Context, channelId: String): List<LocalChannel> {
        val next = load(context).filterNot { it.id == channelId }
        save(context, next)
        return next
    }
}
