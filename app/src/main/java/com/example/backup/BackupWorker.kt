package com.example.backup

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.DriveVaultApp
import com.example.R
import com.example.data.drive.DriveUnauthorizedException
import com.example.data.local.BackupFileRecordEntity
import com.example.data.local.BackupFileStatus
import com.example.data.local.BackupSessionLogEntity
import com.example.data.local.BackupSessionStatus
import com.example.data.local.BackupTrigger
import com.example.ui.FormatUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

class BackupWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_TRIGGER = "backup_trigger"
        const val KEY_ONLY_FOLDER_URI = "only_folder_uri"
        private const val TAG = "BackupWorker"
        private const val NOTIFICATION_THROTTLE_MS = 350L
    }

    override suspend fun doWork(): Result {
        val container = (applicationContext as DriveVaultApp).container
        val notifHelper = container.notificationHelper
        val folderDao = container.database.watchedFolderDao()
        val fileDao = container.database.backupFileDao()
        val sessionDao = container.database.backupSessionDao()
        val prefsRepo = container.preferencesRepository
        val driveClient = container.driveClient
        val authHelper = container.authHelper
        val scanner = container.storageScanner

        val triggerName = inputData.getString(KEY_TRIGGER) ?: BackupTrigger.AUTO.name
        val onlyFolderUri = inputData.getString(KEY_ONLY_FOLDER_URI)
        val startedAt = System.currentTimeMillis()
        val startElapsed = SystemClock.elapsedRealtime()

        // Immediately promote to Foreground Service so Android shows ongoing progress notification
        runCatching {
            setForeground(
                notifHelper.buildForegroundInfo(
                    workId = id,
                    title = applicationContext.getString(R.string.notif_title_scanning),
                    contentText = "Preparing internal storage folders…",
                    progressPercent = 0,
                    indeterminate = true,
                ),
            )
        }.onFailure {
            Log.w(TAG, "Foreground promotion note: ${it.javaClass.simpleName}")
        }

        val sessionId = sessionDao.insertSession(
            BackupSessionLogEntity(
                startedAt = startedAt,
                trigger = triggerName,
                status = BackupSessionStatus.RUNNING.name,
                summary = "Scanning folders…",
            ),
        )

        BackupProgressHub.update(
            ActiveBackupProgress(
                phase = BackupPhase.SCANNING,
                isRunning = true,
                statusMessage = "Scanning internal storage folders…",
            ),
        )

        var filesScanned = 0
        var filesUploaded = 0
        var filesSkipped = 0
        var filesFailed = 0
        var bytesUploaded = 0L

        try {
            // Reset any previously interrupted uploading state
            fileDao.resetStuckUploading()

            val prefs = prefsRepo.getSnapshot()
            val folders = if (!onlyFolderUri.isNullOrBlank()) {
                listOfNotNull(folderDao.getFolderByUri(onlyFolderUri))
            } else {
                folderDao.getEnabledFolders()
            }

            if (folders.isEmpty()) {
                val msg = "No storage folders added yet."
                finishSession(
                    sessionDao = sessionDao,
                    sessionId = sessionId,
                    startedAt = startedAt,
                    trigger = triggerName,
                    status = BackupSessionStatus.COMPLETED,
                    scanned = 0,
                    uploaded = 0,
                    skipped = 0,
                    failed = 0,
                    bytes = 0L,
                    summary = msg,
                )
                BackupProgressHub.update(
                    ActiveBackupProgress(
                        phase = BackupPhase.COMPLETED,
                        isRunning = false,
                        statusMessage = msg,
                    ),
                )
                return Result.success()
            }

            // 1. Scan all enabled internal storage folders via SAF
            val maxSizeLimitBytes = if (prefs.skipLargeFilesMb > 0) {
                prefs.skipLargeFilesMb.toLong() * 1024L * 1024L
            } else {
                Long.MAX_VALUE
            }

            val uploadQueue = mutableListOf<BackupFileRecordEntity>()
            for (folder in folders) {
                coroutineContext.ensureActive()
                notifHelper.updateProgressNotification(
                    workId = id,
                    title = applicationContext.getString(R.string.notif_title_scanning),
                    contentText = "Scanning ${folder.displayName}…",
                    progressPercent = 0,
                    indeterminate = true,
                )
                BackupProgressHub.update(
                    ActiveBackupProgress(
                        phase = BackupPhase.SCANNING,
                        isRunning = true,
                        currentFolderName = folder.displayName,
                        statusMessage = "Scanning ${folder.displayName}…",
                    ),
                )

                val scanned = scanner.scanFolder(Uri.parse(folder.treeUri), folder.displayName)
                filesScanned += scanned.size

                val existingMap = fileDao.getFilesForFolder(folder.treeUri).associateBy { it.localKey }
                val upserts = mutableListOf<BackupFileRecordEntity>()

                for (item in scanned) {
                    val existing = existingMap[item.localKey]
                    val unchangedSynced = existing != null &&
                        existing.statusEnum == BackupFileStatus.BACKED_UP &&
                        existing.sizeBytes == item.sizeBytes &&
                        existing.lastModified == item.lastModified &&
                        !existing.driveFileId.isNullOrBlank()

                    if (unchangedSynced) {
                        filesSkipped++
                        continue
                    }

                    if (item.sizeBytes > maxSizeLimitBytes) {
                        filesSkipped++
                        upserts.add(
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
                                status = BackupFileStatus.SKIPPED.name,
                                errorMessage = "Exceeds size limit (${prefs.skipLargeFilesMb} MB)",
                            ),
                        )
                        continue
                    }

                    val record = BackupFileRecordEntity(
                        localKey = item.localKey,
                        folderUri = item.folderUri,
                        documentUri = item.documentUri,
                        fileName = item.fileName,
                        relativePath = item.relativePath,
                        folderDisplayName = item.folderDisplayName,
                        mimeType = item.mimeType,
                        sizeBytes = item.sizeBytes,
                        lastModified = item.lastModified,
                        status = BackupFileStatus.PENDING.name,
                        driveFileId = existing?.driveFileId,
                        driveWebViewLink = existing?.driveWebViewLink,
                        retryCount = existing?.retryCount ?: 0,
                    )
                    upserts.add(record)
                    uploadQueue.add(record)
                }

                if (upserts.isNotEmpty()) {
                    fileDao.upsertFiles(upserts)
                }

                val folderTotal = fileDao.countFilesForFolder(folder.treeUri)
                val folderBackedUp = fileDao.countBackedUpForFolder(folder.treeUri)
                val folderBytes = fileDao.sumSizeForFolder(folder.treeUri)
                folderDao.updateFolder(
                    folder.copy(
                        lastScannedAt = System.currentTimeMillis(),
                        totalFiles = folderTotal,
                        backedUpFiles = folderBackedUp,
                        totalSizeBytes = folderBytes,
                    ),
                )
            }

            if (uploadQueue.isEmpty()) {
                val msg = applicationContext.getString(R.string.notif_text_up_to_date, filesSkipped)
                prefsRepo.saveLastBackupResult(System.currentTimeMillis(), msg)
                finishSession(
                    sessionDao = sessionDao,
                    sessionId = sessionId,
                    startedAt = startedAt,
                    trigger = triggerName,
                    status = BackupSessionStatus.COMPLETED,
                    scanned = filesScanned,
                    uploaded = 0,
                    skipped = filesSkipped,
                    failed = 0,
                    bytes = 0L,
                    summary = msg,
                )
                BackupProgressHub.update(
                    ActiveBackupProgress(
                        phase = BackupPhase.COMPLETED,
                        isRunning = false,
                        skippedFiles = filesSkipped,
                        statusMessage = msg,
                    ),
                )
                if (triggerName == BackupTrigger.MANUAL.name) {
                    notifHelper.postCompletionNotification(
                        title = applicationContext.getString(R.string.notif_title_complete),
                        message = msg,
                    )
                }
                return Result.success()
            }

            // 2. Obtain fresh Google Drive OAuth token silently for the selected Gmail account
            val initialToken = authHelper.getSilentAccessToken(prefs.connectedEmail)
            if (initialToken.isNullOrBlank()) {
                val msg = "Google Drive authorization needed. Open DriveVault to reconnect."
                finishSession(
                    sessionDao = sessionDao,
                    sessionId = sessionId,
                    startedAt = startedAt,
                    trigger = triggerName,
                    status = BackupSessionStatus.FAILED,
                    scanned = filesScanned,
                    uploaded = 0,
                    skipped = filesSkipped,
                    failed = uploadQueue.size,
                    bytes = 0L,
                    summary = msg,
                )
                BackupProgressHub.update(
                    ActiveBackupProgress(
                        phase = BackupPhase.FAILED,
                        isRunning = false,
                        statusMessage = msg,
                    ),
                )
                notifHelper.postAuthRequiredNotification()
                return Result.failure()
            }
            var accessToken: String = initialToken

            // 3. Ensure root DriveVault folder exists in Google Drive
            val rootFolderId = try {
                val id = driveClient.findOrCreateFolder(accessToken, prefs.driveRootFolderName, null)
                prefsRepo.setDriveRootFolderId(id)
                id
            } catch (e: DriveUnauthorizedException) {
                authHelper.clearCachedToken(accessToken)
                notifHelper.postAuthRequiredNotification()
                val msg = "Google Drive session expired. Please reconnect."
                finishSession(
                    sessionDao = sessionDao,
                    sessionId = sessionId,
                    startedAt = startedAt,
                    trigger = triggerName,
                    status = BackupSessionStatus.FAILED,
                    scanned = filesScanned,
                    uploaded = 0,
                    skipped = filesSkipped,
                    failed = uploadQueue.size,
                    bytes = 0L,
                    summary = msg,
                )
                BackupProgressHub.update(
                    ActiveBackupProgress(
                        phase = BackupPhase.FAILED,
                        isRunning = false,
                        statusMessage = msg,
                    ),
                )
                return Result.failure()
            }

            val totalPlannedBytes = uploadQueue.sumOf { it.sizeBytes.coerceAtLeast(1L) }
            val totalToUpload = uploadQueue.size
            var lastNotifTime = 0L

            // 4. Upload every queued file to Google Drive with live progress notification
            for ((index, record) in uploadQueue.withIndex()) {
                coroutineContext.ensureActive()

                val fileIndex = index + 1
                fileDao.updateStatus(record.localKey, BackupFileStatus.UPLOADING.name, null)

                val percentStart = if (totalPlannedBytes > 0L) {
                    ((bytesUploaded.toFloat() / totalPlannedBytes.toFloat()) * 100f).toInt().coerceIn(0, 99)
                } else {
                    ((index.toFloat() / totalToUpload.toFloat()) * 100f).toInt().coerceIn(0, 99)
                }

                notifHelper.updateProgressNotification(
                    workId = id,
                    title = applicationContext.getString(R.string.notif_title_backing_up, fileIndex, totalToUpload),
                    contentText = "${record.fileName} • ${FormatUtils.formatBytes(record.sizeBytes)}",
                    progressPercent = percentStart,
                    indeterminate = false,
                )

                try {
                    val parentDriveId = driveClient.ensureFolderHierarchy(
                        accessToken = accessToken,
                        rootFolderId = rootFolderId,
                        folderDisplayName = record.folderDisplayName,
                        relativePath = record.relativePath,
                    )

                    // Check if same-name same-size file already exists in Drive folder to avoid duplicates
                    val existingRemote = driveClient.findExistingFile(
                        accessToken = accessToken,
                        fileName = record.fileName,
                        parentFolderId = parentDriveId,
                    )

                    val uploadedInfo = if (existingRemote != null && existingRemote.sizeBytes == record.sizeBytes && record.sizeBytes > 0L) {
                        existingRemote
                    } else {
                        driveClient.uploadFileWithRetry(
                            accessToken = accessToken,
                            parentFolderId = parentDriveId,
                            record = record,
                            contentResolver = applicationContext.contentResolver,
                            onBytesTransferred = { sentBytes ->
                                val now = SystemClock.elapsedRealtime()
                                val elapsedSec = ((now - startElapsed) / 1000.0).coerceAtLeast(0.5)
                                val speed = ((bytesUploaded + sentBytes) / elapsedSec).toLong()
                                val overallPct = if (totalPlannedBytes > 0L) {
                                    (((bytesUploaded + sentBytes).toFloat() / totalPlannedBytes.toFloat()) * 100f)
                                        .toInt()
                                        .coerceIn(0, 99)
                                } else {
                                    percentStart
                                }

                                BackupProgressHub.update(
                                    ActiveBackupProgress(
                                        phase = BackupPhase.UPLOADING,
                                        isRunning = true,
                                        currentFileName = record.fileName,
                                        currentFolderName = record.folderDisplayName,
                                        completedFiles = filesUploaded,
                                        totalFiles = totalToUpload,
                                        skippedFiles = filesSkipped,
                                        failedFiles = filesFailed,
                                        currentFileBytesSent = sentBytes,
                                        currentFileBytesTotal = record.sizeBytes,
                                        totalBytesUploaded = bytesUploaded,
                                        totalBytesPlanned = totalPlannedBytes,
                                        bytesPerSecond = speed,
                                        statusMessage = "Uploading ${record.fileName}…",
                                    ),
                                )

                                if (now - lastNotifTime >= NOTIFICATION_THROTTLE_MS) {
                                    lastNotifTime = now
                                    val sizeLabel = if (record.sizeBytes > 0L) {
                                        "${FormatUtils.formatBytes(sentBytes)} / ${FormatUtils.formatBytes(record.sizeBytes)}"
                                    } else {
                                        FormatUtils.formatBytes(sentBytes)
                                    }
                                    notifHelper.updateProgressNotification(
                                        workId = id,
                                        title = applicationContext.getString(R.string.notif_title_backing_up, fileIndex, totalToUpload),
                                        contentText = "${record.fileName} • $sizeLabel ($overallPct%)",
                                        progressPercent = overallPct,
                                        indeterminate = false,
                                    )
                                }
                            },
                        )
                    }

                    fileDao.upsertFile(
                        record.copy(
                            status = BackupFileStatus.BACKED_UP.name,
                            driveFileId = uploadedInfo.id,
                            driveWebViewLink = uploadedInfo.webViewLink,
                            uploadedAt = System.currentTimeMillis(),
                            errorMessage = null,
                        ),
                    )
                    filesUploaded++
                    bytesUploaded += record.sizeBytes.coerceAtLeast(0L)

                    val updatedBackedUp = fileDao.countBackedUpForFolder(record.folderUri)
                    folderDao.getFolderByUri(record.folderUri)?.let { folder ->
                        folderDao.updateFolder(folder.copy(backedUpFiles = updatedBackedUp))
                    }
                } catch (e: DriveUnauthorizedException) {
                    authHelper.clearCachedToken(accessToken)
                    val refreshedToken = authHelper.getSilentAccessToken(prefs.connectedEmail)
                    if (refreshedToken.isNullOrBlank()) {
                        fileDao.updateStatus(record.localKey, BackupFileStatus.FAILED.name, e.message)
                        notifHelper.postAuthRequiredNotification()
                        throw e
                    }
                    accessToken = refreshedToken
                    fileDao.updateStatus(record.localKey, BackupFileStatus.PENDING.name, "Session refreshed; will retry.")
                    filesFailed++
                } catch (e: CancellationException) {
                    fileDao.updateStatus(record.localKey, BackupFileStatus.PENDING.name, null)
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed uploading ${record.fileName}: ${e.javaClass.simpleName}: ${e.message}")
                    fileDao.upsertFile(
                        record.copy(
                            status = BackupFileStatus.FAILED.name,
                            errorMessage = e.message?.take(140) ?: "Upload error",
                            retryCount = record.retryCount + 1,
                        ),
                    )
                    filesFailed++
                }
            }

            // Refresh Drive storage quota after backup
            runCatching {
                val quota = driveClient.fetchStorageQuota(accessToken)
                prefsRepo.saveQuota(quota.usedBytes, quota.limitBytes)
            }

            val status = when {
                filesFailed == 0 -> BackupSessionStatus.COMPLETED
                filesUploaded > 0 -> BackupSessionStatus.PARTIAL
                else -> BackupSessionStatus.FAILED
            }

            val summary = buildString {
                append(
                    applicationContext.getString(
                        R.string.notif_text_complete_summary,
                        filesUploaded,
                        filesSkipped,
                        FormatUtils.formatBytes(bytesUploaded),
                    ),
                )
                if (filesFailed > 0) append(" • $filesFailed failed")
            }

            prefsRepo.saveLastBackupResult(System.currentTimeMillis(), summary)
            finishSession(
                sessionDao = sessionDao,
                sessionId = sessionId,
                startedAt = startedAt,
                trigger = triggerName,
                status = status,
                scanned = filesScanned,
                uploaded = filesUploaded,
                skipped = filesSkipped,
                failed = filesFailed,
                bytes = bytesUploaded,
                summary = summary,
            )

            BackupProgressHub.update(
                ActiveBackupProgress(
                    phase = if (status == BackupSessionStatus.FAILED) BackupPhase.FAILED else BackupPhase.COMPLETED,
                    isRunning = false,
                    completedFiles = filesUploaded,
                    totalFiles = totalToUpload,
                    skippedFiles = filesSkipped,
                    failedFiles = filesFailed,
                    totalBytesUploaded = bytesUploaded,
                    totalBytesPlanned = totalPlannedBytes,
                    statusMessage = summary,
                ),
            )

            val notifTitle = when (status) {
                BackupSessionStatus.COMPLETED -> applicationContext.getString(R.string.notif_title_complete)
                BackupSessionStatus.PARTIAL -> applicationContext.getString(R.string.notif_title_partial)
                else -> applicationContext.getString(R.string.notif_title_failed)
            }
            notifHelper.postCompletionNotification(notifTitle, summary)

            return if (status == BackupSessionStatus.FAILED) Result.retry() else Result.success()
        } catch (e: CancellationException) {
            val summary = "Cancelled after uploading $filesUploaded file(s)."
            finishSession(
                sessionDao = sessionDao,
                sessionId = sessionId,
                startedAt = startedAt,
                trigger = triggerName,
                status = BackupSessionStatus.CANCELLED,
                scanned = filesScanned,
                uploaded = filesUploaded,
                skipped = filesSkipped,
                failed = filesFailed,
                bytes = bytesUploaded,
                summary = summary,
            )
            BackupProgressHub.update(
                ActiveBackupProgress(
                    phase = BackupPhase.CANCELLED,
                    isRunning = false,
                    completedFiles = filesUploaded,
                    statusMessage = summary,
                ),
            )
            notifHelper.postCompletionNotification(
                title = applicationContext.getString(R.string.notif_title_cancelled),
                message = summary,
            )
            throw e
        } catch (e: Exception) {
            val summary = e.message?.take(140) ?: "Backup interrupted."
            finishSession(
                sessionDao = sessionDao,
                sessionId = sessionId,
                startedAt = startedAt,
                trigger = triggerName,
                status = BackupSessionStatus.FAILED,
                scanned = filesScanned,
                uploaded = filesUploaded,
                skipped = filesSkipped,
                failed = filesFailed,
                bytes = bytesUploaded,
                summary = summary,
            )
            BackupProgressHub.update(
                ActiveBackupProgress(
                    phase = BackupPhase.FAILED,
                    isRunning = false,
                    completedFiles = filesUploaded,
                    failedFiles = filesFailed,
                    statusMessage = summary,
                ),
            )
            if (e !is DriveUnauthorizedException) {
                notifHelper.postCompletionNotification(
                    title = applicationContext.getString(R.string.notif_title_failed),
                    message = summary,
                )
            }
            return Result.failure()
        }
    }

    private suspend fun finishSession(
        sessionDao: com.example.data.local.BackupSessionDao,
        sessionId: Long,
        startedAt: Long,
        trigger: String,
        status: BackupSessionStatus,
        scanned: Int,
        uploaded: Int,
        skipped: Int,
        failed: Int,
        bytes: Long,
        summary: String,
    ) {
        sessionDao.updateSession(
            BackupSessionLogEntity(
                id = sessionId,
                startedAt = startedAt,
                endedAt = System.currentTimeMillis(),
                trigger = trigger,
                status = status.name,
                filesScanned = scanned,
                filesUploaded = uploaded,
                filesSkipped = skipped,
                filesFailed = failed,
                bytesUploaded = bytes,
                summary = summary,
            ),
        )
    }
}
