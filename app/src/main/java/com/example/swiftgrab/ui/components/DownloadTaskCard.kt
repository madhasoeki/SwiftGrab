package com.example.swiftgrab.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.swiftgrab.data.db.DownloadStatus
import com.example.swiftgrab.data.db.DownloadTaskEntity
import com.example.swiftgrab.data.repository.LiveProgress
import com.example.swiftgrab.ui.theme.SwiftGrabTheme

@Composable
fun DownloadTaskCard(
    task: DownloadTaskEntity,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onShareFile: (String) -> Unit,
    onRetry: (DownloadTaskEntity) -> Unit,
    onShowError: (DownloadTaskEntity) -> Unit,
    modifier: Modifier = Modifier,
    liveProgressProvider: () -> LiveProgress? = { null }
) {
    val borderColor = when (task.status) {
        DownloadStatus.DOWNLOADING -> MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
        DownloadStatus.FAILED -> MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.outlineVariant
    }

    Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer
        ),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            // Row 1: Thumbnail, Title, Format & Duration Badges
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                MediaThumbnail(
                    thumbnailUrl = task.thumbnailUrl,
                    audioOnly = task.audioOnly
                )

                Spacer(modifier = Modifier.width(12.dp))

                Column(
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = task.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FormatBadge(label = task.formatLabel, audioOnly = task.audioOnly)
                        if (task.durationSeconds > 0L) {
                            DurationBadge(durationSeconds = task.durationSeconds)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Row 2: Progress Indicator (deferred read to isolate recomposition)
            val progressColor = when (task.status) {
                DownloadStatus.DOWNLOADING -> MaterialTheme.colorScheme.primary
                DownloadStatus.PAUSED -> MaterialTheme.colorScheme.tertiary
                DownloadStatus.COMPLETED -> MaterialTheme.colorScheme.secondary
                DownloadStatus.FAILED, DownloadStatus.CANCELED -> MaterialTheme.colorScheme.error
                DownloadStatus.QUEUED -> MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
            }

            val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest

            if (task.status == DownloadStatus.QUEUED) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = progressColor,
                    trackColor = trackColor,
                    strokeCap = StrokeCap.Round
                )
            } else {
                val activeProgress by remember(task.id, task.status, task.progress, liveProgressProvider) {
                    derivedStateOf {
                        val currentProgress = if (task.status == DownloadStatus.DOWNLOADING) {
                            liveProgressProvider()?.progress ?: task.progress
                        } else {
                            task.progress
                        }
                        (currentProgress / 100f).coerceIn(0f, 1f)
                    }
                }
                LinearProgressIndicator(
                    progress = { activeProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = progressColor,
                    trackColor = trackColor,
                    strokeCap = StrokeCap.Round
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Row 3: Non-color Status Icon + Tabular Metrics (Left) & Touch Action Controls (Right)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                MetricsText(
                    taskId = task.id,
                    status = task.status,
                    fallbackProgress = task.progress,
                    fallbackDownloadedBytes = task.downloadedBytes,
                    fallbackTotalBytes = task.totalBytes,
                    fallbackSpeed = task.speed,
                    fallbackEta = task.eta,
                    errorMessage = task.errorMessage,
                    liveProgressProvider = liveProgressProvider,
                    modifier = Modifier.weight(1f)
                )

                Spacer(modifier = Modifier.width(8.dp))

                ActionButtons(
                    task = task,
                    onPause = { onPause(task.id) },
                    onResume = { onResume(task.id) },
                    onCancel = { onCancel(task.id) },
                    onDelete = { onDelete(task.id) },
                    onOpenFile = { task.outputPath?.let { onOpenFile(it) } },
                    onShareFile = { task.outputPath?.let { onShareFile(it) } },
                    onRetry = { onRetry(task) },
                    onShowError = { onShowError(task) }
                )
            }
        }
    }
}

private val previewDownloadingTask = DownloadTaskEntity(
    id = "1",
    url = "https://youtube.com/watch?v=demo",
    title = "Amazing Nature 4K HDR Documentary Sample",
    durationSeconds = 185L,
    formatLabel = "MP4 1080p",
    status = DownloadStatus.DOWNLOADING,
    progress = 68.4f,
    downloadedBytes = 45_200_000L,
    totalBytes = 120_000_000L,
    speed = "8.4 MB/s",
    eta = "00:09"
)

private val previewPausedTask = DownloadTaskEntity(
    id = "2",
    url = "https://youtube.com/watch?v=demo2",
    title = "Cyberpunk Music Mix 2026 Synthwave",
    durationSeconds = 3725L,
    formatLabel = "MP3",
    audioOnly = true,
    status = DownloadStatus.PAUSED,
    progress = 42.0f,
    downloadedBytes = 14_000_000L,
    totalBytes = 35_000_000L
)

private val previewCompletedTask = DownloadTaskEntity(
    id = "3",
    url = "https://youtube.com/watch?v=demo3",
    title = "Kotlin Jetpack Compose Clean Architecture Tutorial",
    formatLabel = "MP4 720p",
    status = DownloadStatus.COMPLETED,
    progress = 100f,
    downloadedBytes = 85_000_000L,
    totalBytes = 85_000_000L,
    outputPath = "/storage/emulated/0/Download/SwiftGrab/sample.mp4"
)

private val previewFailedTask = DownloadTaskEntity(
    id = "4",
    url = "https://youtube.com/watch?v=demo4",
    title = "Restricted or Private Video Title",
    formatLabel = "Auto",
    status = DownloadStatus.FAILED,
    progress = 12f,
    errorMessage = "HTTP Error 403: Forbidden - Private video or login required"
)

@Composable
private fun PreviewTaskCardWrapper(
    darkTheme: Boolean,
    task: DownloadTaskEntity
) {
    SwiftGrabTheme(darkTheme = darkTheme) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Box(modifier = Modifier.padding(12.dp)) {
                DownloadTaskCard(
                    task = task,
                    onPause = {},
                    onResume = {},
                    onCancel = {},
                    onDelete = {},
                    onOpenFile = {},
                    onShareFile = {},
                    onRetry = {},
                    onShowError = {}
                )
            }
        }
    }
}

@Preview(name = "Downloading Dark", showBackground = true)
@Composable
private fun DownloadTaskCardDownloadingPreview() {
    PreviewTaskCardWrapper(darkTheme = true, task = previewDownloadingTask)
}

@Preview(name = "Downloading Light", showBackground = true)
@Composable
private fun DownloadTaskCardDownloadingLightPreview() {
    PreviewTaskCardWrapper(darkTheme = false, task = previewDownloadingTask)
}

@Preview(name = "Paused Dark", showBackground = true)
@Composable
private fun DownloadTaskCardPausedPreview() {
    PreviewTaskCardWrapper(darkTheme = true, task = previewPausedTask)
}

@Preview(name = "Paused Light", showBackground = true)
@Composable
private fun DownloadTaskCardPausedLightPreview() {
    PreviewTaskCardWrapper(darkTheme = false, task = previewPausedTask)
}

@Preview(name = "Completed Dark", showBackground = true)
@Composable
private fun DownloadTaskCardCompletedPreview() {
    PreviewTaskCardWrapper(darkTheme = true, task = previewCompletedTask)
}

@Preview(name = "Completed Light", showBackground = true)
@Composable
private fun DownloadTaskCardCompletedLightPreview() {
    PreviewTaskCardWrapper(darkTheme = false, task = previewCompletedTask)
}

@Preview(name = "Failed Dark", showBackground = true)
@Composable
private fun DownloadTaskCardFailedPreview() {
    PreviewTaskCardWrapper(darkTheme = true, task = previewFailedTask)
}

@Preview(name = "Failed Light", showBackground = true)
@Composable
private fun DownloadTaskCardFailedLightPreview() {
    PreviewTaskCardWrapper(darkTheme = false, task = previewFailedTask)
}
