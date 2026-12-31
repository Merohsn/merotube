package com.ytrust.android.download

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.ytrust.android.data.AppNetwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class DownloadStatus { RUNNING, DONE, FAILED, CANCELLED }

data class DownloadTask(
    val id: String,
    val title: String,
    val label: String,
    val ext: String,
    val mime: String,
    val url: String,
    val audioUrl: String?,
    val isHls: Boolean,
    val audioIsHls: Boolean,
    val userAgent: String,
    val expectedBytes: Long,
    val audioOnly: Boolean,
    val status: DownloadStatus = DownloadStatus.RUNNING,
    val bytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val error: String? = null,
    val savedPath: String? = null,
    val contentUri: String? = null,
) {
    val needsMux: Boolean get() = !audioOnly && audioUrl != null
}

/**
 * Saves a resolved stream to Downloads/MeroTube.
 *
 * Streams come from yt-core's own resolution, the same URLs the player uses. When YouTube only
 * offers the picture without sound at a given height, the matching audio track is fetched too and
 * the two are joined on the device (no re-encode), so every quality with sound is available.
 */
object DownloadRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    fun activeCount(): Int = _tasks.value.count { it.status == DownloadStatus.RUNNING }

    fun start(context: Context, task: DownloadTask) {
        val app = context.applicationContext
        jobs.remove(task.id)?.cancel()
        _tasks.value = listOf(task) + _tasks.value.filterNot { it.id == task.id }
        jobs[task.id] = scope.launch { run(app, task) }
    }

    fun cancel(id: String) {
        jobs.remove(id)?.cancel()
        _tasks.value = _tasks.value.map {
            if (it.id == id && it.status == DownloadStatus.RUNNING) it.copy(status = DownloadStatus.CANCELLED) else it
        }
    }

    fun dismiss(id: String) {
        _tasks.value = _tasks.value.filterNot { it.id == id && it.status != DownloadStatus.RUNNING }
    }

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
        bytes >= 1_000_000L -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
        bytes >= 1_000L -> String.format(Locale.US, "%.0f KB", bytes / 1_000.0)
        bytes > 0L -> "$bytes B"
        else -> ""
    }

    fun formatSpeed(bytesPerSec: Long): String =
        if (bytesPerSec <= 0L) "" else "${formatBytes(bytesPerSec)}/s"

    private fun update(id: String, block: (DownloadTask) -> DownloadTask) {
        _tasks.value = _tasks.value.map { if (it.id == id) block(it) else it }
    }

    private fun safeName(title: String): String {
        val cleaned = title.replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.')
        val base = if (cleaned.isBlank()) "MeroTube video" else cleaned
        return if (base.length > 110) base.take(110).trim() else base
    }

    private fun fileNameFor(task: DownloadTask): String {
        val base = safeName(task.title)
        val suffix = if (task.audioOnly) " (audio)" else ""
        return "$base$suffix.${task.ext}"
    }

    private suspend fun run(context: Context, task: DownloadTask) {
        val workDir = File(context.cacheDir, "mero_downloads/${task.id.hashCode()}").apply { mkdirs() }
        try {
            val videoFile = File(workDir, "video.${if (task.audioOnly) task.ext else "mp4"}")
            var done = 0L
            var lastBytes = 0L
            var lastTick = System.currentTimeMillis()
            var speed = 0L

            fun report(extra: Long) {
                val now = System.currentTimeMillis()
                if (now - lastTick >= 250L) {
                    val dt = now - lastTick
                    if (dt > 0L) speed = (extra - lastBytes) * 1000L / dt
                    lastBytes = extra
                    lastTick = now
                    update(task.id) { it.copy(bytes = extra, speedBytesPerSec = speed) }
                }
            }

            fetch(task.url, task.userAgent, task.isHls, videoFile) { written ->
                done = written
                report(done)
            }

            var payload = videoFile
            if (task.needsMux) {
                val audioFile = File(workDir, "audio.m4a")
                val videoBytes = done
                fetch(task.audioUrl!!, task.userAgent, task.audioIsHls, audioFile) { written ->
                    done = videoBytes + written
                    report(done)
                }
                val muxed = File(workDir, "joined.mp4")
                Mp4Remux.remux(videoFile, audioFile, muxed)
                payload = muxed
            }

            val fileName = fileNameFor(task)
            val published = publish(context, payload, fileName, task.mime)
            update(task.id) {
                it.copy(
                    status = DownloadStatus.DONE,
                    bytes = done,
                    totalBytes = if (it.totalBytes > 0L) it.totalBytes else done,
                    speedBytesPerSec = 0L,
                    savedPath = published.first,
                    contentUri = published.second,
                )
            }
        } catch (cancel: CancellationException) {
            update(task.id) { it.copy(status = DownloadStatus.CANCELLED, speedBytesPerSec = 0L) }
            throw cancel
        } catch (error: Exception) {
            update(task.id) {
                it.copy(
                    status = DownloadStatus.FAILED,
                    speedBytesPerSec = 0L,
                    error = error.message ?: error.javaClass.simpleName,
                )
            }
        } finally {
            jobs.remove(task.id)
            runCatching { workDir.deleteRecursively() }
        }
    }

    private suspend fun fetch(
        url: String,
        userAgent: String,
        isHls: Boolean,
        target: File,
        onProgress: (Long) -> Unit,
    ) {
        if (isHls) {
            HlsDownloader.download(url, userAgent, target, onProgress)
            return
        }
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .build()
        val response = AppNetwork.sharedOkHttp.newCall(request).execute()
        if (!response.isSuccessful) throw IllegalStateException("The server answered HTTP ${response.code}")
        val body = response.body ?: throw IllegalStateException("The server sent an empty response")
        var written = 0L
        val buffer = ByteArray(64 * 1024)
        body.byteStream().use { input ->
            FileOutputStream(target).use { sink ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    sink.write(buffer, 0, read)
                    written += read
                    onProgress(written)
                }
            }
        }
        if (written <= 0L) throw IllegalStateException("The server sent no data")
    }

    /** Returns the visible path and, on Android 10+, the content URI of the saved file. */
    private fun publish(context: Context, source: File, fileName: String, mime: String): Pair<String, String?> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/MeroTube")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri: Uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Could not create the file in Downloads")
            try {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    source.inputStream().use { input -> input.copyTo(out, 64 * 1024) }
                } ?: throw IllegalStateException("Could not open the file in Downloads")
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                context.contentResolver.update(uri, done, null, null)
            } catch (error: Exception) {
                runCatching { context.contentResolver.delete(uri, null, null) }
                throw error
            }
            return "Download/MeroTube/$fileName" to uri.toString()
        }

        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "MeroTube",
        ).apply { mkdirs() }
        val file = File(dir, fileName)
        source.inputStream().use { input -> FileOutputStream(file).use { input.copyTo(it, 64 * 1024) } }
        MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(mime), null)
        return file.absolutePath to null
    }
}
