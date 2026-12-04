package com.example.swiftgrab.ui.components

import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.swiftgrab.R
import com.example.swiftgrab.data.prefs.DownloadPreset
import com.example.swiftgrab.ui.SwiftGrabFilterChip
import com.example.swiftgrab.util.UrlValidator

/**
 * Dialog untuk memasukkan satu atau beberapa tautan URL unduhan secara manual beserta pemilihan preset format.
 */
@Composable
internal fun AddManualUrlDialog(
    defaultPreset: DownloadPreset,
    onDismiss: () -> Unit,
    onStartDownloads: (List<String>, DownloadPreset) -> Unit,
    modifier: Modifier = Modifier
) {
    var urlText by rememberSaveable { mutableStateOf("") }
    var selectedPreset by rememberSaveable { mutableStateOf(defaultPreset) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    val detectedUrls = remember(urlText) { UrlValidator.extractUrls(urlText) }
    val context = LocalContext.current
    val resources = LocalResources.current

    SwiftGrabAlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        headerIcon = { SwiftGrabAppIconTile(size = 32.dp) },
        title = stringResource(R.string.manual_dialog_title),
        actions = {
            TextButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.btn_cancel))
            }

            Button(
                onClick = {
                    if (detectedUrls.isEmpty()) {
                        errorMessage = resources.getString(R.string.manual_dialog_error)
                    } else {
                        onStartDownloads(detectedUrls, selectedPreset)
                    }
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (detectedUrls.size > 1) {
                        pluralStringResource(R.plurals.btn_start_batch_download, detectedUrls.size, detectedUrls.size)
                    } else {
                        stringResource(R.string.btn_start_download)
                    },
                    fontWeight = FontWeight.Bold
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState())
        ) {
            OutlinedTextField(
                value = urlText,
                onValueChange = {
                    urlText = it
                    errorMessage = null
                },
                label = { Text(stringResource(R.string.manual_url_label)) },
                placeholder = { Text(stringResource(R.string.manual_dialog_hint)) },
                singleLine = false,
                minLines = 3,
                maxLines = 6,
                isError = errorMessage != null,
                supportingText = {
                    when {
                        errorMessage != null -> {
                            Text(
                                text = errorMessage ?: "",
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        detectedUrls.size > 1 -> {
                            Text(
                                text = pluralStringResource(
                                    R.plurals.manual_dialog_batch_count,
                                    detectedUrls.size,
                                    detectedUrls.size
                                ),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        else -> {
                            Text(
                                text = stringResource(R.string.manual_dialog_batch_helper),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                trailingIcon = {
                    IconButton(
                        onClick = {
                            val item = try {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                val clipData = clipboard?.primaryClip
                                if (clipData != null && clipData.itemCount > 0) {
                                    clipData.getItemAt(0)?.coerceToText(context)?.toString()
                                } else {
                                    null
                                }
                            } catch (_: Exception) {
                                null
                            }
                            if (!item.isNullOrBlank()) {
                                val trimmed = item.trim()
                                val existingLines = urlText.lineSequence().map { it.trim() }.toSet()
                                urlText = when {
                                    urlText.isBlank() -> trimmed
                                    existingLines.contains(trimmed) -> urlText
                                    else -> "${urlText.trimEnd()}\n$trimmed"
                                }
                                errorMessage = null
                            } else {
                                Toast.makeText(
                                    context,
                                    resources.getString(R.string.toast_manual_clipboard_empty),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentPaste,
                            contentDescription = stringResource(R.string.cd_paste_clipboard),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup()
            ) {
                DownloadPreset.entries.forEach { preset ->
                    SwiftGrabFilterChip(
                        label = preset.formatLabel,
                        selected = preset == selectedPreset,
                        onClick = { selectedPreset = preset }
                    )
                }
            }
        }
    }
}
