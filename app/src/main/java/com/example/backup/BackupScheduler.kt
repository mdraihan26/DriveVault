package com.example.backup

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.data.local.BackupPreferences
import com.example.data.local.BackupTrigger
import java.util.concurrent.TimeUnit

class BackupScheduler(private val context: Context) {

    private val workManager: WorkManager get() = WorkManager.getInstance(context)

    companion object {
        const val UNIQUE_PERIODIC_WORK = "drive_vault_periodic_backup"
        const val UNIQUE_MANUAL_WORK = "drive_vault_manual_backup"
        const val UNIQUE_RETRY_WORK = "drive_vault_failed_retry"
        const val TAG_BACKUP = "drive_vault_backup"
    }

    fun applySchedule(prefs: BackupPreferences) {
        if (!prefs.autoBackupEnabled || !prefs.isAccountConnected) {
            workManager.cancelUniqueWork(UNIQUE_PERIODIC_WORK)
            return
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (prefs.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED,
            )
            .setRequiresCharging(prefs.chargingOnly)
            .setRequiresBatteryNotLow(prefs.batteryNotLow)
            .build()

        val interval = prefs.intervalMinutes.coerceAtLeast(15).toLong()
        val request = PeriodicWorkRequestBuilder<BackupWorker>(interval, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .addTag(TAG_BACKUP)
            .setInputData(workDataOf(BackupWorker.KEY_TRIGGER to BackupTrigger.AUTO.name))
            .build()

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_PERIODIC_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    fun triggerBackupNow(onlyFolderUri: String? = null) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val dataBuilder = mutableListOf<Pair<String, Any?>>(
            BackupWorker.KEY_TRIGGER to BackupTrigger.MANUAL.name,
        )
        if (!onlyFolderUri.isNullOrBlank()) {
            dataBuilder.add(BackupWorker.KEY_ONLY_FOLDER_URI to onlyFolderUri)
        }

        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(constraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(TAG_BACKUP)
            .setInputData(workDataOf(*dataBuilder.toTypedArray()))
            .build()

        val policy = if (BackupProgressHub.progress.value.isRunning) {
            ExistingWorkPolicy.KEEP
        } else {
            ExistingWorkPolicy.REPLACE
        }

        workManager.enqueueUniqueWork(
            UNIQUE_MANUAL_WORK,
            policy,
            request,
        )
    }

    /**
     * Automatically re-checks and retries failed uploads after a short delay once network is available.
     */
    fun scheduleFailedRetry(delayMinutes: Long = 2L) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(constraints)
            .setInitialDelay(delayMinutes.coerceAtLeast(1L), TimeUnit.MINUTES)
            .addTag(TAG_BACKUP)
            .setInputData(workDataOf(BackupWorker.KEY_TRIGGER to BackupTrigger.AUTO.name))
            .build()

        workManager.enqueueUniqueWork(
            UNIQUE_RETRY_WORK,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun cancelActiveBackup(currentPrefs: BackupPreferences? = null) {
        workManager.cancelUniqueWork(UNIQUE_MANUAL_WORK)
        workManager.cancelUniqueWork(UNIQUE_RETRY_WORK)
        workManager.cancelAllWorkByTag(TAG_BACKUP)
        if (currentPrefs != null && currentPrefs.autoBackupEnabled && currentPrefs.isAccountConnected) {
            applySchedule(currentPrefs)
        }
    }
}
