package com.example.backup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.DriveVaultApp

/**
 * Handles Cancel taps from the ongoing lock-screen / shade progress notification
 * so in-flight OkHttp upload sockets abort immediately.
 */
class CancelBackupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? DriveVaultApp ?: return
        val container = app.container
        BackupProgressHub.requestCancel()
        container.driveClient.cancelAllActiveUploads()
        container.backupScheduler.cancelActiveBackup()
        container.notificationHelper.cancelProgressNotification()
        BackupProgressHub.resetToIdle()
    }
}
