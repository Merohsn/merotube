package com.ytrust.android.download

/**
 * Parsing for the HLS playlists YouTube hands this client for many videos.
 *
 * Kept pure (no Android, no network) so the rules can be tested: a master playlist lists
 * variants, a media playlist lists an optional init segment plus the segments to join.
 */
data class HlsPlan(
    val initSegment: String?,
    val segments: List<String>,
)

object HlsPlaylist {
    fun isMaster(text: String): Boolean =
        text.lineSequence().any { it.trimStart().startsWith("#EXT-X-STREAM-INF") }

    /** Highest bandwidth variant of a master playlist, resolved against the playlist URL. */
    fun pickVariant(text: String, playlistUrl: String): String? {
        val base = baseOf(playlistUrl)
        val lines = text.lines().map { it.trim() }
        var best: Pair<Long, String>? = null
        lines.forEachIndexed { index, line ->
            if (!line.startsWith("#EXT-X-STREAM-INF")) return@forEachIndexed
            val bandwidth = attribute(line, "BANDWIDTH")?.toLongOrNull() ?: 0L
            val uri = lines.drop(index + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
                ?: return@forEachIndexed
            if (best == null || bandwidth > best!!.first) best = bandwidth to resolve(base, uri)
        }
        return best?.second
    }

    fun parseMedia(text: String, playlistUrl: String): HlsPlan {
        val base = baseOf(playlistUrl)
        var init: String? = null
        val segments = mutableListOf<String>()
        text.lines().map { it.trim() }.forEach { line ->
            when {
                line.startsWith("#EXT-X-MAP") ->
                    attribute(line, "URI")?.let { init = resolve(base, it) }
                line.isEmpty() || line.startsWith("#") -> Unit
                else -> segments.add(resolve(base, line))
            }
        }
        return HlsPlan(init, segments)
    }

    private fun attribute(line: String, key: String): String? {
        val start = line.indexOf("$key=\"")
        if (start >= 0) {
            val from = start + key.length + 2
            val end = line.indexOf('"', from)
            if (end > from) return line.substring(from, end)
        }
        val plain = Regex("(?:^|[:,])$key=([^,\\s\"]+)").find(line)
        return plain?.groupValues?.getOrNull(1)
    }

    private fun baseOf(url: String): String =
        if (url.contains('/')) url.substring(0, url.lastIndexOf('/') + 1) else url

    private fun resolve(base: String, uri: String): String = when {
        uri.startsWith("http://") || uri.startsWith("https://") -> uri
        uri.startsWith("/") -> {
            val scheme = base.substringBefore("://")
            val host = base.substringAfter("://").substringBefore('/')
            "$scheme://$host$uri"
        }
        else -> base + uri
    }
}
