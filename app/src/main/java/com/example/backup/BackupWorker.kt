package com.example.backup

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.DriveVaultApp
import com.example.R
import com.example.data.drive.DriveApiException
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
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
        private const val NOTIFICATION_THROTTLE_MS = 350L
        private const val MAX_PARALLEL_UPLOADS = 4
        private const val MAX_AUTO_RETRY_PASSES = 2
        private const val RETRY_PASS_DELAY_MS = 3_000L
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

        // Clear any stale cancel flag from a previous cancelled run
        driveClient.resetCancelFlag()
        BackupProgressHub.cancelRequested = false

        val triggerName = inputData.getString(KEY_TRIGGER) ?: BackupTrigger.AUTO.name
        val onlyFolderUri = inputData.getString(KEY_ONLY_FOLDER_URI)
        val startedAt = System.currentTimeMillis()

        // Immediately promote to Foreground Service so Android shows ongoing progress notification (incl. lock screen)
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
                notifHelper.cancelProgressNotification()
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

            // 1. Scan all enabled internal storage folders
            val maxSizeLimitBytes = if (prefs.skipLargeFilesMb > 0) {
                prefs.skipLargeFilesMb.toLong() * 1024L * 1024L
            } else {
                Long.MAX_VALUE
            }

            val uploadQueue = mutableListOf<BackupFileRecordEntity>()
            for (folder in folders) {
                coroutineContext.ensureActive()
                if (BackupProgressHub.cancelRequested) throw CancellationException("User cancelled backup")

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
                notifHelper.cancelProgressNotification()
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
                notifHelper.cancelProgressNotification()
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
                notifHelper.cancelProgressNotification()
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
            val permanentFailCount = AtomicInteger(0)
            val startedCount = AtomicInteger(0)
            val uploadedBytesTotal = AtomicLong(0L)
            val inFlightBytesTotal = AtomicLong(0L)
            val lastNotifTime = AtomicLong(0L)
            val lastSampleTime = AtomicLong(SystemClock.elapsedRealtime())
            val lastSampleBytes = AtomicLong(0L)
            val smoothedSpeedBps = AtomicLong(0L)
            val tokenMutex = Mutex()
            val folderStatCounters = ConcurrentHashMap<String, AtomicInteger>()

            fun computeSmoothedSpeed(totalSentNow: Long, nowMs: Long): Long {
                val prevMs = lastSampleTime.get()
                val elapsedMs = nowMs - prevMs
                if (elapsedMs >= 450L && lastSampleTime.compareAndSet(prevMs, nowMs)) {
                    val prevBytes = lastSampleBytes.getAndSet(totalSentNow)
                    val deltaBytes = (totalSentNow - prevBytes).coerceAtLeast(0L)
                    if (deltaBytes > 0L) {
                        val instSpeed = ((deltaBytes * 1000L) / elapsedMs).coerceAtLeast(1L)
                        val prevSmooth = smoothedSpeedBps.get()
                        val nextSmooth = if (prevSmooth == 0L) {
                            instSpeed
                        } else {
                            ((prevSmooth * 0.65) + (instSpeed * 0.35)).toLong()
                        }
                        smoothedSpeedBps.set(nextSmooth)
                    }
                }
                return smoothedSpeedBps.get()
            }

            var pendingBatch: List<BackupFileRecordEntity> = sortedQueue
            var remainingTransientFailures: List<BackupFileRecordEntity> = emptyList()

            // 4. Upload pass + up to 2 automatic retry passes for failed files
            for (attempt in 0..MAX_AUTO_RETRY_PASSES) {
                coroutineContext.ensureActive()
                if (BackupProgressHub.cancelRequested) throw CancellationException("User cancelled backup")

                val isRetryPass = attempt > 0
                if (isRetryPass) {
                    val retryCountLabel = pendingBatch.size
                    BackupProgressHub.update(
                        ActiveBackupProgress(
                            phase = BackupPhase.UPLOADING,
                            isRunning = true,
                            completedFiles = uploadedCount.get(),
                            totalFiles = totalToUpload,
                            skippedFiles = filesSkipped,
                            failedFiles = permanentFailCount.get(),
                            totalBytesUploaded = uploadedBytesTotal.get(),
                            totalBytesPlanned = totalPlannedBytes,
                            bytesPerSecond = smoothedSpeedBps.get(),
                            statusMessage = "Auto-retrying $retryCountLabel failed file(s)… (pass $attempt/$MAX_AUTO_RETRY_PASSES)",
                        ),
                    )
                    notifHelper.updateProgressNotification(
                        workId = id,
                        title = "Retrying $retryCountLabel failed file(s)…",
                        contentText = "Automatic retry pass $attempt of $MAX_AUTO_RETRY_PASSES",
                        progressPercent = ((uploadedBytesTotal.get().toFloat() / totalPlannedBytes.coerceAtLeast(1L).toFloat()) * 100f)
                            .toInt().coerceIn(0, 99),
                        indeterminate = false,
                    )
                    delay(RETRY_PASS_DELAY_MS)
                }

                val retryQueue = ConcurrentLinkedQueue<BackupFileRecordEntity>()
                val semaphore = Semaphore(if (isRetryPass) 2 else MAX_PARALLEL_UPLOADS)

                coroutineScope {
                    pendingBatch.map { record ->
                        async(Dispatchers.IO) {
                            semaphore.withPermit {
                                coroutineContext.ensureActive()
                                if (BackupProgressHub.cancelRequested) throw CancellationException("User cancelled backup")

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
                                                if (BackupProgressHub.cancelRequested) return@uploadFileWithRetry
                                                val prev = lastSentForFile.getAndSet(sentBytes)
                                                val delta = (sentBytes - prev).coerceAtLeast(0L)
                                                val currentInFlight = inFlightBytesTotal.addAndGet(delta)
                                                val completedSoFar = uploadedBytesTotal.get()
                                                val totalSentNow = completedSoFar + currentInFlight

                                                val now = SystemClock.elapsedRealtime()
                                                val speed = computeSmoothedSpeed(totalSentNow, now)

                                                val prevNotif = lastNotifTime.get()
                                                if (now - prevNotif >= NOTIFICATION_THROTTLE_MS &&
                                                    lastNotifTime.compareAndSet(prevNotif, now)
                                                ) {
                                                    val done = uploadedCount.get()
                                                    val failed = permanentFailCount.get()
                                                    val overallPct = if (totalPlannedBytes > 0L) {
                                                        ((totalSentNow.toFloat() / totalPlannedBytes.toFloat()) * 100f)
                                                            .toInt()
                                                            .coerceIn(0, 99)
                                                    } else {
                                                        ((done.toFloat() / totalToUpload.toFloat()) * 100f)
                                                            .toInt()
                                                            .coerceIn(0, 99)
                                                    }
                                                    val remaining = (totalPlannedBytes - totalSentNow).coerceAtLeast(0L)
                                                    val etaLabel = FormatUtils.formatEta(remaining, speed)
                                                    val speedLabel = FormatUtils.formatSpeed(speed)
                                                    val subText = listOf(speedLabel, etaLabel)
                                                        .filter { it.isNotBlank() }
                                                        .joinToString(" • ")

                                                    val statusLabel = if (isRetryPass) {
                                                        "Auto-retry • ${record.fileName}"
                                                    } else {
                                                        "Fast sync (${MAX_PARALLEL_UPLOADS}x) • ${record.fileName}"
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
                                                            statusMessage = statusLabel,
                                                        ),
                                                    )

                                                    notifHelper.updateProgressNotification(
                                                        workId = id,
                                                        title = applicationContext.getString(
                                                            R.string.notif_title_backing_up,
                                                            (done + 1).coerceAtMost(totalToUpload),
                                                            totalToUpload,
                                                        ),
                                                        contentText = "${record.fileName} • $overallPct%",
                                                        progressPercent = overallPct,
                                                        indeterminate = false,
                                                        subText = subText.ifBlank { null },
                                                    )
                                                }
                                            },
                                        )
                                    }

                                    // Move this file's in-flight bytes into completed total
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

                                    val folderCounter = folderStatCounters.computeIfAbsent(record.folderUri) { AtomicInteger(0) }
                                    if (folderCounter.incrementAndGet() % 5 == 0 || fileIndex == totalToUpload) {
                                        val updatedBackedUp = fileDao.countBackedUpForFolder(record.folderUri)
                                        folderDao.getFolderByUri(record.folderUri)?.let { folder ->
                                            folderDao.updateFolder(folder.copy(backedUpFiles = updatedBackedUp))
                                        }
                                    }

                                    val speedNow = computeSmoothedSpeed(
                                        totalDoneBytes + inFlightBytesTotal.get().coerceAtLeast(0L),
                                        SystemClock.elapsedRealtime(),
                                    )
                                    BackupProgressHub.update(
                                        ActiveBackupProgress(
                                            phase = BackupPhase.UPLOADING,
                                            isRunning = true,
                                            currentFileName = record.fileName,
                                            currentFolderName = record.folderDisplayName,
                                            completedFiles = doneNow,
                                            totalFiles = totalToUpload,
                                            skippedFiles = filesSkipped,
                                            failedFiles = permanentFailCount.get(),
                                            currentFileBytesSent = inFlightBytesTotal.get().coerceAtLeast(0L),
                                            currentFileBytesTotal = totalPlannedBytes,
                                            totalBytesUploaded = totalDoneBytes,
                                            totalBytesPlanned = totalPlannedBytes,
                                            bytesPerSecond = speedNow,
                                            statusMessage = "Fast sync • $doneNow/$totalToUpload done",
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
                                    fileDao.updateStatus(record.localKey, BackupFileStatus.PENDING.name, "Session refreshed; retrying…")
                                    retryQueue.add(record)
                                } catch (e: CancellationException) {
                                    val accounted = lastSentForFile.getAndSet(0L)
                                    inFlightBytesTotal.addAndGet(-accounted)
                                    fileDao.updateStatus(record.localKey, BackupFileStatus.PENDING.name, null)
                                    throw e
                                } catch (e: Exception) {
                                    val accounted = lastSentForFile.getAndSet(0L)
                                    inFlightBytesTotal.addAndGet(-accounted)
                                    if (BackupProgressHub.cancelRequested) {
                                        fileDao.updateStatus(record.localKey, BackupFileStatus.PENDING.name, null)
                                        throw CancellationException("User cancelled backup")
                                    }
                                    val isQuotaFull = e is DriveApiException &&
                                        e.httpCode == 403 &&
                                        (e.message?.contains("storageQuotaExceeded", ignoreCase = true) == true)
                                    Log.w(TAG, "Failed uploading ${record.fileName} (attempt $attempt): ${e.javaClass.simpleName}: ${e.message}")
                                    val updatedRecord = record.copy(
                                        status = BackupFileStatus.FAILED.name,
                                        errorMessage = e.message?.take(140) ?: "Upload error",
                                        retryCount = record.retryCount + 1,
                                    )
                                    fileDao.upsertFile(updatedRecord)
                                    if (isQuotaFull) {
                                        permanentFailCount.incrementAndGet()
                                    } else {
                                        retryQueue.add(updatedRecord)
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                }

                if (retryQueue.isEmpty()) {
                    remainingTransientFailures = emptyList()
                    break
                }
                remainingTransientFailures = retryQueue.toList()
                pendingBatch = remainingTransientFailures
            }

            // Final exact backed-up counts for every touched folder
            for (folderUri in sortedQueue.map { it.folderUri }.toSet()) {
                val updatedBackedUp = fileDao.countBackedUpForFolder(folderUri)
                folderDao.getFolderByUri(folderUri)?.let { folder ->
                    folderDao.updateFolder(folder.copy(backedUpFiles = updatedBackedUp))
                }
            }

            filesUploaded = uploadedCount.get()
            filesFailed = permanentFailCount.get() + remainingTransientFailures.size
            bytesUploaded = uploadedBytesTotal.get()

            // Refresh Drive storage quota after backup
            runCatching {
                val quota = driveClient.fetchStorageQuota(accessToken)
                prefsRepo.saveQuota(quota.usedBytes, quota.limitBytes)
            }

            // Schedule background auto-retry if any transient failures remain
            if (remainingTransientFailures.isNotEmpty() && !BackupProgressHub.cancelRequested) {
                container.backupScheduler.scheduleFailedRetry(delayMinutes = 2L)
            }

            val status = when {
                filesFailed == 0 -> BackupSessionStatus.COMPLETED
                filesUploaded > 0 -> BackupSessionStatus.PARTIAL
                else -> BackupSessionStatus.FAILED
            }

            val summary = buildString {
                if (filesFailed == 0) {
                    append(
                        applicationContext.getString(
                            R.string.notif_text_complete_summary,
                            filesUploaded,
                            filesSkipped,
                            FormatUtils.formatBytes(bytesUploaded),
                        ),
                    )
                } else {
                    append(
                        applicationContext.getString(
                            R.string.notif_text_complete_summary,
                            filesUploaded,
                            filesSkipped,
                            FormatUtils.formatBytes(bytesUploaded),
                        ),
                    )
                    if (remainingTransientFailures.isNotEmpty()) {
                        append(" • ${remainingTransientFailures.size} queued for auto-retry")
                    } else {
                        append(" • $filesFailed failed")
                    }
                }
            }

            notifHelper.cancelProgressNotification()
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
                    totalBytesUploaded = if (status == BackupSessionStatus.COMPLETED) totalPlannedBytes else bytesUploaded,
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
            driveClient.cancelAllActiveUploads()
            notifHelper.cancelProgressNotification()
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
            BackupProgressHub.resetToIdle()
            notifHelper.postCompletionNotification(
                title = applicationContext.getString(R.string.notif_title_cancelled),
                message = summary,
            )
            throw e
        } catch (e: Exception) {
            notifHelper.cancelProgressNotification()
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
