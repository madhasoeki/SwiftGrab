package com.example.swiftgrab.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.swiftgrab.R
import com.example.swiftgrab.ui.TaskFilter

/**
 * Tampilan kosong "Meteor Catch Brand Showcase" ketika tidak ada tugas unduhan yang sesuai.
 */
@Composable
internal fun EmptyStateView(
    filter: TaskFilter,
    modifier: Modifier = Modifier
) {
    val outerArcColor = MaterialTheme.colorScheme.outlineVariant
    val innerArcColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 24.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(140.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val outerInset = 2.dp.toPx()
                val innerInset = 15.dp.toPx()
                val outerSize = Size(size.width - outerInset * 2f, size.height - outerInset * 2f)
                val innerSize = Size(size.width - innerInset * 2f, size.height - innerInset * 2f)

                drawArc(
                    color = outerArcColor,
                    startAngle = 350f,
                    sweepAngle = 240f,
                    useCenter = false,
                    topLeft = Offset(outerInset, outerInset),
                    size = outerSize,
                    style = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    color = outerArcColor,
                    startAngle = 246f,
                    sweepAngle = 46f,
                    useCenter = false,
                    topLeft = Offset(outerInset, outerInset),
                    size = outerSize,
                    style = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round)
                )
                drawArc(
                    color = innerArcColor,
                    startAngle = 342f,
                    sweepAngle = 250f,
                    useCenter = false,
                    topLeft = Offset(innerInset, innerInset),
                    size = innerSize,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                )
            }

            SwiftGrabAppIconTile(size = 76.dp)
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = if (filter == TaskFilter.ALL) {
                stringResource(R.string.empty_title)
            } else {
                stringResource(R.string.empty_filtered_title, stringResource(filter.titleRes))
            },
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )

        if (filter == TaskFilter.ALL) {
            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(R.string.empty_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 300.dp)
            )

            Spacer(modifier = Modifier.height(20.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .widthIn(max = 400.dp)
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max)
            ) {
                EmptyCapabilityPill(
                    icon = Icons.Rounded.Share,
                    label = stringResource(R.string.empty_feature_one_tap),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
                EmptyCapabilityPill(
                    icon = Icons.Rounded.ContentPaste,
                    label = stringResource(R.string.empty_feature_clipboard),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                )
            }
        }
    }
}

@Composable
private fun EmptyCapabilityPill(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
