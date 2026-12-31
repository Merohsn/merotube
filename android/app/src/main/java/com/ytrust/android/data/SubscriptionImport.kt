package com.ytrust.android.data

/**
 * Reads the channel list out of what YouTube and people actually hand over: a Google Takeout
 * `subscriptions.csv`, a plain list of channel URLs, a list of @handles, or bare channel IDs.
 *
 * Pure and Android-free so the shapes can be tested.
 */
object SubscriptionImport {
    private val channelIdRegex = Regex("UC[0-9A-Za-z_-]{22}")
    private val handleRegex = Regex("@[A-Za-z0-9._-]{2,40}")
    private val pathRegex = Regex("youtube\\.com/(c|user)/([A-Za-z0-9._-]{2,60})", RegexOption.IGNORE_CASE)

    data class Entry(val channelId: String?, val handle: String?, val title: String? = null)

    /**
     * One entry per channel, in the order they appear. Takeout's header row is skipped, and a
     * line that carries both an ID and a handle yields one entry, not two.
     */
    fun parse(text: String): List<Entry> {
        val seen = HashSet<String>()
        val out = mutableListOf<Entry>()
        text.lineSequence().forEach { rawLine ->
            val line = rawLine.trim().trim('"')
            if (line.isEmpty()) return@forEach
            if (line.startsWith("#")) return@forEach
            if (isHeader(line)) return@forEach

            val id = channelIdRegex.find(line)?.value
            val handle = if (id == null) handleRegex.find(line)?.value else null
            val path = if (id == null && handle == null) pathRegex.find(line) else null
            // Takeout's third column is the channel's own title; keep it so a name shows even
            // before the channel page is read.
            val title = if (id != null) line.split(",", limit = 3).getOrNull(2)
                ?.trim()?.trim('"')?.takeIf { it.isNotBlank() } else null

            when {
                id != null -> if (seen.add(id)) out.add(Entry(id, null, title))
                handle != null -> if (seen.add(handle.lowercase())) out.add(Entry(null, handle))
                path != null -> {
                    val kind = path.groupValues[1].lowercase()
                    val name = path.groupValues[2]
                    val key = "$kind/$name".lowercase()
                    if (seen.add(key)) out.add(Entry(null, "$kind/$name"))
                }
            }
        }
        return out
    }

    fun channelId(input: String): String? = channelIdRegex.find(input)?.value

    /** The address to read when only a handle or a custom name is known. */
    fun profileUrl(entry: Entry): String? = when {
        entry.channelId != null -> "https://www.youtube.com/channel/${entry.channelId}"
        entry.handle == null -> null
        entry.handle.startsWith("@") -> "https://www.youtube.com/${entry.handle}"
        entry.handle.contains('/') -> "https://www.youtube.com/${entry.handle}"
        else -> null
    }

    private fun isHeader(line: String): Boolean {
        val lower = line.lowercase()
        return lower.startsWith("channel id") ||
            lower.contains("channel id,") ||
            (lower.contains("channel url") && lower.contains("channel title"))
    }
}
