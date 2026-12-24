package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.WatchedFolderEntity
import com.example.ui.FormatUtils
import com.example.ui.theme.JetBrainsMono
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Videocam
import com.example.data.storage.StorageScanner

@Composable
fun FoldersScreen(
    folders: List<WatchedFolderEntity>,
    isScanning: Boolean,
    hasAllFilesAccess: Boolean,
    hasEntireStorageSelected: Boolean,
    onSelectEntireStorage: () -> Unit,
    onAddFolder: () -> Unit,
    onToggleFolder: (WatchedFolderEntity, Boolean) -> Unit,
    onScanFolder: (WatchedFolderEntity) -> Unit,
    onBackUpFolderNow: (WatchedFolderEntity) -> Unit,
    onRemoveFolder: (WatchedFolderEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    val previewEmptyPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_empty_vault) else null
    val suggestedFolders = listOf("DCIM", "Pictures", "Documents", "Download", "Movies", "Music")

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Storage Folders",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = if (folders.isEmpty()) {
                                "Choose internal storage folders to back up"
                            } else {
                                "${folders.count { it.isEnabled }} of ${folders.size} active • All file types included"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = onAddFolder,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.testTag("folders_add_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CreateNewFolder,
                            contentDescription = stringResource(R.string.cd_add_folder),
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Add")
                    }
                }
            }

            // One-tap Entire Internal Storage selection card (bypasses Android 11+ SAF root block)
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = if (hasEntireStorageSelected) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = if (hasEntireStorageSelected) {
                                    Icons.Rounded.CheckCircle
                                } else {
                                    Icons.Rounded.PhoneAndroid
                                },
                                contentDescription = "Entire internal storage",
                                tint = if (hasEntireStorageSelected) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.size(28.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (hasEntireStorageSelected) {
                                        "Entire Internal Storage Active"
                                    } else {
                                        "Back Up Entire Internal Storage"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (hasEntireStorageSelected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                )
                                Text(
                                    text = if (hasEntireStorageSelected) {
                                        "Every folder and subfolder (DCIM, Documents, Download, Music, custom folders) is included automatically."
                                    } else {
                                        "Skip Android's \"Can't use this folder\" restriction — allow All Files Access once to select all folders together."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (hasEntireStorageSelected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                    },
                                )
                            }
                        }
                        if (!hasEntireStorageSelected) {
                            Button(
                                onClick = onSelectEntireStorage,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("select_entire_storage_button"),
                            ) {
                                Text(
                                    if (hasAllFilesAccess) {
                                        "Add Entire Internal Storage"
                                    } else {
                                        "Allow & Select Entire Storage"
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Helpful Android 11+ SAF guidance card
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Info,
                                contentDescription = "Folder guidance",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = "Back up every file safely",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        Text(
                            text = "Tap Add to browse Internal Storage, Download, any subfolder, or individual photos, PDFs, and files — with zero \"Can't use this folder\" restrictions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            suggestedFolders.forEach { label ->
                                Surface(
                                    color = MaterialTheme.colorScheme.surface,
                                    shape = RoundedCornerShape(99.dp),
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = JetBrainsMono,
                                            color = MaterialTheme.colorScheme.primary,
                                        ),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (folders.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AsyncImage(
                                model = R.drawable.img_empty_vault,
                                contentDescription = stringResource(R.string.cd_empty_vault),
                                placeholder = previewEmptyPainter,
                                error = previewEmptyPainter,
                                modifier = Modifier
                                    .fillMaxWidth(0.72f)
                                    .aspectRatio(4f / 3f)
                                    .clip(RoundedCornerShape(18.dp)),
                                contentScale = ContentScale.Crop,
                            )
                            Text(
                                text = "No folders selected yet",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Tap below to choose folders from your phone's internal storage. You can add as many folders as you need.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Button(
                                onClick = onAddFolder,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.testTag("empty_add_folder_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CreateNewFolder,
                                    contentDescription = stringResource(R.string.cd_add_folder),
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.action_add_folder))
                            }
                        }
                    }
                }
            } else {
                if (isScanning) {
                    item {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(99.dp)),
                        )
                    }
                }
                items(folders, key = { it.treeUri }) { folder ->
                    WatchedFolderCard(
                        folder = folder,
                        onToggle = { onToggleFolder(folder, it) },
                        onScan = { onScanFolder(folder) },
                        onBackUpNow = { onBackUpFolderNow(folder) },
                        onRemove = { onRemoveFolder(folder) },
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(80.dp)) }
        }
    }
}

@Composable
private fun WatchedFolderCard(
    folder: WatchedFolderEntity,
    onToggle: (Boolean) -> Unit,
    onScan: () -> Unit,
    onBackUpNow: () -> Unit,
    onRemove: () -> Unit,
) {
    val ratio = if (folder.totalFiles > 0) {
        (folder.backedUpFiles.toFloat() / folder.totalFiles.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.5.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (folder.isEnabled) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                val itemIcon = when {
                    StorageScanner.isEntireStorageUri(folder.treeUri) -> Icons.Rounded.PhoneAndroid
                    folder.relativeHint.startsWith("Selected photo", ignoreCase = true) -> Icons.Rounded.Image
                    folder.relativeHint.startsWith("Selected video", ignoreCase = true) -> Icons.Rounded.Videocam
                    folder.relativeHint.startsWith("Selected audio", ignoreCase = true) -> Icons.Rounded.AudioFile
                    StorageScanner.extractLocalFilePath(folder.treeUri) != null ||
                        folder.relativeHint.startsWith("Selected PDF", ignoreCase = true) ||
                        folder.relativeHint.startsWith("Selected file", ignoreCase = true) -> Icons.Rounded.Description
                    else -> Icons.Outlined.Folder
                }
                Icon(
                    imageVector = itemIcon,
                    contentDescription = folder.displayName,
                    tint = if (folder.isEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(24.dp),
                )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = folder.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = folder.relativeHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Switch(
                    checked = folder.isEnabled,
                    onCheckedChange = onToggle,
                )
            }

            LinearProgressIndicator(
                progress = { ratio },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(99.dp)),
                color = if (ratio >= 1f && folder.totalFiles > 0) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.primary
                },
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        text = "${folder.backedUpFiles}/${folder.totalFiles} files • ${FormatUtils.formatBytes(folder.totalSizeBytes)}",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = JetBrainsMono,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (folder.lastScannedAt > 0L) {
                            "Scanned ${FormatUtils.formatRelativeTime(folder.lastScannedAt)}"
                        } else {
                            "Not scanned yet"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onScan) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = stringResource(R.string.cd_scan_folder),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onBackUpNow) {
                        Icon(
                            imageVector = Icons.Outlined.CloudUpload,
                            contentDescription = stringResource(R.string.cd_back_up_icon),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onRemove) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = stringResource(R.string.cd_remove_folder),
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}
