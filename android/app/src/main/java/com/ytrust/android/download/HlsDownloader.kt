package com.ytrust.android.download

import com.ytrust.android.data.AppNetwork
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Saves an HLS stream as one file: the init segment, then every segment in order.
 *
 * YouTube serves this client a playlist for many videos, so this is the same stream the player
 * plays, saved rather than streamed.
 */
object HlsDownloader {
    suspend fun download(
        playlistUrl: String,
        userAgent: String,
        target: File,
        onProgress: (Long) -> Unit,
    ) {
        var url = playlistUrl
        var text = fetchText(url, userAgent)
        if (HlsPlaylist.isMaster(text)) {
            url = HlsPlaylist.pickVariant(text, url)
                ?: throw IllegalStateException("This stream lists no playable quality")
            text = fetchText(url, userAgent)
        }
        val plan = HlsPlaylist.parseMedia(text, url)
        if (plan.segments.isEmpty()) throw IllegalStateException("This stream lists no segments")

        var written = 0L
        FileOutputStream(target).use { out ->
            plan.initSegment?.let { init ->
                written += append(init, userAgent, out)
                onProgress(written)
            }
            for (segment in plan.segments) {
                currentCoroutineContext().ensureActive()
                written += append(segment, userAgent, out)
                onProgress(written)
            }
        }
        if (written <= 0L) throw IllegalStateException("This stream sent no data")
    }

    private suspend fun fetchText(url: String, userAgent: String): String {
        val request = Request.Builder().url(url).header("User-Agent", userAgent).build()
        val response = AppNetwork.sharedOkHttp.newCall(request).execute()
        if (!response.isSuccessful) throw IllegalStateException("The playlist answered HTTP ${response.code}")
        return response.body?.string() ?: throw IllegalStateException("The playlist was empty")
    }

    private suspend fun append(url: String, userAgent: String, out: OutputStream): Long {
        val request = Request.Builder().url(url).header("User-Agent", userAgent).build()
        val response = AppNetwork.sharedOkHttp.newCall(request).execute()
        if (!response.isSuccessful) throw IllegalStateException("A segment answered HTTP ${response.code}")
        val body = response.body ?: throw IllegalStateException("A segment was empty")
        var total = 0L
        body.byteStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = input.read(buffer)
                if (read <= 0) break
                out.write(buffer, 0, read)
                total += read
            }
        }
        return total
    }
}
