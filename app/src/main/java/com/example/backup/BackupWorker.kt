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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

class BackupWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_TRIGGER = "backup_trigger"
        const val KEY_ONLY_FOLDER_URI = "only_folder_uri"
        private const val TAG = "BackupWorker"
        private const val NOTIFICATION_THROTTLE_MS = 300L
        private const val MAX_PARALLEL_UPLOADS = 4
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

            // Clear stale remote listing cache so duplicate checks are fresh for this run
            driveClient.clearRemoteFilesCache()

            // Sort smallest-first so screenshots, docs & PDFs fly to Drive immediately
            val sortedQueue = uploadQueue.sortedBy { it.sizeBytes.coerceAtLeast(0L) }
            val totalPlannedBytes = sortedQueue.sumOf { it.sizeBytes.coerceAtLeast(1L) }
            val totalToUpload = sortedQueue.size

            val uploadedCount = AtomicInteger(0)
            val failedCount = AtomicInteger(0)
            val startedCount = AtomicInteger(0)
            val uploadedBytesTotal = AtomicLong(0L)
            val inFlightBytesTotal = AtomicLong(0L)
            val lastNotifTime = AtomicLong(0L)
            val tokenMutex = Mutex()
            val folderStatCounters = ConcurrentHashMap<String, AtomicInteger>()
            val semaphore = Semaphore(MAX_PARALLEL_UPLOADS)

            // 4. Upload up to 4 files concurrently with live speed & progress notifications
            coroutineScope {
                sortedQueue.map { record ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            coroutineContext.ensureActive()
                            val fileIndex = startedCount.incrementAndGet()
                            fileDao.updateStatus(record.localKey, BackupFileStatus.UPLOADING.name, null)

                            val lastSentForFile = AtomicLong(0L)
                            val tokenSnapshot = tokenMutex.withLock { accessToken }

                            try {
                                val parentDriveId = driveClient.ensureFolderHierarchy(
                                    accessToken = tokenSnapshot,
                                    rootFolderId = rootFolderId,
                                    folderDisplayName = record.folderDisplayName,
                                    relativePath = record.relativePath,
                                )

                                // Single batched lookup per Drive folder (avoids hundreds of serial search requests)
                                val existingRemote = driveClient.findExistingFile(
                                    accessToken = tokenSnapshot,
                                    fileName = record.fileName,
                                    parentFolderId = parentDriveId,
                                )

                                val uploadedInfo = if (
                                    existingRemote != null &&
                                    existingRemote.sizeBytes == record.sizeBytes &&
                                    record.sizeBytes > 0L
                                ) {
                                    existingRemote
                                } else {
                                    driveClient.uploadFileWithRetry(
                                        accessToken = tokenSnapshot,
                                        parentFolderId = parentDriveId,
                                        record = record,
                                        contentResolver = applicationContext.contentResolver,
                                        onBytesTransferred = { sentBytes ->
                                            val prev = lastSentForFile.getAndSet(sentBytes)
                                            val delta = (sentBytes - prev).coerceAtLeast(0L)
                                            val currentInFlight = inFlightBytesTotal.addAndGet(delta)
                                            val completedSoFar = uploadedBytesTotal.get()
                                            val totalSentNow = completedSoFar + currentInFlight

                                            val now = SystemClock.elapsedRealtime()
                                            val prevNotif = lastNotifTime.get()
                                            if (now - prevNotif >= NOTIFICATION_THROTTLE_MS &&
                                                lastNotifTime.compareAndSet(prevNotif, now)
                                            ) {
                                                val elapsedSec = ((now - startElapsed) / 1000.0).coerceAtLeast(0.4)
                                                val speed = (totalSentNow / elapsedSec).toLong()
                                                val done = uploadedCount.get()
                                                val failed = failedCount.get()
                                                val overallPct = if (totalPlannedBytes > 0L) {
                                                    ((totalSentNow.toFloat() / totalPlannedBytes.toFloat()) * 100f)
                                                        .toInt()
                                                        .coerceIn(0, 99)
                                                } else {
                                                    ((done.toFloat() / totalToUpload.toFloat()) * 100f)
                                                        .toInt()
                                                        .coerceIn(0, 99)
                                                }

                                                BackupProgressHub.update(
                                                    ActiveBackupProgress(
                                                        phase = BackupPhase.UPLOADING,
                                                        isRunning = true,
                                                        currentFileName = record.fileName,
                                                        currentFolderName = record.folderDisplayName,
                                                        completedFiles = done,
                                                        totalFiles = totalToUpload,
                                                        skippedFiles = filesSkipped,
                                                        failedFiles = failed,
                                                        currentFileBytesSent = currentInFlight,
                                                        currentFileBytesTotal = totalPlannedBytes,
                                                        totalBytesUploaded = completedSoFar,
                                                        totalBytesPlanned = totalPlannedBytes,
                                                        bytesPerSecond = speed,
                                                        statusMessage = "Fast sync (${MAX_PARALLEL_UPLOADS}x) • ${record.fileName}",
                                                    ),
                                                )

                                                val speedLabel = if (speed > 0L) {
                                                    " • ${FormatUtils.formatBytes(speed)}/s"
                                                } else {
                                                    ""
                                                }
                                                notifHelper.updateProgressNotification(
                                                    workId = id,
                                                    title = applicationContext.getString(
                                                        R.string.notif_title_backing_up,
                                                        done + 1,
                                                        totalToUpload,
                                                    ),
                                                    contentText = "${record.fileName} ($overallPct%)$speedLabel",
                                                    progressPercent = overallPct,
                                                    indeterminate = false,
                                                )
                                            }
                                        },
                                    )
                                }

                                // Release this file's in-flight contribution and move to completed total
                                val accountedInFlight = lastSentForFile.getAndSet(0L)
                                inFlightBytesTotal.addAndGet(-accountedInFlight)
                                val totalDoneBytes = uploadedBytesTotal.addAndGet(record.sizeBytes.coerceAtLeast(0L))
                                val doneNow = uploadedCount.incrementAndGet()

                                fileDao.upsertFile(
                                    record.copy(
                                        status = BackupFileStatus.BACKED_UP.name,
                                        driveFileId = uploadedInfo.id,
                                        driveWebViewLink = uploadedInfo.webViewLink,
                                        uploadedAt = System.currentTimeMillis(),
                                        errorMessage = null,
                                    ),
                                )

                                // Update folder counter every 5 files (and on completion) to keep DB fast
                                val folderCounter = folderStatCounters.computeIfAbsent(record.folderUri) { AtomicInteger(0) }
                                if (folderCounter.incrementAndGet() % 5 == 0 || fileIndex == totalToUpload) {
                                    val updatedBackedUp = fileDao.countBackedUpForFolder(record.folderUri)
                                    folderDao.getFolderByUri(record.folderUri)?.let { folder ->
                                        folderDao.updateFolder(folder.copy(backedUpFiles = updatedBackedUp))
                                    }
                                }

                                val elapsedSec = ((SystemClock.elapsedRealtime() - startElapsed) / 1000.0).coerceAtLeast(0.4)
                                val speedNow = ((totalDoneBytes + inFlightBytesTotal.get().coerceAtLeast(0L)) / elapsedSec).toLong()
                                BackupProgressHub.update(
                                    ActiveBackupProgress(
                                        phase = BackupPhase.UPLOADING,
                                        isRunning = true,
                                        currentFileName = record.fileName,
                                        currentFolderName = record.folderDisplayName,
                                        completedFiles = doneNow,
                                        totalFiles = totalToUpload,
                                        skippedFiles = filesSkipped,
                                        failedFiles = failedCount.get(),
                                        currentFileBytesSent = inFlightBytesTotal.get().coerceAtLeast(0L),
                                        currentFileBytesTotal = totalPlannedBytes,
                                        totalBytesUploaded = totalDoneBytes,
                                        totalBytesPlanned = totalPlannedBytes,
                                        bytesPerSecond = speedNow,
                                        statusMessage = "Fast sync (${MAX_PARALLEL_UPLOADS}x) • $doneNow/$totalToUpload done",
                                    ),
                                )
                            } catch (e: DriveUnauthorizedException) {
                                val accounted = lastSentForFile.getAndSet(0L)
                                inFlightBytesTotal.addAndGet(-accounted)
                                val refreshedToken = tokenMutex.withLock {
                                    authHelper.clearCachedToken(accessToken)
                                    val next = authHelper.getSilentAccessToken(prefs.connectedEmail)
                                    if (!next.isNullOrBlank()) accessToken = next
                                    next
                                }
                                if (refreshedToken.isNullOrBlank()) {
                                    fileDao.updateStatus(record.localKey, BackupFileStatus.FAILED.name, e.message)
                                    notifHelper.postAuthRequiredNotification()
                                    throw e
                                }
                                fileDao.updateStatus(record.localKey, BackupFileStatus.PENDING.name, "Session refreshed; will retry.")
                                failedCount.incrementAndGet()
                            } catch (e: CancellationException) {
                                val accounted = lastSentForFile.getAndSet(0L)
                                inFlightBytesTotal.addAndGet(-accounted)
                                fileDao.updateStatus(record.localKey, BackupFileStatus.PENDING.name, null)
                                throw e
                            } catch (e: Exception) {
                                val accounted = lastSentForFile.getAndSet(0L)
                                inFlightBytesTotal.addAndGet(-accounted)
                                Log.w(TAG, "Failed uploading ${record.fileName}: ${e.javaClass.simpleName}: ${e.message}")
                                fileDao.upsertFile(
                                    record.copy(
                                        status = BackupFileStatus.FAILED.name,
                                        errorMessage = e.message?.take(140) ?: "Upload error",
                                        retryCount = record.retryCount + 1,
                                    ),
                                )
                                failedCount.incrementAndGet()
                            }
                        }
                    }
                }.awaitAll()
            }

            // Final exact backed-up counts for every touched folder
            for (folderUri in sortedQueue.map { it.folderUri }.toSet()) {
                val updatedBackedUp = fileDao.countBackedUpForFolder(folderUri)
                folderDao.getFolderByUri(folderUri)?.let { folder ->
                    folderDao.updateFolder(folder.copy(backedUpFiles = updatedBackedUp))
                }
            }

            filesUploaded = uploadedCount.get()
            filesFailed = failedCount.get()
            bytesUploaded = uploadedBytesTotal.get()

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
