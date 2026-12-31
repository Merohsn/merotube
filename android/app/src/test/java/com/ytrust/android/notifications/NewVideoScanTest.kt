package com.ytrust.android.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NewVideoScanTest {

    @Test
    fun aLongListIsCheckedInTurnsAndWrapsBack() {
        val (first, next) = NewVideoScan.window(total = 177, cursor = 0, batch = 50)
        assertEquals(50, first.size)
        assertEquals(0, first.first())
        assertEquals(49, first.last())
        assertEquals(50, next)

        val (second, next2) = NewVideoScan.window(total = 177, cursor = next, batch = 50)
        assertEquals(50, second.first())
        assertEquals(99, second.last())
        assertEquals(100, next2)

        // Fourth turn starts at 150, finishes the list and wraps to the top.
        val (fourth, next4) = NewVideoScan.window(total = 177, cursor = 150, batch = 50)
        assertEquals(50, fourth.size)
        assertEquals((150 until 177).toList() + (0 until 23).toList(), fourth)
        assertEquals(23, next4)
    }

    @Test
    fun aShortListIsCheckedWhole() {
        val (all, next) = NewVideoScan.window(total = 3, cursor = 2, batch = 50)
        assertEquals(listOf(0, 1, 2), all)
        assertEquals(0, next)
        assertTrue(NewVideoScan.window(total = 0, cursor = 0, batch = 50).first.isEmpty())
    }

    @Test
    fun onlyVideosAboveTheLastSeenOneAreNew() {
        val ids = listOf("v5", "v4", "v3", "v2", "v1")
        assertEquals(listOf("v5", "v4"), NewVideoScan.newVideoIds(ids, lastSeen = "v3", cap = 10))
        assertEquals(emptyList<String>(), NewVideoScan.newVideoIds(ids, lastSeen = "v5", cap = 10))
        assertEquals(ids, NewVideoScan.newVideoIds(ids, lastSeen = "gone", cap = 10))
    }

    @Test
    fun aChannelNeverSeenAnnouncesNothing() {
        assertEquals(emptyList<String>(),
            NewVideoScan.newVideoIds(listOf("v2", "v1"), lastSeen = null, cap = 10))
    }

    @Test
    fun aBusyChannelIsCapped() {
        val ids = (10 downTo 1).map { "v$it" }
        assertEquals(listOf("v10", "v9", "v8"), NewVideoScan.newVideoIds(ids, lastSeen = "v7", cap = 3))
    }
}
