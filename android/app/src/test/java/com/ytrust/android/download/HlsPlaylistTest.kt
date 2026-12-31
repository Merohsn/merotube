package com.ytrust.android.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The playlists YouTube hands this client, and how their segments are found. */
class HlsPlaylistTest {

    @Test
    fun masterPlaylistPicksTheHighestBandwidthVariantAndResolvesIt() {
        val master = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1200000,RESOLUTION=640x360,CODECS="avc1.4d401e,mp4a.40.2"
            360/variant.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=4200000,RESOLUTION=1280x720,CODECS="avc1.640020,mp4a.40.2"
            720/variant.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=426x240
            240/variant.m3u8
        """.trimIndent()

        assertTrue(HlsPlaylist.isMaster(master))
        assertEquals(
            "https://example.com/hls/720/variant.m3u8",
            HlsPlaylist.pickVariant(master, "https://example.com/hls/master.m3u8"),
        )
    }

    @Test
    fun mediaPlaylistListsTheInitSegmentThenEverySegmentInOrder() {
        val media = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-TARGETDURATION:6
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:6.0,
            seg0.m4s
            #EXTINF:6.0,
            seg1.m4s
            #EXT-X-ENDLIST
        """.trimIndent()

        val plan = HlsPlaylist.parseMedia(media, "https://example.com/hls/720/variant.m3u8")

        assertEquals("https://example.com/hls/720/init.mp4", plan.initSegment)
        assertEquals(
            listOf(
                "https://example.com/hls/720/seg0.m4s",
                "https://example.com/hls/720/seg1.m4s",
            ),
            plan.segments,
        )
    }

    @Test
    fun absoluteSegmentUrlsAreKeptAndPlaylistsWithoutAnInitSegmentWork() {
        val media = """
            #EXTM3U
            #EXTINF:4.0,
            https://cdn.example.net/a/one.ts
            #EXTINF:4.0,
            /root/two.ts
        """.trimIndent()

        val plan = HlsPlaylist.parseMedia(media, "https://example.com/hls/variant.m3u8")

        assertNull(plan.initSegment)
        assertEquals(
            listOf("https://cdn.example.net/a/one.ts", "https://example.com/root/two.ts"),
            plan.segments,
        )
    }

    @Test
    fun aMasterWithoutVariantsYieldsNothing() {
        assertNull(HlsPlaylist.pickVariant("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n", "https://e.com/a.m3u8"))
    }
}
