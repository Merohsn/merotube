package com.ytrust.android.notifications

/** One upload as the channel's own feed lists it. */
data class FeedVideo(
    val id: String,
    val title: String,
    val published: String,
)

/**
 * Reads `youtube.com/feeds/videos.xml?channel_id=...`, the small Atom document YouTube publishes
 * for every channel. No token, no JSON, a few kilobytes: the cheapest way to ask "anything new?".
 */
object NewVideoFeed {

    fun url(channelId: String): String =
        "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"

    private val entryRegex = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val idRegex = Regex("<yt:videoId>\\s*([A-Za-z0-9_-]{6,20})\\s*</yt:videoId>")
    private val titleRegex = Regex("<title>\\s*(.*?)\\s*</title>", RegexOption.DOT_MATCHES_ALL)
    private val publishedRegex = Regex("<published>\\s*(.*?)\\s*</published>")

    /** Newest first, as the feed writes them. Unreadable entries are skipped, not guessed at. */
    fun parse(xml: String): List<FeedVideo> =
        entryRegex.findAll(xml).mapNotNull { match ->
            val body = match.groupValues[1]
            val id = idRegex.find(body)?.groupValues?.get(1) ?: return@mapNotNull null
            FeedVideo(
                id = id,
                title = titleRegex.find(body)?.groupValues?.get(1)?.let(::unescape).orEmpty(),
                published = publishedRegex.find(body)?.groupValues?.get(1).orEmpty(),
            )
        }.distinctBy { it.id }.toList()

    private fun unescape(raw: String): String = raw
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&#39;", "'")
        .replace("&amp;", "&")
}
