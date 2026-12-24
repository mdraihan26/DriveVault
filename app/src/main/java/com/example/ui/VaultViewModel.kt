package com.example.ui

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.BuildConfig
import com.example.backup.ActiveBackupProgress
import com.example.backup.BackupProgressHub
import com.example.data.drive.DriveAuthOutcome
import com.example.data.local.BackupFileRecordEntity
import com.example.data.local.BackupFileStatus
import com.example.data.local.BackupPreferences
import com.example.data.local.BackupSessionLogEntity
import com.example.data.local.WatchedFolderEntity
import com.example.data.storage.StorageBrowserItem
import com.example.data.storage.StorageScanner
import com.example.update.AppUpdateChecker
import com.example.update.AppUpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class FileStatusFilter(val label: String) {
    ALL("All"),
    BACKED_UP("Synced"),
    PENDING("Pending"),
    FAILED("Failed"),
}

sealed interface VaultUiEvent {
    data class ShowMessage(val message: String) : VaultUiEvent
    data class LaunchAuthResolution(val pendingIntent: PendingIntent) : VaultUiEvent
    data class LaunchLegacyConsent(val intent: Intent) : VaultUiEvent
    data class LaunchAccountPicker(val intent: Intent) : VaultUiEvent
    data object RequestAllFilesAccess : VaultUiEvent
    data class ShowOAuthSetupHelp(
        val statusCode: Int?,
        val message: String,
        val packageName: String,
        val sha1Fingerprint: String,
    ) : VaultUiEvent
}

data class VaultDashboardStats(
    val totalFiles: Int = 0,
    val backedUpFiles: Int = 0,
    val pendingFiles: Int = 0,
    val failedFiles: Int = 0,
    val totalBytes: Long = 0L,
    val backedUpBytes: Long = 0L,
    val enabledFolders: Int = 0,
) {
    val syncedRatio: Float
        get() = if (totalFiles <= 0) 0f else (backedUpFiles.toFloat() / totalFiles.toFloat()).coerceIn(0f, 1f)
}

class VaultViewModel(
    private val container: AppContainer,
) : ViewModel() {

    private val folderDao = container.database.watchedFolderDao()
    private val fileDao = container.database.backupFileDao()
    private val sessionDao = container.database.backupSessionDao()
    private val prefsRepo = container.preferencesRepository
    private val scanner = container.storageScanner
    private val authHelper = container.authHelper
    private val driveClient = container.driveClient
    private val notifHelper = container.notificationHelper
    private val scheduler = container.backupScheduler
    private val updateChecker = AppUpdateChecker()

    val preferences: StateFlow<BackupPreferences> = prefsRepo.preferencesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BackupPreferences())

    val watchedFolders: StateFlow<List<WatchedFolderEntity>> = folderDao.observeAllFolders()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allFiles: StateFlow<List<BackupFileRecordEntity>> = fileDao.observeAllFiles()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sessionLogs: StateFlow<List<BackupSessionLogEntity>> = sessionDao.observeRecentSessions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeProgress: StateFlow<ActiveBackupProgress> = BackupProgressHub.progress

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _statusFilter = MutableStateFlow(FileStatusFilter.ALL)
    val statusFilter: StateFlow<FileStatusFilter> = _statusFilter.asStateFlow()

    private val _categoryFilter = MutableStateFlow(FileCategory.ALL)
    val categoryFilter: StateFlow<FileCategory> = _categoryFilter.asStateFlow()

    private val _isConnectingAccount = MutableStateFlow(false)
    val isConnectingAccount: StateFlow<Boolean> = _isConnectingAccount.asStateFlow()

    private val _isScanningFolders = MutableStateFlow(false)
    val isScanningFolders: StateFlow<Boolean> = _isScanningFolders.asStateFlow()

    private val _hasNotificationPermission = MutableStateFlow(notifHelper.hasNotificationPermission())
    val hasNotificationPermission: StateFlow<Boolean> = _hasNotificationPermission.asStateFlow()

    private val _hasAllFilesAccess = MutableStateFlow(StorageScanner.hasAllFilesAccess())
    val hasAllFilesAccess: StateFlow<Boolean> = _hasAllFilesAccess.asStateFlow()

    private var pendingEntireStorageAdd = false
    private var pendingOpenBrowserAfterPermission = false

    private val _showStorageBrowser = MutableStateFlow(false)
    val showStorageBrowser: StateFlow<Boolean> = _showStorageBrowser.asStateFlow()

    private val _availableUpdate = MutableStateFlow<AppUpdateInfo?>(null)
    val availableUpdate: StateFlow<AppUpdateInfo?> = _availableUpdate.asStateFlow()

    private val _isCheckingUpdate = MutableStateFlow(false)
    val isCheckingUpdate: StateFlow<Boolean> = _isCheckingUpdate.asStateFlow()

    private var lastUpdateCheckMs: Long = 0L

    private var pendingAccountEmail: String? = null

    private val _events = MutableSharedFlow<VaultUiEvent>()
    val events: SharedFlow<VaultUiEvent> = _events.asSharedFlow()

    init {
        if (BuildConfig.GITHUB_REPO.isNotBlank()) {
            checkForUpdates(manual = false)
        }
    }

    val stats: StateFlow<VaultDashboardStats> = combine(allFiles, watchedFolders) { files, folders ->
        val backed = files.count { it.statusEnum == BackupFileStatus.BACKED_UP }
        val pending = files.count {
            it.statusEnum == BackupFileStatus.PENDING || it.statusEnum == BackupFileStatus.UPLOADING
        }
        val failed = files.count { it.statusEnum == BackupFileStatus.FAILED }
        val totalBytes = files.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val backedBytes = files.filter { it.statusEnum == BackupFileStatus.BACKED_UP }
            .sumOf { it.sizeBytes.coerceAtLeast(0L) }
        VaultDashboardStats(
            totalFiles = files.size,
            backedUpFiles = backed,
            pendingFiles = pending,
            failedFiles = failed,
            totalBytes = totalBytes,
            backedUpBytes = backedBytes,
            enabledFolders = folders.count { it.isEnabled },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VaultDashboardStats())

    val filteredFiles: StateFlow<List<BackupFileRecordEntity>> = combine(
        allFiles,
        _searchQuery,
        _statusFilter,
        _categoryFilter,
    ) { files, query, status, category ->
        val trimmed = query.trim().lowercase()
        files.filter { file ->
            val matchesStatus = when (status) {
                FileStatusFilter.ALL -> true
                FileStatusFilter.BACKED_UP -> file.statusEnum == BackupFileStatus.BACKED_UP
                FileStatusFilter.PENDING -> file.statusEnum == BackupFileStatus.PENDING || file.statusEnum == BackupFileStatus.UPLOADING
                FileStatusFilter.FAILED -> file.statusEnum == BackupFileStatus.FAILED
            }
            val matchesCategory = category == FileCategory.ALL ||
                FormatUtils.categorizeMime(file.mimeType, file.fileName) == category
            val matchesQuery = trimmed.isEmpty() ||
                file.fileName.lowercase().contains(trimmed) ||
                file.folderDisplayName.lowercase().contains(trimmed) ||
                file.relativePath.lowercase().contains(trimmed)
            matchesStatus && matchesCategory && matchesQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun refreshNotificationPermission() {
        _hasNotificationPermission.value = notifHelper.hasNotificationPermission()
    }

    fun refreshAllFilesAccess() {
        val granted = StorageScanner.hasAllFilesAccess()
        _hasAllFilesAccess.value = granted
        if (granted) {
            if (pendingEntireStorageAdd) {
                pendingEntireStorageAdd = false
                addEntireInternalStorageFolder()
            }
            if (pendingOpenBrowserAfterPermission) {
                pendingOpenBrowserAfterPermission = false
                _showStorageBrowser.value = true
            }
        }
    }

    fun openStorageBrowser() {
        if (StorageScanner.hasAllFilesAccess()) {
            _showStorageBrowser.value = true
        } else {
            pendingOpenBrowserAfterPermission = true
            viewModelScope.launch {
                _events.emit(VaultUiEvent.RequestAllFilesAccess)
            }
        }
    }

    fun dismissStorageBrowser() {
        _showStorageBrowser.value = false
    }

    fun addBrowserSelections(items: List<StorageBrowserItem>) {
        _showStorageBrowser.value = false
        if (items.isEmpty()) return
        viewModelScope.launch {
            val addedFolders = mutableListOf<WatchedFolderEntity>()
            for (item in items) {
                val uriString = if (item.isDirectory) {
                    StorageScanner.buildLocalDirUri(item.absolutePath)
                } else {
                    StorageScanner.buildLocalFileUri(item.absolutePath)
                }
                val parsedUri = Uri.parse(uriString)
                val folder = WatchedFolderEntity(
                    treeUri = uriString,
                    displayName = scanner.resolveFolderDisplayName(parsedUri),
                    relativeHint = scanner.resolveFolderHint(parsedUri),
                    isEnabled = true,
                    addedAt = System.currentTimeMillis(),
                )
                folderDao.upsertFolder(folder)
                addedFolders.add(folder)
            }

            if (addedFolders.size == 1) {
                val first = addedFolders.first()
                _events.emit(VaultUiEvent.ShowMessage("Added \"${first.displayName}\". Scanning…"))
                scanSingleFolder(first)
            } else {
                _events.emit(VaultUiEvent.ShowMessage("Added ${addedFolders.size} items. Scanning…"))
                addedFolders.forEach { scanSingleFolder(it) }
            }
            maybeAutoStartBackup()
        }
    }

    fun addSelectedContentUris(uris: List<Uri>, context: Context) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val added = mutableListOf<WatchedFolderEntity>()
            for (uri in uris) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                }
                val displayName = scanner.resolveFolderDisplayName(uri)
                val hint = scanner.resolveFolderHint(uri)
                val entry = WatchedFolderEntity(
                    treeUri = uri.toString(),
                    displayName = displayName,
                    relativeHint = hint,
                    isEnabled = true,
                    addedAt = System.currentTimeMillis(),
                )
                folderDao.upsertFolder(entry)
                added.add(entry)
            }
            if (added.size == 1) {
                _events.emit(VaultUiEvent.ShowMessage("Added \"${added.first().displayName}\"."))
                scanSingleFolder(added.first())
            } else {
                _events.emit(VaultUiEvent.ShowMessage("Added ${added.size} selected items."))
                added.forEach { scanSingleFolder(it) }
            }
            maybeAutoStartBackup()
        }
    }

    fun selectEntireInternalStorage() {
        if (StorageScanner.hasAllFilesAccess()) {
            addEntireInternalStorageFolder()
        } else {
            pendingEntireStorageAdd = true
            viewModelScope.launch {
                _events.emit(VaultUiEvent.RequestAllFilesAccess)
            }
        }
    }

    private fun addEntireInternalStorageFolder() {
        viewModelScope.launch {
            val rootPath = StorageScanner.getInternalStorageRootPath()
            val rootUri = StorageScanner.buildLocalDirUri(rootPath)
            val folder = WatchedFolderEntity(
                treeUri = rootUri,
                displayName = "Internal Storage",
                relativeHint = "Entire phone storage • All folders & files",
                isEnabled = true,
                addedAt = System.currentTimeMillis(),
            )
            folderDao.upsertFolder(folder)
            _events.emit(VaultUiEvent.ShowMessage("Added entire Internal Storage. Scanning all folders…"))
            scanSingleFolder(folder)
            maybeAutoStartBackup()
        }
    }

    private suspend fun maybeAutoStartBackup() {
        val prefs = prefsRepo.getSnapshot()
        if (prefs.isAccountConnected && prefs.autoBackupEnabled) {
            scheduler.triggerBackupNow()
            _events.emit(VaultUiEvent.ShowMessage("Fast backup started! Check notification bar for live speed."))
        }
    }

    fun setSearchQuery(value: String) {
        _searchQuery.value = value
    }

    fun setStatusFilter(filter: FileStatusFilter) {
        _statusFilter.value = filter
    }

    fun setCategoryFilter(category: FileCategory) {
        _categoryFilter.value = category
    }

    fun chooseGoogleAccount() {
        viewModelScope.launch {
            val currentEmail = prefsRepo.getSnapshot().connectedEmail
            val pickerIntent = authHelper.createGoogleAccountPickerIntent(currentEmail)
            _events.emit(VaultUiEvent.LaunchAccountPicker(pickerIntent))
        }
    }

    fun connectGoogleDrive(activity: Activity? = null, selectedEmail: String? = null) {
        if (_isConnectingAccount.value) return
        val emailToUse = selectedEmail ?: pendingAccountEmail
        pendingAccountEmail = emailToUse
        viewModelScope.launch {
            _isConnectingAccount.value = true
            handleAuthOutcome(authHelper.requestAuthorization(activity, emailToUse), activity, emailToUse)
        }
    }

    fun handleAuthActivityResult(resultCode: Int, data: Intent?, activity: Activity? = null) {
        viewModelScope.launch {
            _isConnectingAccount.value = true
            handleAuthOutcome(
                authHelper.extractResultFromIntent(resultCode, data, activity),
                activity,
                pendingAccountEmail,
            )
        }
    }

    fun handleLegacyConsentResult(resultCode: Int, activity: Activity? = null) {
        val email = pendingAccountEmail
        if (resultCode != Activity.RESULT_OK || email.isNullOrBlank()) {
            _isConnectingAccount.value = false
            viewModelScope.launch {
                _events.emit(VaultUiEvent.ShowMessage("Google Drive authorization was cancelled."))
            }
            return
        }
        viewModelScope.launch {
            _isConnectingAccount.value = true
            handleAuthOutcome(authHelper.requestTokenViaAuthUtil(email), activity, email)
        }
    }

    private suspend fun handleAuthOutcome(
        outcome: DriveAuthOutcome,
        activity: Activity?,
        emailToUse: String?,
    ) {
        when (outcome) {
            is DriveAuthOutcome.Authorized -> completeDriveConnection(outcome.accessToken, emailToUse)
            is DriveAuthOutcome.ResolutionRequired -> {
                _isConnectingAccount.value = false
                _events.emit(VaultUiEvent.LaunchAuthResolution(outcome.pendingIntent))
            }
            is DriveAuthOutcome.LegacyConsentRequired -> {
                _isConnectingAccount.value = false
                _events.emit(VaultUiEvent.LaunchLegacyConsent(outcome.intent))
            }
            is DriveAuthOutcome.Failed -> {
                _isConnectingAccount.value = false
                if (outcome.needsOAuthConfig) {
                    _events.emit(
                        VaultUiEvent.ShowOAuthSetupHelp(
                            statusCode = outcome.statusCode,
                            message = outcome.message,
                            packageName = activity?.packageName ?: "com.aistudio.drivevault.kqrvmx",
                            sha1Fingerprint = authHelper.getSigningSha1Fingerprint(),
                        ),
                    )
                } else {
                    _events.emit(VaultUiEvent.ShowMessage(outcome.message))
                }
            }
        }
    }

    private suspend fun completeDriveConnection(accessToken: String, chosenEmail: String?) {
        // Primary call uses only drive.file scope — returns user profile AND Drive storage quota!
        val aboutResult = runCatching { driveClient.fetchAboutInfo(accessToken) }.getOrNull()
        val userInfo = if (aboutResult?.first == null) {
            runCatching { driveClient.fetchUserInfo(accessToken) }.getOrNull()
        } else {
            null
        }

        val email = chosenEmail?.takeIf { it.contains("@") }
            ?: aboutResult?.first?.email?.takeIf { it.isNotBlank() }
            ?: userInfo?.email?.takeIf { it.isNotBlank() }
            ?: "Google Drive Connected"
        val name = aboutResult?.first?.name ?: userInfo?.name
        val photoUrl = aboutResult?.first?.photoUrl ?: userInfo?.photoUrl

        if (aboutResult == null && userInfo == null) {
            authHelper.clearCachedToken(accessToken)
            _isConnectingAccount.value = false
            _events.emit(
                VaultUiEvent.ShowMessage(
                    "Could not reach Google Drive API. Verify Google Drive API is enabled and try again.",
                ),
            )
            return
        }

        val prevEmail = prefsRepo.getSnapshot().connectedEmail
        if (!prevEmail.isNullOrBlank() && prevEmail != email) {
            driveClient.clearFolderCache()
            prefsRepo.setDriveRootFolderId(null)
        }

        prefsRepo.saveConnectedAccount(email = email, name = name, photoUrl = photoUrl)
        aboutResult?.second?.let { quota ->
            prefsRepo.saveQuota(quota.usedBytes, quota.limitBytes)
        }
        val updated = prefsRepo.getSnapshot()
        scheduler.applySchedule(updated)
        pendingAccountEmail = null
        _isConnectingAccount.value = false
        _events.emit(VaultUiEvent.ShowMessage("Connected to Google Drive ($email)"))
    }

    fun disconnectGoogleDrive() {
        viewModelScope.launch {
            pendingAccountEmail = null
            authHelper.clearCachedToken()
            driveClient.clearFolderCache()
            prefsRepo.clearConnectedAccount()
            val updated = prefsRepo.getSnapshot()
            scheduler.applySchedule(updated)
            _events.emit(VaultUiEvent.ShowMessage("Google Drive disconnected."))
        }
    }

    fun addStorageFolder(treeUri: Uri, context: Context) {
        viewModelScope.launch {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(treeUri, flags)
            }
            val displayName = scanner.resolveFolderDisplayName(treeUri)
            val hint = scanner.resolveFolderHint(treeUri)
            val folder = WatchedFolderEntity(
                treeUri = treeUri.toString(),
                displayName = displayName,
                relativeHint = hint,
                isEnabled = true,
                addedAt = System.currentTimeMillis(),
            )
            folderDao.upsertFolder(folder)
            _events.emit(VaultUiEvent.ShowMessage("Added \"$displayName\". Scanning files…"))
            scanSingleFolder(folder)
            maybeAutoStartBackup()
        }
    }

    fun toggleFolderEnabled(folder: WatchedFolderEntity, enabled: Boolean) {
        viewModelScope.launch {
            folderDao.setFolderEnabled(folder.treeUri, enabled)
        }
    }

    fun removeFolder(folder: WatchedFolderEntity, context: Context) {
        viewModelScope.launch {
            runCatching {
                context.contentResolver.releasePersistableUriPermission(
                    Uri.parse(folder.treeUri),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
            fileDao.deleteFilesForFolder(folder.treeUri)
            folderDao.deleteFolder(folder.treeUri)
            _events.emit(VaultUiEvent.ShowMessage("Removed \"${folder.displayName}\" from backup."))
        }
    }

    fun scanFolder(folder: WatchedFolderEntity) {
        viewModelScope.launch {
            scanSingleFolder(folder)
        }
    }

    private suspend fun scanSingleFolder(folder: WatchedFolderEntity) {
        _isScanningFolders.value = true
        withContext(Dispatchers.IO) {
            runCatching {
                val scanned = scanner.scanFolder(Uri.parse(folder.treeUri), folder.displayName)
                val existingMap = fileDao.getFilesForFolder(folder.treeUri).associateBy { it.localKey }
                val upserts = scanned.map { item ->
                    val existing = existingMap[item.localKey]
                    val unchanged = existing != null &&
                        existing.statusEnum == BackupFileStatus.BACKED_UP &&
                        existing.sizeBytes == item.sizeBytes &&
                        existing.lastModified == item.lastModified
                    if (unchanged) {
                        existing
                    } else {
                        BackupFileRecordEntity(
                            localKey = item.localKey,
                            folderUri = item.folderUri,
                            documentUri = item.documentUri,
                            fileName = item.fileName,
                            relativePath = item.relativePath,
                            folderDisplayName = item.folderDisplayName,
                            mimeType = item.mimeType,
                            sizeBytes = item.sizeBytes,
                            lastModified = item.lastModified,
                            status = existing?.status?.takeIf { it == BackupFileStatus.SKIPPED.name }
                                ?: BackupFileStatus.PENDING.name,
                            driveFileId = existing?.driveFileId,
                            driveWebViewLink = existing?.driveWebViewLink,
                            retryCount = existing?.retryCount ?: 0,
                        )
                    }
                }
                if (upserts.isNotEmpty()) fileDao.upsertFiles(upserts)
                val total = fileDao.countFilesForFolder(folder.treeUri)
                val backed = fileDao.countBackedUpForFolder(folder.treeUri)
                val size = fileDao.sumSizeForFolder(folder.treeUri)
                folderDao.updateFolder(
                    folder.copy(
                        lastScannedAt = System.currentTimeMillis(),
                        totalFiles = total,
                        backedUpFiles = backed,
                        totalSizeBytes = size,
                    ),
                )
                _events.emit(VaultUiEvent.ShowMessage("Indexed ${scanned.size} files in \"${folder.displayName}\"."))
            }.onFailure {
                _events.emit(VaultUiEvent.ShowMessage("Could not read \"${folder.displayName}\". Re-add the folder if permissions expired."))
            }
        }
        _isScanningFolders.value = false
    }

    fun startBackupNow(onlyFolderUri: String? = null) {
        viewModelScope.launch {
            val folders = folderDao.getEnabledFolders()
            if (folders.isEmpty() && onlyFolderUri == null) {
                _events.emit(VaultUiEvent.ShowMessage("Add at least one internal storage folder first."))
                return@launch
            }
            val prefs = prefsRepo.getSnapshot()
            if (!prefs.isAccountConnected) {
                _events.emit(VaultUiEvent.ShowMessage("Connect your Google Drive account to start backing up."))
                return@launch
            }
            scheduler.triggerBackupNow(onlyFolderUri)
            _events.emit(VaultUiEvent.ShowMessage("Backup started. Check the notification bar for live progress."))
        }
    }

    fun cancelBackup() {
        viewModelScope.launch {
            scheduler.cancelActiveBackup(prefsRepo.getSnapshot())
            BackupProgressHub.resetToIdle()
            _events.emit(VaultUiEvent.ShowMessage("Cancelling backup…"))
        }
    }

    fun retryFile(record: BackupFileRecordEntity) {
        viewModelScope.launch {
            fileDao.resetToPending(record.localKey)
            startBackupNow(record.folderUri)
        }
    }

    fun updateAutoBackupEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAutoBackupEnabled(enabled)
            scheduler.applySchedule(prefsRepo.getSnapshot())
            val msg = if (enabled) "Automatic backup enabled." else "Automatic backup paused."
            _events.emit(VaultUiEvent.ShowMessage(msg))
        }
    }

    fun updateIntervalMinutes(minutes: Int) {
        viewModelScope.launch {
            prefsRepo.setIntervalMinutes(minutes)
            scheduler.applySchedule(prefsRepo.getSnapshot())
        }
    }

    fun updateWifiOnly(wifiOnly: Boolean) {
        viewModelScope.launch {
            prefsRepo.setWifiOnly(wifiOnly)
            scheduler.applySchedule(prefsRepo.getSnapshot())
        }
    }

    fun updateChargingOnly(chargingOnly: Boolean) {
        viewModelScope.launch {
            prefsRepo.setChargingOnly(chargingOnly)
            scheduler.applySchedule(prefsRepo.getSnapshot())
        }
    }

    fun updateBatteryNotLow(batteryNotLow: Boolean) {
        viewModelScope.launch {
            prefsRepo.setBatteryNotLow(batteryNotLow)
            scheduler.applySchedule(prefsRepo.getSnapshot())
        }
    }

    fun updateSkipLargeFilesMb(limitMb: Int) {
        viewModelScope.launch {
            prefsRepo.setSkipLargeFilesMb(limitMb)
        }
    }

    fun updateDriveRootFolderName(name: String) {
        viewModelScope.launch {
            driveClient.clearFolderCache()
            prefsRepo.setDriveRootFolderName(name)
            _events.emit(VaultUiEvent.ShowMessage("Backup folder set to \"${name.trim().ifBlank { "DriveVault Backup" }}\"."))
        }
    }

    fun sendTestNotification() {
        viewModelScope.launch {
            if (!notifHelper.hasNotificationPermission()) {
                _events.emit(VaultUiEvent.ShowMessage("Enable notifications first to receive backup alerts."))
                return@launch
            }
            notifHelper.postTestNotification()
            _events.emit(VaultUiEvent.ShowMessage("Test notification sent."))
        }
    }

    fun checkForUpdatesIfStale(minIntervalMs: Long = 5 * 60 * 1000L) {
        if (BuildConfig.GITHUB_REPO.isBlank() || _availableUpdate.value != null) return
        val now = System.currentTimeMillis()
        if (now - lastUpdateCheckMs >= minIntervalMs) {
            checkForUpdates(manual = false)
        }
    }

    fun checkForUpdates(manual: Boolean = true) {
        if (_isCheckingUpdate.value) return
        val repo = BuildConfig.GITHUB_REPO
        if (repo.isBlank()) {
            if (manual) {
                viewModelScope.launch {
                    _events.emit(
                        VaultUiEvent.ShowMessage(
                            "Updates check works automatically in builds published from GitHub Actions.",
                        ),
                    )
                }
            }
            return
        }
        viewModelScope.launch {
            _isCheckingUpdate.value = true
            lastUpdateCheckMs = System.currentTimeMillis()
            val update = updateChecker.checkLatestRelease(repo, BuildConfig.VERSION_NAME)
            _availableUpdate.value = update
            _isCheckingUpdate.value = false
            if (update != null) {
                notifHelper.postUpdateAvailableNotification(update.versionName, update.downloadUrl)
                if (manual) {
                    _events.emit(VaultUiEvent.ShowMessage("New update v${update.versionName} available!"))
                }
            } else if (manual) {
                _events.emit(VaultUiEvent.ShowMessage("You're on the latest version (v${BuildConfig.VERSION_NAME})."))
            }
        }
    }

    fun dismissUpdateBanner() {
        _availableUpdate.value = null
    }

    fun clearLocalIndex() {
        viewModelScope.launch {
            fileDao.clearAll()
            sessionDao.clearAll()
            folderDao.getAllFolders().forEach { folder ->
                folderDao.updateFolder(
                    folder.copy(totalFiles = 0, backedUpFiles = 0, totalSizeBytes = 0L, lastScannedAt = 0L),
                )
            }
            _events.emit(VaultUiEvent.ShowMessage("Local backup index cleared. Drive files are untouched."))
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return VaultViewModel(container) as T
        }
    }
}
