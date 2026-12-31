package com.ytrust.android.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NewVideoFeedTest {

    private val feed = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015" xmlns="http://www.w3.org/2005/Atom">
          <title>Some Channel</title>
          <entry>
            <id>yt:video:aaa111</id>
            <yt:videoId>aaa111</yt:videoId>
            <title>Newest upload</title>
            <published>2026-12-31T09:00:00+00:00</published>
          </entry>
          <entry>
            <id>yt:video:bbb222</id>
            <yt:videoId>bbb222</yt:videoId>
            <title>Older one &amp; friends</title>
            <published>2026-12-30T18:30:00+00:00</published>
          </entry>
        </feed>
    """.trimIndent()

    @Test
    fun readsTheEntriesNewestFirst() {
        val videos = NewVideoFeed.parse(feed)
        assertEquals(2, videos.size)
        assertEquals("aaa111", videos[0].id)
        assertEquals("Newest upload", videos[0].title)
        assertEquals("2026-12-31T09:00:00+00:00", videos[0].published)
        assertEquals("bbb222", videos[1].id)
        assertEquals("Older one & friends", videos[1].title)
    }

    @Test
    fun anEmptyOrBrokenFeedYieldsNothing() {
        assertTrue(NewVideoFeed.parse("").isEmpty())
        assertTrue(NewVideoFeed.parse("<feed><title>no entries</title></feed>").isEmpty())
        assertTrue(NewVideoFeed.parse("<entry><title>no id</title></entry>").isEmpty())
    }

    @Test
    fun theFeedUrlIsTheChannelOne() {
        assertEquals(
            "https://www.youtube.com/feeds/videos.xml?channel_id=UCvR0BiYyJ5M7bq7hHOdwVfA",
            NewVideoFeed.url("UCvR0BiYyJ5M7bq7hHOdwVfA"),
        )
    }
}
