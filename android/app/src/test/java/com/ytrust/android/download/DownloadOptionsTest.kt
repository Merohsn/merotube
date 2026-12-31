package com.ytrust.android.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two shapes YouTube returns.
 *
 * A normal upload (the BBC News video he tried) comes back with every video stream silent and the
 * sound in a separate track, so the sheet has to offer each height joined with that track. Some
 * videos also return streams that already carry sound; those must be offered as they are.
 */
class DownloadOptionsTest {

    private fun video(
        url: String,
        mime: String = "video/mp4",
        height: Int,
        hasAudio: Boolean = false,
        bitrate: Long = 1_000_000L,
        contentLength: Long = 10_000_000L,
    ) = VideoFormatLite(
        url = url,
        mime = mime,
        height = height,
        fps = 30,
        bitrate = bitrate,
        contentLength = contentLength,
        hasAudio = hasAudio,
        qualityLabel = "${height}p",
    )

    private val audioTrack = AudioTrackLite("Default", "https://x/audio.m4a", 1_000_000L, true)

    @Test
    fun adaptiveOnlyVideoOffersEveryMp4HeightWithSoundJoinedOn() {
        val formats = listOf(
            video("https://x/1080.mp4", height = 1080),
            video("https://x/720.webm", mime = "video/webm", height = 720),
            video("https://x/720-low.mp4", height = 720, bitrate = 1_000_000L, contentLength = 8_000_000L),
            video("https://x/720-high.mp4", height = 720, bitrate = 2_000_000L, contentLength = 12_000_000L),
            video("https://x/360.mp4", height = 360),
        )

        val rows = DownloadOptions.videoOptions(formats, listOf(audioTrack), audioTrack.url)

        assertEquals(listOf("1080p", "720p", "360p"), rows.map { it.label })
        assertTrue(rows.all { it.needsMux })
        assertTrue(rows.all { it.audioUrl == audioTrack.url })
        assertTrue(rows.all { it.ext == "mp4" })
        assertEquals(11_000_000L, rows.first().sizeBytes)
        assertEquals("the higher-bitrate 720p stream is the one offered", 12_000_000L, rows[1].videoBytes)
    }

    @Test
    fun streamThatAlreadyCarriesSoundIsOfferedAsItIs() {
        val formats = listOf(
            video("https://x/1080.mp4", height = 1080),
            video("https://x/720.mp4", height = 720, hasAudio = true, contentLength = 20_000_000L),
        )

        val rows = DownloadOptions.videoOptions(formats, listOf(audioTrack), audioTrack.url)

        assertEquals(listOf("1080p", "720p"), rows.map { it.label })
        assertTrue("1080p is joined with the audio track", rows[0].needsMux)
        assertFalse("720p already has sound", rows[1].needsMux)
        assertNull(rows[1].audioUrl)
        assertEquals(20_000_000L, rows[1].sizeBytes)
    }

    @Test
    fun aSilentStreamIsNotOfferedWhenThereIsNoAudioToJoinItWith() {
        val formats = listOf(video("https://x/1080.mp4", height = 1080))

        val rows = DownloadOptions.videoOptions(formats, emptyList(), null)

        assertTrue(rows.isEmpty())
    }

    @Test
    fun playlistStreamsAreOfferedAndMarkedSoTheyAreSavedSegmentBySegment() {
        val formats = listOf(
            video("https://x/1080.m3u8", height = 1080),
            video("https://x/720.mpd", height = 720),
            video("https://x/480.mp4", height = 480),
        )

        val rows = DownloadOptions.videoOptions(formats, listOf(audioTrack), audioTrack.url)

        assertEquals(listOf("1080p", "480p"), rows.map { it.label })
        assertTrue("the m3u8 row is saved as a playlist", rows[0].isHls)
        assertFalse("the plain mp4 row is a direct download", rows[1].isHls)
        assertFalse(rows[0].audioIsHls)
    }

    @Test
    fun aVideoThatWasOnlyLandedOnHasNoStreamsYetSoTheSheetMustResolveThem() {
        val noStreams = DownloadOptions.hasUsableStreams(emptyList(), emptyList(), null)
        val audioOnly = DownloadOptions.hasUsableStreams(emptyList(), listOf(audioTrack), audioTrack.url)
        val silentVideoWithoutAudio = DownloadOptions.hasUsableStreams(
            listOf(video("https://x/1080.mp4", height = 1080)),
            emptyList(),
            null,
        )
        val playable = DownloadOptions.hasUsableStreams(
            listOf(video("https://x/1080.mp4", height = 1080)),
            listOf(audioTrack),
            audioTrack.url,
        )

        assertFalse("nothing resolved yet", noStreams)
        assertFalse("a silent picture with nothing to join is not downloadable", silentVideoWithoutAudio)
        assertTrue("audio alone is enough", audioOnly)
        assertTrue("picture plus audio is enough", playable)
    }

    @Test
    fun everyAudioTrackIsListedOnce() {
        val tracks = listOf(
            audioTrack,
            AudioTrackLite("English", "https://x/en.m4a", 900_000L, false),
            AudioTrackLite("Duplicate", "https://x/en.m4a", 900_000L, false),
        )

        val rows = DownloadOptions.audioOptions(tracks, audioTrack.url)

        assertEquals(listOf("Default", "English"), rows.map { it.label })
        assertTrue(rows.all { it.audioOnly })
        assertEquals("m4a", rows.first().ext)
    }

    @Test
    fun audioFallsBackToTheResolvedTrackWhenNoTracksAreListed() {
        val rows = DownloadOptions.audioOptions(emptyList(), "https://x/only.m4a")

        assertEquals(1, rows.size)
        assertEquals("https://x/only.m4a", rows.first().url)
    }
}
