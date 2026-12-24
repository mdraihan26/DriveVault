package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.backupPrefsStore: DataStore<Preferences> by preferencesDataStore(
    name = "drive_vault_preferences",
)

data class BackupPreferences(
    val autoBackupEnabled: Boolean = true,
    val intervalMinutes: Int = 360,
    val wifiOnly: Boolean = true,
    val chargingOnly: Boolean = false,
    val batteryNotLow: Boolean = true,
    val driveRootFolderName: String = "DriveVault Backup",
    val driveRootFolderId: String? = null,
    val connectedEmail: String? = null,
    val connectedName: String? = null,
    val connectedPhotoUrl: String? = null,
    val quotaUsedBytes: Long = 0L,
    val quotaLimitBytes: Long = 0L,
    val skipLargeFilesMb: Int = 0, // 0 = no limit (back up ALL files)
    val lastBackupTimestamp: Long = 0L,
    val lastBackupSummary: String = "",
) {
    val isAccountConnected: Boolean get() = !connectedEmail.isNullOrBlank()
}

class BackupPreferencesRepository(private val context: Context) {

    private object Keys {
        val AUTO_BACKUP_ENABLED = booleanPreferencesKey("auto_backup_enabled")
        val INTERVAL_MINUTES = intPreferencesKey("interval_minutes")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only")
        val CHARGING_ONLY = booleanPreferencesKey("charging_only")
        val BATTERY_NOT_LOW = booleanPreferencesKey("battery_not_low")
        val DRIVE_ROOT_FOLDER_NAME = stringPreferencesKey("drive_root_folder_name")
        val DRIVE_ROOT_FOLDER_ID = stringPreferencesKey("drive_root_folder_id")
        val CONNECTED_EMAIL = stringPreferencesKey("connected_email")
        val CONNECTED_NAME = stringPreferencesKey("connected_name")
        val CONNECTED_PHOTO_URL = stringPreferencesKey("connected_photo_url")
        val QUOTA_USED_BYTES = longPreferencesKey("quota_used_bytes")
        val QUOTA_LIMIT_BYTES = longPreferencesKey("quota_limit_bytes")
        val SKIP_LARGE_FILES_MB = intPreferencesKey("skip_large_files_mb")
        val LAST_BACKUP_TIMESTAMP = longPreferencesKey("last_backup_timestamp")
        val LAST_BACKUP_SUMMARY = stringPreferencesKey("last_backup_summary")
    }

    val preferencesFlow: Flow<BackupPreferences> = context.backupPrefsStore.data.map { prefs ->
        BackupPreferences(
            autoBackupEnabled = prefs[Keys.AUTO_BACKUP_ENABLED] ?: true,
            intervalMinutes = prefs[Keys.INTERVAL_MINUTES] ?: 360,
            wifiOnly = prefs[Keys.WIFI_ONLY] ?: true,
            chargingOnly = prefs[Keys.CHARGING_ONLY] ?: false,
            batteryNotLow = prefs[Keys.BATTERY_NOT_LOW] ?: true,
            driveRootFolderName = prefs[Keys.DRIVE_ROOT_FOLDER_NAME] ?: "DriveVault Backup",
            driveRootFolderId = prefs[Keys.DRIVE_ROOT_FOLDER_ID],
            connectedEmail = prefs[Keys.CONNECTED_EMAIL],
            connectedName = prefs[Keys.CONNECTED_NAME],
            connectedPhotoUrl = prefs[Keys.CONNECTED_PHOTO_URL],
            quotaUsedBytes = prefs[Keys.QUOTA_USED_BYTES] ?: 0L,
            quotaLimitBytes = prefs[Keys.QUOTA_LIMIT_BYTES] ?: 0L,
            skipLargeFilesMb = prefs[Keys.SKIP_LARGE_FILES_MB] ?: 0,
            lastBackupTimestamp = prefs[Keys.LAST_BACKUP_TIMESTAMP] ?: 0L,
            lastBackupSummary = prefs[Keys.LAST_BACKUP_SUMMARY] ?: "",
        )
    }

    suspend fun getSnapshot(): BackupPreferences = preferencesFlow.first()

    suspend fun setAutoBackupEnabled(enabled: Boolean) {
        context.backupPrefsStore.edit { it[Keys.AUTO_BACKUP_ENABLED] = enabled }
    }

    suspend fun setIntervalMinutes(minutes: Int) {
        context.backupPrefsStore.edit { it[Keys.INTERVAL_MINUTES] = minutes.coerceAtLeast(15) }
    }

    suspend fun setWifiOnly(wifiOnly: Boolean) {
        context.backupPrefsStore.edit { it[Keys.WIFI_ONLY] = wifiOnly }
    }

    suspend fun setChargingOnly(chargingOnly: Boolean) {
        context.backupPrefsStore.edit { it[Keys.CHARGING_ONLY] = chargingOnly }
    }

    suspend fun setBatteryNotLow(batteryNotLow: Boolean) {
        context.backupPrefsStore.edit { it[Keys.BATTERY_NOT_LOW] = batteryNotLow }
    }

    suspend fun setSkipLargeFilesMb(limitMb: Int) {
        context.backupPrefsStore.edit { it[Keys.SKIP_LARGE_FILES_MB] = limitMb.coerceAtLeast(0) }
    }

    suspend fun setDriveRootFolderName(name: String) {
        val sanitized = name.trim().replace("/", "-").ifBlank { "DriveVault Backup" }
        context.backupPrefsStore.edit {
            val previous = it[Keys.DRIVE_ROOT_FOLDER_NAME]
            it[Keys.DRIVE_ROOT_FOLDER_NAME] = sanitized
            if (previous != sanitized) {
                it.remove(Keys.DRIVE_ROOT_FOLDER_ID)
            }
        }
    }

    suspend fun setDriveRootFolderId(folderId: String?) {
        context.backupPrefsStore.edit {
            if (folderId.isNullOrBlank()) {
                it.remove(Keys.DRIVE_ROOT_FOLDER_ID)
            } else {
                it[Keys.DRIVE_ROOT_FOLDER_ID] = folderId
            }
        }
    }

    suspend fun saveConnectedAccount(
        email: String,
        name: String?,
        photoUrl: String?,
    ) {
        context.backupPrefsStore.edit {
            it[Keys.CONNECTED_EMAIL] = email
            if (!name.isNullOrBlank()) it[Keys.CONNECTED_NAME] = name else it.remove(Keys.CONNECTED_NAME)
            if (!photoUrl.isNullOrBlank()) it[Keys.CONNECTED_PHOTO_URL] = photoUrl else it.remove(Keys.CONNECTED_PHOTO_URL)
        }
    }

    suspend fun clearConnectedAccount() {
        context.backupPrefsStore.edit {
            it.remove(Keys.CONNECTED_EMAIL)
            it.remove(Keys.CONNECTED_NAME)
            it.remove(Keys.CONNECTED_PHOTO_URL)
            it.remove(Keys.DRIVE_ROOT_FOLDER_ID)
            it[Keys.QUOTA_USED_BYTES] = 0L
            it[Keys.QUOTA_LIMIT_BYTES] = 0L
        }
    }

    suspend fun saveQuota(usedBytes: Long, limitBytes: Long) {
        context.backupPrefsStore.edit {
            it[Keys.QUOTA_USED_BYTES] = usedBytes.coerceAtLeast(0L)
            it[Keys.QUOTA_LIMIT_BYTES] = limitBytes.coerceAtLeast(0L)
        }
    }

    suspend fun saveLastBackupResult(timestamp: Long, summary: String) {
        context.backupPrefsStore.edit {
            it[Keys.LAST_BACKUP_TIMESTAMP] = timestamp
            it[Keys.LAST_BACKUP_SUMMARY] = summary
        }
    }
}
