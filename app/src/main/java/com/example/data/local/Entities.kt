package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class BackupFileStatus {
    PENDING,
    UPLOADING,
    BACKED_UP,
    FAILED,
    SKIPPED,
}

enum class BackupSessionStatus {
    RUNNING,
    COMPLETED,
    PARTIAL,
    FAILED,
    CANCELLED,
}

enum class BackupTrigger {
    MANUAL,
    AUTO,
}

@Entity(tableName = "watched_folders")
data class WatchedFolderEntity(
    @PrimaryKey val treeUri: String,
    val displayName: String,
    val relativeHint: String,
    val isEnabled: Boolean = true,
    val addedAt: Long = System.currentTimeMillis(),
    val lastScannedAt: Long = 0L,
    val totalFiles: Int = 0,
    val backedUpFiles: Int = 0,
    val totalSizeBytes: Long = 0L,
)

@Entity(
    tableName = "backup_file_records",
    indices = [
        Index(value = ["folderUri"]),
        Index(value = ["status"]),
        Index(value = ["lastModified"]),
    ],
)
data class BackupFileRecordEntity(
    @PrimaryKey val localKey: String,
    val folderUri: String,
    val documentUri: String,
    val fileName: String,
    val relativePath: String,
    val folderDisplayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val status: String = BackupFileStatus.PENDING.name,
    val driveFileId: String? = null,
    val driveWebViewLink: String? = null,
    val uploadedAt: Long? = null,
    val errorMessage: String? = null,
    val retryCount: Int = 0,
) {
    val statusEnum: BackupFileStatus
        get() = runCatching { BackupFileStatus.valueOf(status) }
            .getOrDefault(BackupFileStatus.PENDING)
}

@Entity(tableName = "backup_session_logs")
data class BackupSessionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val startedAt: Long,
    val endedAt: Long? = null,
    val trigger: String = BackupTrigger.MANUAL.name,
    val status: String = BackupSessionStatus.RUNNING.name,
    val filesScanned: Int = 0,
    val filesUploaded: Int = 0,
    val filesSkipped: Int = 0,
    val filesFailed: Int = 0,
    val bytesUploaded: Long = 0L,
    val summary: String = "",
) {
    val statusEnum: BackupSessionStatus
        get() = runCatching { BackupSessionStatus.valueOf(status) }
            .getOrDefault(BackupSessionStatus.RUNNING)

    val triggerEnum: BackupTrigger
        get() = runCatching { BackupTrigger.valueOf(trigger) }
            .getOrDefault(BackupTrigger.MANUAL)
}
