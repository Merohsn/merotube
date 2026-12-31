package com.ytrust.android.notifications

/**
 * The two decisions the new-video check makes that are worth testing on their own: which slice of
 * the channel list this run looks at, and which videos in a channel's page are new.
 */
object NewVideoScan {

    /**
     * A window of [batch] channel positions starting at [cursor], wrapping around, plus the cursor
     * for the next run. A list shorter than the batch is simply the whole list.
     */
    fun window(total: Int, cursor: Int, batch: Int): Pair<List<Int>, Int> {
        if (total <= 0 || batch <= 0) return emptyList<Int>() to 0
        if (total <= batch) return (0 until total).toList() to 0
        val start = ((cursor % total) + total) % total
        val indices = (0 until batch).map { (start + it) % total }
        return indices to ((start + batch) % total)
    }

    /**
     * The videos at the top of a channel page that he has not been told about yet: everything
     * newer than [lastSeen], capped at [cap]. With no [lastSeen] the channel has never been seen,
     * so nothing is new yet, it is only recorded.
     */
    fun newVideoIds(idsNewestFirst: List<String>, lastSeen: String?, cap: Int): List<String> {
        if (lastSeen == null) return emptyList()
        return idsNewestFirst
            .takeWhile { it != lastSeen }
            .filter { it.isNotBlank() }
            .take(cap)
    }
}
