package com.example

import android.app.Application
import com.example.backup.BackupNotificationHelper
import com.example.backup.BackupScheduler
import com.example.data.drive.GoogleAuthHelper
import com.example.data.drive.GoogleDriveClient
import com.example.data.local.BackupPreferencesRepository
import com.example.data.local.VaultDatabase
import com.example.data.storage.StorageScanner

class AppContainer(application: Application) {
    val database: VaultDatabase = VaultDatabase.getInstance(application)
    val preferencesRepository: BackupPreferencesRepository = BackupPreferencesRepository(application)
    val storageScanner: StorageScanner = StorageScanner(application)
    val authHelper: GoogleAuthHelper = GoogleAuthHelper(application)
    val driveClient: GoogleDriveClient = GoogleDriveClient()
    val notificationHelper: BackupNotificationHelper = BackupNotificationHelper(application)
    val backupScheduler: BackupScheduler = BackupScheduler(application)
}

class DriveVaultApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notificationHelper.createChannels()
    }
}
