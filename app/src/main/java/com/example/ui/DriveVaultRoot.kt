package com.example.ui

import android.Manifest
import android.accounts.AccountManager
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.data.storage.StorageScanner
import com.example.ui.components.StorageBrowserDialog
import com.example.ui.screens.FilesScreen
import com.example.ui.screens.FoldersScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.JetBrainsMono
import com.example.update.AppUpdateInfo
import kotlinx.coroutines.launch

private enum class VaultTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
) {
    HOME(R.string.nav_home, Icons.Rounded.Home, Icons.Outlined.Home, "nav_home"),
    FOLDERS(R.string.nav_folders, Icons.Rounded.Folder, Icons.Outlined.Folder, "nav_folders"),
    FILES(R.string.nav_files, Icons.Rounded.CloudDone, Icons.Outlined.CloudQueue, "nav_files"),
    SETTINGS(R.string.nav_settings, Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DriveVaultRoot(
    viewModel: VaultViewModel,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var currentTab by rememberSaveable { mutableStateOf(VaultTab.HOME) }
    var oauthHelpEvent by remember { mutableStateOf<VaultUiEvent.ShowOAuthSetupHelp?>(null) }
    var showAddPickerSheet by remember { mutableStateOf(false) }

    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val folders by viewModel.watchedFolders.collectAsStateWithLifecycle()
    val filteredFiles by viewModel.filteredFiles.collectAsStateWithLifecycle()
    val sessions by viewModel.sessionLogs.collectAsStateWithLifecycle()
    val stats by viewModel.stats.collectAsStateWithLifecycle()
    val activeProgress by viewModel.activeProgress.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val statusFilter by viewModel.statusFilter.collectAsStateWithLifecycle()
    val categoryFilter by viewModel.categoryFilter.collectAsStateWithLifecycle()
    val isConnectingAccount by viewModel.isConnectingAccount.collectAsStateWithLifecycle()
    val isScanningFolders by viewModel.isScanningFolders.collectAsStateWithLifecycle()
    val hasNotificationPermission by viewModel.hasNotificationPermission.collectAsStateWithLifecycle()
    val hasAllFilesAccess by viewModel.hasAllFilesAccess.collectAsStateWithLifecycle()
    val showStorageBrowser by viewModel.showStorageBrowser.collectAsStateWithLifecycle()
    val availableUpdate by viewModel.availableUpdate.collectAsStateWithLifecycle()
    val isCheckingUpdate by viewModel.isCheckingUpdate.collectAsStateWithLifecycle()

    // SAF single/multi file picker — works immediately without All Files Access
    val pickFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addSelectedContentUris(uris, context)
            currentTab = VaultTab.FOLDERS
        }
    }

    // Zero-permission Android Photo Picker for individual or multiple photos/videos
    val pickPhotosLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.addSelectedContentUris(uris, context)
            currentTab = VaultTab.FOLDERS
        }
    }

    // SAF OpenDocumentTree launcher (kept as optional fallback inside the sheet)
    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            viewModel.addStorageFolder(uri, context)
            currentTab = VaultTab.FOLDERS
        }
    }

    // Android 13+ runtime POST_NOTIFICATIONS launcher
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.refreshNotificationPermission()
    }

    // Google Identity AuthorizationClient resolution launcher
    val authResolutionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        viewModel.handleAuthActivityResult(result.resultCode, result.data, activity)
    }

    // Native Google Account Picker launcher — lets user pick ANY Gmail account on the phone
    val accountPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val selectedEmail = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)
            if (!selectedEmail.isNullOrBlank()) {
                viewModel.connectGoogleDrive(activity, selectedEmail)
            }
        }
    }

    // GoogleAuthUtil fallback consent launcher (handles devices where AuthorizationClient returns code 8)
    val legacyConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        viewModel.handleLegacyConsentResult(result.resultCode, activity)
    }

    val requestNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.refreshNotificationPermission()
        }
    }

    // Re-check permissions & updates when returning from system settings or browser
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.refreshNotificationPermission()
            viewModel.refreshAllFilesAccess()
            viewModel.checkForUpdatesIfStale()
        }
    }

    // Collect one-shot UI events (snackbars, OAuth resolution dialog, and setup guide)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is VaultUiEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
                is VaultUiEvent.LaunchAuthResolution -> {
                    runCatching {
                        authResolutionLauncher.launch(
                            IntentSenderRequest.Builder(event.pendingIntent.intentSender).build(),
                        )
                    }.onFailure {
                        snackbarHostState.showSnackbar("Unable to launch Google Drive authorization.")
                    }
                }
                is VaultUiEvent.LaunchLegacyConsent -> {
                    runCatching {
                        legacyConsentLauncher.launch(event.intent)
                    }.onFailure {
                        snackbarHostState.showSnackbar("Unable to launch Google Drive consent screen.")
                    }
                }
                is VaultUiEvent.LaunchAccountPicker -> {
                    runCatching {
                        accountPickerLauncher.launch(event.intent)
                    }.onFailure {
                        // Fallback directly to Google Identity AuthorizationClient if picker unavailable
                        viewModel.connectGoogleDrive(activity)
                    }
                }
                is VaultUiEvent.RequestAllFilesAccess -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val appSettings = Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${context.packageName}"),
                        )
                        val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                        runCatching {
                            context.startActivity(appSettings)
                        }.recoverCatching {
                            context.startActivity(fallback)
                        }.onFailure {
                            snackbarHostState.showSnackbar("Open Settings → Apps → DriveVault → All files access.")
                        }
                    } else {
                        snackbarHostState.showSnackbar("Use Add Folder to choose storage directories on this Android version.")
                    }
                }
                is VaultUiEvent.ShowOAuthSetupHelp -> {
                    oauthHelpEvent = event
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 840.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp,
                    ) {
                        VaultTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes),
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                }
            },
            floatingActionButton = {
                if (currentTab == VaultTab.FOLDERS) {
                    FloatingActionButton(
                        onClick = { showAddPickerSheet = true },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.testTag("fab_add_folder"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CreateNewFolder,
                            contentDescription = stringResource(R.string.cd_add_folder),
                        )
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
                    ) {
                        VaultTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes),
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag),
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (currentTab) {
                        VaultTab.HOME -> HomeScreen(
                            prefs = prefs,
                            stats = stats,
                            activeProgress = activeProgress,
                            latestSession = sessions.firstOrNull(),
                            folderCount = folders.size,
                            hasNotificationPermission = hasNotificationPermission,
                            isConnectingAccount = isConnectingAccount,
                            availableUpdate = availableUpdate,
                            onDownloadUpdate = { url ->
                                if (url.startsWith("https://")) {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                    }
                                }
                            },
                            onDismissUpdate = { /* Mandatory update cannot be dismissed */ },
                            onBackUpNow = { viewModel.startBackupNow() },
                            onCancelBackup = { viewModel.cancelBackup() },
                            onConnectDrive = { viewModel.chooseGoogleAccount() },
                            onAddFolder = { showAddPickerSheet = true },
                            onRequestNotifications = requestNotifications,
                            onOpenFoldersTab = { currentTab = VaultTab.FOLDERS },
                            onOpenFilesTab = { filter ->
                                viewModel.setStatusFilter(filter)
                                currentTab = VaultTab.FILES
                            },
                            onOpenSettingsTab = { currentTab = VaultTab.SETTINGS },
                        )

                        VaultTab.FOLDERS -> FoldersScreen(
                            folders = folders,
                            isScanning = isScanningFolders,
                            hasAllFilesAccess = hasAllFilesAccess,
                            hasEntireStorageSelected = folders.any {
                                StorageScanner.isEntireStorageUri(it.treeUri)
                            },
                            onSelectEntireStorage = { viewModel.selectEntireInternalStorage() },
                            onAddFolder = { showAddPickerSheet = true },
                            onToggleFolder = { folder, enabled -> viewModel.toggleFolderEnabled(folder, enabled) },
                            onScanFolder = { folder -> viewModel.scanFolder(folder) },
                            onBackUpFolderNow = { folder -> viewModel.startBackupNow(folder.treeUri) },
                            onRemoveFolder = { folder -> viewModel.removeFolder(folder, context) },
                        )

                        VaultTab.FILES -> FilesScreen(
                            files = filteredFiles,
                            sessions = sessions,
                            searchQuery = searchQuery,
                            statusFilter = statusFilter,
                            categoryFilter = categoryFilter,
                            onSearchChange = viewModel::setSearchQuery,
                            onStatusFilterChange = viewModel::setStatusFilter,
                            onCategoryFilterChange = viewModel::setCategoryFilter,
                            onRetryFile = viewModel::retryFile,
                        )

                        VaultTab.SETTINGS -> SettingsScreen(
                            prefs = prefs,
                            isConnectingAccount = isConnectingAccount,
                            hasNotificationPermission = hasNotificationPermission,
                            isCheckingUpdate = isCheckingUpdate,
                            onCheckForUpdates = { viewModel.checkForUpdates(manual = true) },
                            onConnectDrive = { viewModel.chooseGoogleAccount() },
                            onDisconnectDrive = { viewModel.disconnectGoogleDrive() },
                            onAutoBackupToggle = viewModel::updateAutoBackupEnabled,
                            onIntervalSelect = viewModel::updateIntervalMinutes,
                            onWifiOnlyToggle = viewModel::updateWifiOnly,
                            onChargingOnlyToggle = viewModel::updateChargingOnly,
                            onBatteryNotLowToggle = viewModel::updateBatteryNotLow,
                            onSkipLargeLimitSelect = viewModel::updateSkipLargeFilesMb,
                            onDriveFolderNameSave = viewModel::updateDriveRootFolderName,
                            onRequestNotifications = requestNotifications,
                            onSendTestNotification = viewModel::sendTestNotification,
                            onClearLocalIndex = viewModel::clearLocalIndex,
                        )
                    }
                }
            }
        }
    }

    oauthHelpEvent?.let { help ->
        AlertDialog(
            onDismissRequest = { oauthHelpEvent = null },
            title = {
                Text(
                    text = "Google Drive OAuth Setup Needed",
                    style = MaterialTheme.typography.titleLarge,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = buildString {
                            append(help.message)
                            if (help.statusCode != null) append(" (Code ${help.statusCode})")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "Register an Android OAuth 2.0 Client ID in Google Cloud Console using these exact values:",
                        style = MaterialTheme.typography.labelMedium,
                    )
                    CopyableValueBox(
                        label = "Package name",
                        value = help.packageName,
                        onCopy = {
                            context.copyToClipboard("DriveVault package name", help.packageName)
                            scope.launch { snackbarHostState.showSnackbar("Package name copied.") }
                        },
                    )
                    CopyableValueBox(
                        label = "SHA-1 fingerprint",
                        value = help.sha1Fingerprint,
                        onCopy = {
                            context.copyToClipboard("DriveVault SHA-1", help.sha1Fingerprint)
                            scope.launch { snackbarHostState.showSnackbar("SHA-1 fingerprint copied.") }
                        },
                    )
                    Text(
                        text = "To let ALL Gmail accounts sign in without Testing mode, publish your OAuth Consent Screen to 'In production' inside Google Cloud Console (APIs & Services → OAuth consent screen).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    oauthHelpEvent = null
                    viewModel.connectGoogleDrive(activity)
                }) {
                    Text("Retry")
                }
            },
            dismissButton = {
                TextButton(onClick = { oauthHelpEvent = null }) {
                    Text("Close")
                }
            },
        )
    }

    // Add-to-backup chooser sheet: Unrestricted In-App Browser, Photo Picker, File Picker, or System Picker
    if (showAddPickerSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showAddPickerSheet = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Add to Google Drive Backup",
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    text = "Select any folder (including Download & root), or pick specific photos and files by name.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                AddPickerOptionRow(
                    icon = Icons.Rounded.FolderOpen,
                    title = "Browse Folders, Photos & Files",
                    subtitle = if (hasAllFilesAccess) {
                        "Pick Download, Internal Storage, subfolders, or any file/photo"
                    } else {
                        "Grant All Files Access once • No \"Can't use this folder\" block"
                    },
                    highlighted = true,
                    onClick = {
                        showAddPickerSheet = false
                        currentTab = VaultTab.FOLDERS
                        viewModel.openStorageBrowser()
                    },
                )
                AddPickerOptionRow(
                    icon = Icons.Rounded.Image,
                    title = "Pick Photos & Videos",
                    subtitle = "Choose specific photos or videos from your gallery",
                    onClick = {
                        showAddPickerSheet = false
                        pickPhotosLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                        )
                    },
                )
                AddPickerOptionRow(
                    icon = Icons.Rounded.Description,
                    title = "Pick Files (PDF, Docs, ZIP…)",
                    subtitle = "Choose one or more individual files with exact names",
                    onClick = {
                        showAddPickerSheet = false
                        pickFilesLauncher.launch(arrayOf("*/*"))
                    },
                )
                AddPickerOptionRow(
                    icon = Icons.Rounded.Folder,
                    title = "System Folder Picker",
                    subtitle = "Standard Android picker (may block root & Download)",
                    onClick = {
                        showAddPickerSheet = false
                        folderPickerLauncher.launch(null)
                    },
                )
                Spacer(modifier = Modifier.padding(bottom = 12.dp))
            }
        }
    }

    // Unrestricted in-app storage browser (select ANY folder, subfolder, photo, or file)
    if (showStorageBrowser) {
        StorageBrowserDialog(
            onDismiss = { viewModel.dismissStorageBrowser() },
            onConfirmSelection = { selectedItems ->
                viewModel.addBrowserSelections(selectedItems)
                currentTab = VaultTab.FOLDERS
            },
        )
    }

    // Mandatory Force Update gate — user must either update or quit the app
    availableUpdate?.let { update ->
        BackHandler(enabled = true) {
            // System Back is intentionally disabled until user updates or taps Quit
        }
        ForceUpdateDialog(
            update = update,
            currentVersion = BuildConfig.VERSION_NAME,
            onUpdateNow = {
                if (update.downloadUrl.startsWith("https://")) {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.downloadUrl)))
                    }
                }
            },
            onQuitApp = {
                activity?.finishAndRemoveTask() ?: activity?.finishAffinity()
            },
        )
    }
}

@Composable
private fun AddPickerOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (highlighted) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = if (highlighted) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = if (highlighted) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (highlighted) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
private fun ForceUpdateDialog(
    update: AppUpdateInfo,
    currentVersion: String,
    onUpdateNow: () -> Unit,
    onQuitApp: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { /* Non-dismissable mandatory update */ },
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
        icon = {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = stringResource(R.string.cd_update_required),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(30.dp),
                )
            }
        },
        title = {
            Text(
                text = stringResource(R.string.update_required_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.update_required_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column {
                            Text(
                                text = "Installed",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = "v$currentVersion",
                                style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMono),
                            )
                        }
                        Text(
                            text = "→",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "Latest",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "v${update.versionName}",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontFamily = JetBrainsMono,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                if (update.releaseNotes.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = update.releaseNotes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.update_required_conflict_tip),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onUpdateNow,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("force_update_now_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.update_action_now))
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onQuitApp,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("force_update_quit_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ExitToApp,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.update_action_quit))
            }
        },
    )
}

@Composable
private fun CopyableValueBox(
    label: String,
    value: String,
    onCopy: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = "Copy $label",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun Context.copyToClipboard(label: String, text: String) {
    val manager = getSystemService(ClipboardManager::class.java) ?: return
    manager.setPrimaryClip(ClipData.newPlainText(label, text))
}

