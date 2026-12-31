package com.ytrust.android.download

/**
 * The rows the download sheet shows, built from the streams the player already resolved.
 *
 * Kept free of Android and UniFFI types so the selection rules can be unit tested against the
 * shapes YouTube returns: adaptive-only (every video stream silent, sound in a separate track),
 * streams that already carry sound, and playlists (m3u8), which this client is often given and
 * which are saved by fetching their segments.
 */
data class VideoFormatLite(
    val url: String,
    val mime: String,
    val height: Int,
    val fps: Int,
    val bitrate: Long,
    val contentLength: Long,
    val hasAudio: Boolean,
    val qualityLabel: String,
)

data class AudioTrackLite(
    val label: String,
    val url: String,
    val contentLength: Long,
    val isDefault: Boolean,
)

data class DownloadOption(
    val label: String,
    val ext: String,
    val mime: String,
    val url: String,
    val audioUrl: String?,
    val videoBytes: Long,
    val audioBytes: Long,
    val audioOnly: Boolean,
) {
    val needsMux: Boolean get() = !audioOnly && audioUrl != null
    val sizeBytes: Long get() = videoBytes + if (needsMux) audioBytes else 0L
    val isHls: Boolean get() = DownloadOptions.isManifest(url)
    val audioIsHls: Boolean get() = audioUrl?.let { DownloadOptions.isManifest(it) } == true
}

object DownloadOptions {
    fun extFor(mime: String): String = when {
        mime.contains("webm", ignoreCase = true) -> "webm"
        mime.contains("3gpp", ignoreCase = true) -> "3gp"
        mime.startsWith("audio") -> "m4a"
        else -> "mp4"
    }

    /** A playlist is not a file; it has to be downloaded segment by segment. */
    fun isManifest(url: String): Boolean = url.contains(".m3u8", ignoreCase = true)

    /** A DASH manifest cannot be saved by this downloader, so those streams are not offered. */
    private fun isUnsupported(url: String): Boolean = url.contains(".mpd", ignoreCase = true)

    private fun isPlaylist(url: String): Boolean = url.contains(".m3u8", ignoreCase = true)

    private fun pickAudio(tracks: List<AudioTrackLite>, audioUrl: String?): AudioTrackLite? =
        tracks.filter { it.url.isNotBlank() && !isUnsupported(it.url) }
            .sortedByDescending { it.isDefault }
            .firstOrNull()
            ?: audioUrl?.takeIf { it.isNotBlank() }?.let { AudioTrackLite("Audio", it, 0L, true) }

    /**
     * One row per height. A stream that already carries sound wins; otherwise the best stream at
     * that height is offered and the audio is joined to it on the device.
     */
    fun videoOptions(
        formats: List<VideoFormatLite>,
        tracks: List<AudioTrackLite>,
        audioUrl: String?,
    ): List<DownloadOption> {
        val audio = pickAudio(tracks, audioUrl)
        val usable = formats.filter { it.url.isNotBlank() && it.height > 0 && !isUnsupported(it.url) }

        val withSound = usable
            .filter { it.hasAudio }
            .groupBy { it.height }
            .mapNotNull { (_, group) -> group.maxByOrNull { it.bitrate } }

        val silent = usable
            .filter { !it.hasAudio && (it.mime.startsWith("video/mp4") || isPlaylist(it.url)) }
            .groupBy { it.height }
            .mapNotNull { (_, group) -> group.maxByOrNull { it.bitrate } }

        val rows = LinkedHashMap<Int, DownloadOption>()
        withSound.sortedByDescending { it.height }.forEach { format ->
            rows[format.height] = DownloadOption(
                label = labelFor(format),
                ext = if (isPlaylist(format.url)) "mp4" else extFor(format.mime),
                mime = format.mime,
                url = format.url,
                audioUrl = null,
                videoBytes = format.contentLength,
                audioBytes = 0L,
                audioOnly = false,
            )
        }
        if (audio != null) {
            silent.sortedByDescending { it.height }.forEach { format ->
                if (!rows.containsKey(format.height)) {
                    rows[format.height] = DownloadOption(
                        label = labelFor(format),
                        ext = if (isPlaylist(format.url)) "mp4" else "mp4",
                        mime = "video/mp4",
                        url = format.url,
                        audioUrl = audio.url,
                        videoBytes = format.contentLength,
                        audioBytes = audio.contentLength,
                        audioOnly = false,
                    )
                }
            }
        }
        return rows.entries.sortedByDescending { it.key }.map { it.value }
    }

    fun audioOptions(tracks: List<AudioTrackLite>, audioUrl: String?): List<DownloadOption> {
        val rows = mutableListOf<DownloadOption>()
        tracks
            .filter { it.url.isNotBlank() }
            .forEach { track ->
                if (rows.none { it.url == track.url }) {
                    rows.add(
                        DownloadOption(
                            label = track.label.ifBlank { "Audio" },
                            ext = "m4a",
                            mime = "audio/mp4",
                            url = track.url,
                            audioUrl = null,
                            videoBytes = track.contentLength,
                            audioBytes = 0L,
                            audioOnly = true,
                        ),
                    )
                }
            }
        if (rows.isEmpty() && !audioUrl.isNullOrBlank() && !isUnsupported(audioUrl)) {
            rows.add(
                DownloadOption(
                    label = "Audio only",
                    ext = "m4a",
                    mime = "audio/mp4",
                    url = audioUrl,
                    audioUrl = null,
                    videoBytes = 0L,
                    audioBytes = 0L,
                    audioOnly = true,
                ),
            )
        }
        return rows
    }

    /** False means the sheet has to ask the engine for the streams before it can list anything. */
    fun hasUsableStreams(
        formats: List<VideoFormatLite>,
        tracks: List<AudioTrackLite>,
        audioUrl: String?,
    ): Boolean =
        videoOptions(formats, tracks, audioUrl).isNotEmpty() ||
            audioOptions(tracks, audioUrl).isNotEmpty()

    private fun labelFor(format: VideoFormatLite): String =
        format.qualityLabel.ifBlank { if (format.height > 0) "${format.height}p" else "Video" }
}
