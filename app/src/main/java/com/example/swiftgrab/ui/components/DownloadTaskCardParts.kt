package com.example.swiftgrab.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.swiftgrab.R
import com.example.swiftgrab.data.db.DownloadStatus
import com.example.swiftgrab.data.db.DownloadTaskEntity
import com.example.swiftgrab.data.repository.LiveProgress

@Composable
internal fun MediaThumbnail(
    thumbnailUrl: String?,
    audioOnly: Boolean,
    modifier: Modifier = Modifier
) {
    val thumbShape = RoundedCornerShape(10.dp)
    val fallbackPainter = rememberCenteredIconPainter(
        imageVector = if (audioOnly) Icons.Rounded.Audiotrack else Icons.Rounded.VideoLibrary,
        iconSize = 22.dp,
        tint = MaterialTheme.colorScheme.onSurfaceVariant
    )

    val context = LocalContext.current
    val cleanThumbnailUrl = thumbnailUrl?.takeIf { it.isNotBlank() }
    val imageRequest = remember(context, cleanThumbnailUrl) {
        ImageRequest.Builder(context)
            .data(cleanThumbnailUrl)
            .crossfade(true)
            .build()
    }

    Box(
        modifier = modifier
            .size(width = 80.dp, height = 46.dp)
            .clip(thumbShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center
    ) {
        AsyncImage(
            model = imageRequest,
            contentDescription = null,
            placeholder = fallbackPainter,
            error = fallbackPainter,
            fallback = fallbackPainter,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize()
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, thumbShape)
        )
    }
}

@Composable
private fun rememberCenteredIconPainter(
    imageVector: ImageVector,
    iconSize: Dp,
    tint: Color
): Painter {
    val vectorPainter = rememberVectorPainter(image = imageVector)
    val density = LocalDensity.current
    val iconSizePx = with(density) { iconSize.toPx() }
    val colorFilter = remember(tint) { ColorFilter.tint(tint) }

    return remember(vectorPainter, iconSizePx, colorFilter) {
        object : Painter() {
            override val intrinsicSize: Size = Size.Unspecified

            override fun DrawScope.onDraw() {
                val targetSize = minOf(iconSizePx, size.width, size.height)
                val dx = (size.width - targetSize) / 2f
                val dy = (size.height - targetSize) / 2f
                translate(left = dx, top = dy) {
                    with(vectorPainter) {
                        draw(
                            size = Size(targetSize, targetSize),
                            colorFilter = colorFilter
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun DurationBadge(
    durationSeconds: Long,
    modifier: Modifier = Modifier
) {
    val formatted = formatDuration(durationSeconds)
    if (formatted.isEmpty()) return

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Schedule,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(11.dp)
            )
            Spacer(modifier = Modifier.width(3.dp))
            Text(
                text = formatted,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun FormatBadge(
    label: String,
    audioOnly: Boolean,
    modifier: Modifier = Modifier
) {
    val containerColor = if (audioOnly) {
        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
    } else {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    }
    val borderColor = if (audioOnly) {
        MaterialTheme.colorScheme.secondary.copy(alpha = 0.30f)
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
    }
    val contentColor = if (audioOnly) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = contentColor,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
internal fun MetricsText(
    taskId: String,
    status: DownloadStatus,
    fallbackProgress: Float,
    fallbackDownloadedBytes: Long,
    fallbackTotalBytes: Long,
    fallbackSpeed: String,
    fallbackEta: String,
    errorMessage: String?,
    liveProgressProvider: () -> LiveProgress?,
    modifier: Modifier = Modifier
) {
    val liveProgress by remember(taskId, status, liveProgressProvider) {
        derivedStateOf {
            if (status == DownloadStatus.DOWNLOADING) liveProgressProvider() else null
        }
    }

    val text = when (status) {
        DownloadStatus.DOWNLOADING -> {
            val progressValue = liveProgress?.progress ?: fallbackProgress
            val downloadedBytes = liveProgress?.downloadedBytes ?: fallbackDownloadedBytes
            val totalBytes = liveProgress?.totalBytes ?: fallbackTotalBytes
            val speed = liveProgress?.speed ?: fallbackSpeed
            val eta = liveProgress?.eta ?: fallbackEta

            val progressInt = progressValue.toInt().coerceIn(0, 100)
            val downloaded = formatFileSize(downloadedBytes)
            val total = if (totalBytes > 0L) formatFileSize(totalBytes) else "--"
            val speedPart = if (speed.isNotBlank()) " • $speed" else ""
            val etaPart = if (eta.isNotBlank()) " • ETA $eta" else ""
            "$downloaded / $total • $progressInt%$speedPart$etaPart"
        }
        DownloadStatus.PAUSED -> {
            val progressInt = fallbackProgress.toInt().coerceIn(0, 100)
            stringResource(R.string.task_status_paused, progressInt)
        }
        DownloadStatus.COMPLETED -> {
            val size = if (fallbackTotalBytes > 0L) formatFileSize(fallbackTotalBytes) else ""
            if (size.isNotBlank()) {
                stringResource(R.string.task_status_completed_size, size)
            } else {
                stringResource(R.string.task_status_completed)
            }
        }
        DownloadStatus.FAILED -> {
            val err = parseDisplayError(errorMessage)
            stringResource(R.string.task_status_failed, err)
        }
        DownloadStatus.CANCELED -> stringResource(R.string.task_status_canceled)
        DownloadStatus.QUEUED -> stringResource(R.string.task_status_queued)
    }

    val statusIcon = when (status) {
        DownloadStatus.DOWNLOADING -> Icons.Rounded.Downloading
        DownloadStatus.PAUSED -> Icons.Rounded.PauseCircleOutline
        DownloadStatus.COMPLETED -> Icons.Rounded.CheckCircleOutline
        DownloadStatus.FAILED -> Icons.Rounded.ErrorOutline
        DownloadStatus.CANCELED -> Icons.Rounded.Cancel
        DownloadStatus.QUEUED -> Icons.Rounded.Schedule
    }

    val statusColor = when (status) {
        DownloadStatus.DOWNLOADING -> MaterialTheme.colorScheme.primary
        DownloadStatus.PAUSED -> MaterialTheme.colorScheme.tertiary
        DownloadStatus.COMPLETED -> MaterialTheme.colorScheme.secondary
        DownloadStatus.FAILED -> MaterialTheme.colorScheme.error
        DownloadStatus.CANCELED, DownloadStatus.QUEUED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
    ) {
        Icon(
            imageVector = statusIcon,
            contentDescription = null,
            tint = statusColor,
            modifier = Modifier.size(14.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = statusColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/**
 * Tombol aksi kontekstual (jeda, lanjutkan, batal, hapus, putar, bagikan, ulangi)
 * sesuai status tugas unduhan.
 */
@Composable
internal fun ActionButtons(
    task: DownloadTaskEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onOpenFile: () -> Unit,
    onShareFile: () -> Unit,
    onRetry: () -> Unit,
    onShowError: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End,
        modifier = modifier
    ) {
        when (task.status) {
            DownloadStatus.DOWNLOADING -> {
                PrimaryTaskActionButton(
                    onClick = onPause,
                    icon = Icons.Rounded.Pause,
                    contentDescription = stringResource(R.string.cd_pause),
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    iconSize = 20.dp
                )
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_cancel),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            DownloadStatus.PAUSED -> {
                PrimaryTaskActionButton(
                    onClick = onResume,
                    icon = Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.cd_resume),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    iconSize = 22.dp
                )
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_cancel),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            DownloadStatus.COMPLETED -> {
                val hasValidOutput = !task.outputPath.isNullOrBlank()
                PrimaryTaskActionButton(
                    onClick = onOpenFile,
                    icon = Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.cd_play),
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    iconSize = 22.dp,
                    enabled = hasValidOutput
                )
                IconButton(
                    onClick = onShareFile,
                    enabled = hasValidOutput,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = stringResource(R.string.cd_share),
                        tint = if (hasValidOutput) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.cd_delete),
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            DownloadStatus.FAILED, DownloadStatus.CANCELED -> {
                PrimaryTaskActionButton(
                    onClick = onRetry,
                    icon = Icons.Rounded.Refresh,
                    contentDescription = stringResource(R.string.cd_retry),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    iconSize = 20.dp
                )
                if (task.status == DownloadStatus.FAILED || !task.errorMessage.isNullOrBlank()) {
                    IconButton(
                        onClick = onShowError,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = stringResource(R.string.cd_error_info),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.cd_delete),
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            DownloadStatus.QUEUED -> {
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.cd_cancel),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PrimaryTaskActionButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    containerColor: Color,
    contentColor: Color,
    iconSize: Dp,
    enabled: Boolean = true
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (enabled) containerColor else containerColor.copy(alpha = 0.38f))
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) contentColor else contentColor.copy(alpha = 0.38f),
                modifier = Modifier.size(iconSize)
            )
        }
    }
}
