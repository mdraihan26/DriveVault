package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.data.storage.StorageBrowserItem
import com.example.data.storage.StorageScanner
import com.example.ui.FormatUtils
import com.example.ui.theme.JetBrainsMono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private enum class BrowserFilter(val label: String) {
    ALL("All"),
    FOLDERS("Folders"),
    PHOTOS("Photos"),
    FILES("Files"),
}

@Composable
fun StorageBrowserDialog(
    onDismiss: () -> Unit,
    onConfirmSelection: (List<StorageBrowserItem>) -> Unit,
) {
    val rootPath = remember { StorageScanner.getInternalStorageRootPath() }
    var currentPath by remember { mutableStateOf(rootPath) }
    var isLoading by remember { mutableStateOf(true) }
    var entries by remember { mutableStateOf<List<StorageBrowserItem>>(emptyList()) }
    var activeFilter by remember { mutableStateOf(BrowserFilter.ALL) }
    val selectedMap = remember { mutableStateMapOf<String, StorageBrowserItem>() }

    LaunchedEffect(currentPath) {
        isLoading = true
        entries = withContext(Dispatchers.IO) {
            StorageScanner.listDirectoryChildren(currentPath)
        }
        isLoading = false
    }

    val currentFolderName = remember(currentPath, rootPath) {
        if (currentPath == rootPath) "Internal Storage"
        else File(currentPath).name.ifBlank { "Internal Storage" }
    }

    val breadcrumbs = remember(currentPath, rootPath) {
        val list = mutableListOf(rootPath to "Internal Storage")
        val rel = currentPath.removePrefix(rootPath).trim(File.separatorChar)
        if (rel.isNotBlank()) {
            var acc = rootPath
            rel.split(File.separatorChar).forEach { seg ->
                if (seg.isNotBlank()) {
                    acc = "$acc${File.separatorChar}$seg"
                    list.add(acc to seg)
                }
            }
        }
        list
    }

    val filteredEntries = remember(entries, activeFilter) {
        when (activeFilter) {
            BrowserFilter.ALL -> entries
            BrowserFilter.FOLDERS -> entries.filter { it.isDirectory }
            BrowserFilter.PHOTOS -> entries.filter { it.isImage || it.isVideo }
            BrowserFilter.FILES -> entries.filter { !it.isDirectory && !it.isImage && !it.isVideo }
        }
    }

    val navigateUp: () -> Unit = {
        if (currentPath == rootPath) {
            onDismiss()
        } else {
            val parent = File(currentPath).parentFile?.absolutePath
            currentPath = if (parent != null && parent.startsWith(rootPath)) parent else rootPath
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        BackHandler(enabled = true) { navigateUp() }

        Surface(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = navigateUp,
                        modifier = Modifier.testTag("browser_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Go back",
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = currentFolderName,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (isLoading) {
                                "Loading…"
                            } else {
                                "${entries.count { it.isDirectory }} folders • ${entries.count { !it.isDirectory }} files"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("browser_close_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Close browser",
                        )
                    }
                }

                // Breadcrumbs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    breadcrumbs.forEachIndexed { idx, (path, label) ->
                        val isLast = idx == breadcrumbs.lastIndex
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isLast) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainer
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { currentPath = path },
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (isLast) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                        if (!isLast) {
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                // Filter chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BrowserFilter.entries.forEach { filter ->
                        FilterChip(
                            selected = activeFilter == filter,
                            onClick = { activeFilter = filter },
                            label = { Text(filter.label) },
                            modifier = Modifier.heightIn(min = 40.dp),
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                // Directory List
                Box(modifier = Modifier.weight(1f)) {
                    when {
                        isLoading -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                        }

                        filteredEntries.isEmpty() -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "No items here. You can still tap below to use \"$currentFolderName\".",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        else -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(vertical = 6.dp),
                            ) {
                                items(filteredEntries, key = { it.absolutePath }) { item ->
                                    val isSelected = selectedMap.containsKey(item.absolutePath)
                                    val toggleSelect: () -> Unit = {
                                        if (isSelected) {
                                            selectedMap.remove(item.absolutePath)
                                        } else {
                                            selectedMap[item.absolutePath] = item
                                        }
                                    }

                                    BrowserEntryRow(
                                        item = item,
                                        isSelected = isSelected,
                                        onRowClick = {
                                            if (item.isDirectory) {
                                                currentPath = item.absolutePath
                                            } else {
                                                toggleSelect()
                                            }
                                        },
                                        onToggleSelect = toggleSelect,
                                    )
                                }
                            }
                        }
                    }
                }

                // Dynamic Bottom Action Bar — NEVER blocked by "Can't use this folder"
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val selectedItems = selectedMap.values.toList()
                    val single = selectedItems.singleOrNull()
                    val buttonIcon = when {
                        selectedItems.size > 1 -> Icons.Rounded.CheckCircle
                        single == null -> Icons.Rounded.FolderOpen
                        single.isDirectory -> Icons.Rounded.Folder
                        single.isImage -> Icons.Rounded.Image
                        single.isVideo -> Icons.Rounded.Videocam
                        else -> Icons.Rounded.Description
                    }
                    val buttonLabel = when {
                        selectedItems.size > 1 -> "Use ${selectedItems.size} selected items"
                        single == null -> "Use \"$currentFolderName\""
                        single.isDirectory -> "Use folder: ${single.name}"
                        single.isImage -> "Use photo: ${single.name}"
                        single.isVideo -> "Use video: ${single.name}"
                        else -> "Use file: ${single.name}"
                    }
                    val caption = when {
                        selectedItems.isEmpty() -> "Adds this entire folder and all subfolders inside it"
                        single != null && single.isDirectory -> "Selected folder: ${single.name}"
                        single != null && single.isImage -> "Selected photo: ${single.name}"
                        single != null && single.isVideo -> "Selected video: ${single.name}"
                        single != null -> "Selected file: ${single.name}"
                        else -> "${selectedItems.size} items selected"
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = caption,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (selectedItems.isNotEmpty()) {
                                TextButton(
                                    onClick = { selectedMap.clear() },
                                    modifier = Modifier.heightIn(min = 40.dp),
                                ) {
                                    Text("Clear")
                                }
                            }
                        }
                        Button(
                            onClick = {
                                if (selectedItems.isEmpty()) {
                                    onConfirmSelection(
                                        listOf(
                                            StorageBrowserItem(
                                                absolutePath = currentPath,
                                                name = currentFolderName,
                                                isDirectory = true,
                                                sizeBytes = 0L,
                                                lastModified = 0L,
                                                mimeType = "vnd.android.document/directory",
                                            ),
                                        ),
                                    )
                                } else {
                                    onConfirmSelection(selectedItems)
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .testTag("browser_use_selection_button"),
                        ) {
                            Icon(
                                imageVector = buttonIcon,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = buttonLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowserEntryRow(
    item: StorageBrowserItem,
    isSelected: Boolean,
    onRowClick: () -> Unit,
    onToggleSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                } else {
                    MaterialTheme.colorScheme.background
                },
            )
            .clickable(onClick = onRowClick)
            .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Thumbnail or crisp file/folder icon
        if (item.isImage || item.isVideo) {
            AsyncImage(
                model = File(item.absolutePath),
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
        } else {
            val iconTint = when {
                item.isDirectory -> MaterialTheme.colorScheme.primary
                item.isPdf -> MaterialTheme.colorScheme.error
                item.isAudio -> MaterialTheme.colorScheme.secondary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val bgColor = when {
                item.isDirectory -> MaterialTheme.colorScheme.primaryContainer
                item.isPdf -> MaterialTheme.colorScheme.errorContainer
                item.isAudio -> MaterialTheme.colorScheme.secondaryContainer
                else -> MaterialTheme.colorScheme.surfaceContainerHigh
            }
            val icon = when {
                item.isDirectory -> Icons.Outlined.Folder
                item.isPdf -> Icons.Outlined.PictureAsPdf
                item.isAudio -> Icons.Outlined.AudioFile
                item.isVideo -> Icons.Outlined.VideoFile
                else -> Icons.AutoMirrored.Rounded.InsertDriveFile
            }
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(bgColor),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = item.name,
                    tint = iconTint,
                    modifier = Modifier.size(24.dp),
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontWeight = if (item.isDirectory) FontWeight.Medium else FontWeight.Normal,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = if (item.isDirectory) {
                if (item.childCount == 1) "1 item • Tap to open" else "${item.childCount} items • Tap to open"
            } else {
                val ext = item.name.substringAfterLast('.', "").uppercase().ifBlank { "FILE" }
                "${FormatUtils.formatBytes(item.sizeBytes)} • $ext"
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        IconButton(
            onClick = onToggleSelect,
            modifier = Modifier.testTag("browser_select_${item.name}"),
        ) {
            Icon(
                imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = if (isSelected) "Deselect ${item.name}" else "Select ${item.name}",
                tint = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}
