package com.example.backup

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class BackupPhase {
    IDLE,
    SCANNING,
    UPLOADING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class ActiveBackupProgress(
    val phase: BackupPhase = BackupPhase.IDLE,
    val isRunning: Boolean = false,
    val currentFileName: String = "",
    val currentFolderName: String = "",
    val completedFiles: Int = 0,
    val totalFiles: Int = 0,
    val skippedFiles: Int = 0,
    val failedFiles: Int = 0,
    val currentFileBytesSent: Long = 0L,
    val currentFileBytesTotal: Long = 0L,
    val totalBytesUploaded: Long = 0L,
    val totalBytesPlanned: Long = 0L,
    val bytesPerSecond: Long = 0L,
    val statusMessage: String = "",
) {
    val overallProgressFraction: Float
        get() {
            if (totalBytesPlanned > 0L) {
                val uploaded = (totalBytesUploaded + currentFileBytesSent).coerceAtMost(totalBytesPlanned)
                return (uploaded.toFloat() / totalBytesPlanned.toFloat()).coerceIn(0f, 1f)
            }
            if (totalFiles > 0) {
                return (completedFiles.toFloat() / totalFiles.toFloat()).coerceIn(0f, 1f)
            }
            return 0f
        }
}

object BackupProgressHub {
    private val _progress = MutableStateFlow(ActiveBackupProgress())
    val progress: StateFlow<ActiveBackupProgress> = _progress.asStateFlow()

    @Volatile
    var cancelRequested: Boolean = false

    fun update(state: ActiveBackupProgress) {
        if (cancelRequested && state.isRunning) return
        _progress.value = state
    }

    fun requestCancel() {
        cancelRequested = true
        _progress.value = ActiveBackupProgress(
            phase = BackupPhase.CANCELLED,
            isRunning = false,
            statusMessage = "Cancelling backup…",
        )
    }

    fun resetToIdle() {
        cancelRequested = false
        _progress.value = ActiveBackupProgress()
    }
}
