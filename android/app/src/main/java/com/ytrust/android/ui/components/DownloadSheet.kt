package com.ytrust.android.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ytrust.android.download.AudioTrackLite
import com.ytrust.android.download.DownloadOption
import com.ytrust.android.download.DownloadOptions
import com.ytrust.android.download.DownloadRepository
import com.ytrust.android.download.DownloadService
import com.ytrust.android.download.DownloadStatus
import com.ytrust.android.download.DownloadTask
import com.ytrust.android.download.VideoFormatLite
import com.ytrust.android.YtRustApp
import com.ytrust.android.ui.theme.YtTheme
import uniffi.yt_core_ffi.AndroidWatchData

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadSheet(
    watch: AndroidWatchData?,
    onDismiss: () -> Unit,
) {
    val colors = YtTheme.colors
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val tasks by DownloadRepository.tasks.collectAsState()
    val activeTask = watch?.let { w -> tasks.firstOrNull { it.id.startsWith("yt:${w.id}:") } }

    val repository = remember(context) { (context.applicationContext as YtRustApp).repository }
    var resolved by remember(watch?.id) { mutableStateOf<AndroidWatchData?>(null) }
    var resolving by remember(watch?.id) {
        mutableStateOf(
            watch != null &&
                !DownloadOptions.hasUsableStreams(watch.toFormatLites(), watch.toTrackLites(), watch.audioUrl),
        )
    }
    var resolveError by remember(watch?.id) { mutableStateOf<String?>(null) }
    var attempt by remember(watch?.id) { mutableStateOf(0) }

    val source = resolved ?: watch
    val videos = source?.let { DownloadOptions.videoOptions(it.toFormatLites(), it.toTrackLites(), it.audioUrl) }.orEmpty()
    val audios = source?.let { DownloadOptions.audioOptions(it.toTrackLites(), it.audioUrl) }.orEmpty()

    // A video he has only landed on has no streams resolved yet: fetch them here rather than
    // making him start playback first.
    LaunchedEffect(watch?.id, attempt) {
        val current = watch ?: return@LaunchedEffect
        if (resolved != null) return@LaunchedEffect
        if (DownloadOptions.hasUsableStreams(current.toFormatLites(), current.toTrackLites(), current.audioUrl)) {
            return@LaunchedEffect
        }
        resolving = true
        resolveError = null
        try {
            resolved = repository.fetchWatch(current.id, allowWebViewPoToken = true)
        } catch (error: Exception) {
            resolveError = error.message ?: error.javaClass.simpleName
        } finally {
            resolving = false
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Download", color = colors.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (watch != null) {
                Text(
                    text = watch.title,
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (activeTask != null) {
                DownloadProgressCard(task = activeTask)
            }

            when {
                source == null -> Text(
                    text = "Open a video first, then download it from here.",
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                )
                resolving -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(vertical = 6.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.ytRed,
                    )
                    Text(
                        text = "Finding the streams for this video...",
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                    )
                }
                videos.isEmpty() && audios.isEmpty() -> Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = resolveError?.let { "Could not read this video's streams: $it" }
                            ?: "This video has no downloadable stream right now.",
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                    )
                    TextButton(onClick = { attempt += 1 }) {
                        Text("Try again", fontSize = 13.sp)
                    }
                }
                else -> LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (videos.isNotEmpty()) {
                        item(key = "video_header") { SectionLabel("Video with sound") }
                        items(videos, key = { "v_${it.label}_${it.ext}" }) { option ->
                            OptionRow(option) { startDownload(context, source!!, option) }
                        }
                    }
                    if (audios.isNotEmpty()) {
                        item(key = "audio_header") { SectionLabel("Audio only") }
                        items(audios, key = { "a_${it.label}_${it.ext}_${it.url.takeLast(12)}" }) { option ->
                            OptionRow(option) { startDownload(context, source!!, option) }
                        }
                    }
                    item(key = "footer") {
                        Text(
                            text = "Saved to Download/MeroTube on this phone.",
                            color = colors.textSecondary,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun startDownload(context: Context, watch: AndroidWatchData, option: DownloadOption) {
    val id = "yt:${watch.id}:${option.label}:${option.ext}"
    DownloadRepository.start(
        context,
        DownloadTask(
            id = id,
            title = watch.title,
            label = option.label,
            ext = option.ext,
            mime = option.mime,
            url = option.url,
            audioUrl = option.audioUrl,
            isHls = option.isHls,
            audioIsHls = option.audioIsHls,
            userAgent = watch.userAgent,
            expectedBytes = option.sizeBytes,
            audioOnly = option.audioOnly,
        ),
    )
    DownloadService.start(context)
}

@Composable
private fun SectionLabel(text: String) {
    val colors = YtTheme.colors
    Text(
        text = text,
        color = colors.textPrimary,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
private fun OptionRow(option: DownloadOption, onClick: () -> Unit) {
    val colors = YtTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceVariant, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Download,
            contentDescription = null,
            tint = colors.textPrimary,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(option.label, color = colors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            val detail = buildString {
                append(option.ext.uppercase())
                val size = DownloadRepository.formatBytes(option.sizeBytes)
                if (size.isNotEmpty()) {
                    append(" · ")
                    append(size)
                }
            }
            Text(detail, color = colors.textSecondary, fontSize = 11.sp)
        }
    }
}

@Composable
private fun DownloadProgressCard(task: DownloadTask) {
    val colors = YtTheme.colors
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = when (task.status) {
                    DownloadStatus.RUNNING -> "Downloading ${task.label}"
                    DownloadStatus.DONE -> "Saved"
                    DownloadStatus.FAILED -> "Download failed"
                    DownloadStatus.CANCELLED -> "Cancelled"
                },
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            when (task.status) {
                DownloadStatus.RUNNING -> TextButton(onClick = { DownloadRepository.cancel(task.id) }) {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Cancel", fontSize = 12.sp)
                }
                DownloadStatus.DONE -> TextButton(onClick = { openDownload(context, task) }) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Open", fontSize = 12.sp)
                }
                else -> TextButton(onClick = { DownloadRepository.dismiss(task.id) }) {
                    Text("Dismiss", fontSize = 12.sp)
                }
            }
        }

        when (task.status) {
            DownloadStatus.RUNNING -> {
                val fraction = if (task.totalBytes > 0L) {
                    (task.bytes.toFloat() / task.totalBytes.toFloat()).coerceIn(0f, 1f)
                } else {
                    null
                }
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.ytRed,
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = colors.ytRed)
                }
                val line = buildString {
                    if (task.totalBytes > 0L) {
                        append("${(task.bytes * 100L / task.totalBytes).toInt()}% · ")
                        append(DownloadRepository.formatBytes(task.bytes))
                        append(" of ")
                        append(DownloadRepository.formatBytes(task.totalBytes))
                    } else {
                        append(DownloadRepository.formatBytes(task.bytes))
                    }
                    DownloadRepository.formatSpeed(task.speedBytesPerSec).takeIf { it.isNotEmpty() }?.let {
                        append(" · ")
                        append(it)
                    }
                }
                Text(line, color = colors.textSecondary, fontSize = 11.sp)
            }
            DownloadStatus.DONE -> Text(
                text = task.savedPath ?: "Saved",
                color = colors.textSecondary,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            DownloadStatus.FAILED -> Text(
                text = task.error ?: "Unknown error",
                color = colors.ytRed,
                fontSize = 11.sp,
            )
            DownloadStatus.CANCELLED -> Text(
                text = "Nothing was saved.",
                color = colors.textSecondary,
                fontSize = 11.sp,
            )
        }
    }
}

private fun openDownload(context: Context, task: DownloadTask) {
    val uri = task.contentUri?.let { Uri.parse(it) } ?: return
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, task.mime)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}


private fun AndroidWatchData.toFormatLites(): List<VideoFormatLite> = videoFormats.map { format ->
    VideoFormatLite(
        url = format.url,
        mime = format.mime,
        height = format.height.toInt(),
        fps = format.fps.toInt(),
        bitrate = format.bitrate.toLong(),
        contentLength = format.contentLength.toLong(),
        hasAudio = format.hasAudio,
        qualityLabel = format.qualityLabel,
    )
}

private fun AndroidWatchData.toTrackLites(): List<AudioTrackLite> = audioTracks.map { track ->
    AudioTrackLite(
        label = track.label,
        url = track.url,
        contentLength = track.contentLength.toLong(),
        isDefault = track.isDefault,
    )
}
