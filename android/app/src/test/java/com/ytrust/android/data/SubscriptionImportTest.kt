package com.ytrust.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two shapes he actually has: a plain list of 177 channel URLs, and Google Takeout's
 * subscriptions.csv with the same 177 rows. Both files are the real ones, kept as test resources.
 */
class SubscriptionImportTest {

    private fun resource(name: String): String =
        javaClass.classLoader!!.getResourceAsStream(name)!!.bufferedReader().readText()

    @Test
    fun plainUrlListYieldsEveryChannelInOrder() {
        val entries = SubscriptionImport.parse(resource("channel-urls.txt"))

        assertEquals(177, entries.size)
        assertTrue(entries.all { it.channelId != null })
        assertEquals("UCvR0BiYyJ5M7bq7hHOdwVfA", entries.first().channelId)
        assertEquals("UC28lVUkaG6YR20p8uvKlD5Q", entries.last().channelId)
        assertEquals(entries.map { it.channelId }.distinct().size, entries.size)
    }

    @Test
    fun takeoutCsvYieldsTheSameChannelsAndKeepsTheTitles() {
        val entries = SubscriptionImport.parse(resource("subscriptions.csv"))

        assertEquals(177, entries.size)
        assertEquals(
            SubscriptionImport.parse(resource("channel-urls.txt")).map { it.channelId },
            entries.map { it.channelId },
        )
        assertEquals("3alakeifak – علي كيفك", entries.first().title)
        assertEquals("A.J. Hoge", entries[1].title)
        assertTrue(entries.all { !it.title.isNullOrBlank() })
    }

    @Test
    fun aShortListIsNotAnError() {
        val entries = SubscriptionImport.parse(
            """
            https://www.youtube.com/channel/UCvR0BiYyJ5M7bq7hHOdwVfA
            https://www.youtube.com/@MrBeast
            https://www.youtube.com/c/SomeChannel
            """.trimIndent(),
        )

        assertEquals(3, entries.size)
        assertEquals("UCvR0BiYyJ5M7bq7hHOdwVfA", entries[0].channelId)
        assertEquals("@MrBeast", entries[1].handle)
        assertEquals("c/SomeChannel", entries[2].handle)
    }

    @Test
    fun handlesAndIdsAreNotDuplicatedWhenBothAppear() {
        val entries = SubscriptionImport.parse(
            """
            UCvR0BiYyJ5M7bq7hHOdwVfA,http://www.youtube.com/channel/UCvR0BiYyJ5M7bq7hHOdwVfA,3alakeifak
            https://www.youtube.com/channel/UCvR0BiYyJ5M7bq7hHOdwVfA
            """.trimIndent(),
        )

        assertEquals(1, entries.size)
    }

    @Test
    fun aHeaderRowAloneProducesNothing() {
        assertTrue(SubscriptionImport.parse("Channel Id,Channel Url,Channel Title").isEmpty())
        assertTrue(SubscriptionImport.parse("").isEmpty())
    }

    @Test
    fun profileUrlsAreBuiltForHandles() {
        assertEquals(
            "https://www.youtube.com/@MrBeast",
            SubscriptionImport.profileUrl(SubscriptionImport.Entry(null, "@MrBeast")),
        )
        assertEquals(
            "https://www.youtube.com/channel/UCvR0BiYyJ5M7bq7hHOdwVfA",
            SubscriptionImport.profileUrl(SubscriptionImport.Entry("UCvR0BiYyJ5M7bq7hHOdwVfA", null)),
        )
        assertNull(SubscriptionImport.profileUrl(SubscriptionImport.Entry(null, null)))
    }
}
