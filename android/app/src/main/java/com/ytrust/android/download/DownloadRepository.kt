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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

enum class DownloadStatus { RUNNING, DONE, FAILED, CANCELLED }

data class DownloadTask(
    val id: String,
    val title: String,
    val label: String,
    val ext: String,
    val mime: String,
    val url: String,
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
)

/**
 * Downloads a resolved stream straight to Downloads/MeroTube.
 *
 * The streams come from yt-core's own resolution, the same URLs the player uses, so a download
 * does not need a second extractor on the device.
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
        bytes >= 1_000_000_000L -> String.format(java.util.Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
        bytes >= 1_000_000L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_000_000.0)
        bytes >= 1_000L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1_000.0)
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

    private suspend fun run(context: Context, task: DownloadTask) = coroutineScope {
        val fileName = fileNameFor(task)
        var pendingUri: Uri? = null
        var legacyFile: File? = null
        try {
            val request = Request.Builder()
                .url(task.url)
                .header("User-Agent", task.userAgent)
                .build()

            val response = AppNetwork.sharedOkHttp.newCall(request).execute()
            if (!response.isSuccessful) throw IllegalStateException("The server answered HTTP ${response.code}")
            val body = response.body ?: throw IllegalStateException("The server sent an empty response")
            val total = if (body.contentLength() > 0L) body.contentLength() else task.expectedBytes
            update(task.id) { it.copy(totalBytes = total) }

            val output: OutputStream
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, task.mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/MeroTube")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Could not create the file in Downloads")
                pendingUri = uri
                output = context.contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Could not open the file in Downloads")
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "MeroTube",
                ).apply { mkdirs() }
                val file = File(dir, fileName)
                legacyFile = file
                output = FileOutputStream(file)
            }

            val buffer = ByteArray(64 * 1024)
            var written = 0L
            var lastBytes = 0L
            var lastTick = System.currentTimeMillis()
            var speed = 0L

            body.byteStream().use { input ->
                output.use { sink ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        sink.write(buffer, 0, read)
                        written += read
                        val now = System.currentTimeMillis()
                        if (now - lastTick >= 250L) {
                            val dt = now - lastTick
                            if (dt > 0L) speed = (written - lastBytes) * 1000L / dt
                            lastBytes = written
                            lastTick = now
                            update(task.id) { it.copy(bytes = written, speedBytesPerSec = speed) }
                        }
                    }
                }
            }

            val savedPath: String
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val uri = pendingUri!!
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                context.contentResolver.update(uri, done, null, null)
                savedPath = "Download/MeroTube/$fileName"
            } else {
                val file = legacyFile!!
                MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(task.mime), null)
                savedPath = file.absolutePath
            }

            update(task.id) {
                it.copy(
                    status = DownloadStatus.DONE,
                    bytes = written,
                    totalBytes = if (total > 0L) total else written,
                    speedBytesPerSec = 0L,
                    savedPath = savedPath,
                    contentUri = pendingUri?.toString(),
                )
            }
        } catch (cancel: CancellationException) {
            cleanup(context, pendingUri, legacyFile)
            update(task.id) { it.copy(status = DownloadStatus.CANCELLED, speedBytesPerSec = 0L) }
            throw cancel
        } catch (error: Exception) {
            cleanup(context, pendingUri, legacyFile)
            update(task.id) {
                it.copy(
                    status = DownloadStatus.FAILED,
                    speedBytesPerSec = 0L,
                    error = error.message ?: error.javaClass.simpleName,
                )
            }
        } finally {
            jobs.remove(task.id)
        }
    }

    private fun cleanup(context: Context, uri: Uri?, file: File?) {
        runCatching {
            if (uri != null) context.contentResolver.delete(uri, null, null)
            if (file != null && file.exists()) file.delete()
        }
    }
}
