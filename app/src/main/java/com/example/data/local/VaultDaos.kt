package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface WatchedFolderDao {
    @Query("SELECT * FROM watched_folders ORDER BY addedAt DESC")
    fun observeAllFolders(): Flow<List<WatchedFolderEntity>>

    @Query("SELECT * FROM watched_folders ORDER BY addedAt DESC")
    suspend fun getAllFolders(): List<WatchedFolderEntity>

    @Query("SELECT * FROM watched_folders WHERE isEnabled = 1")
    suspend fun getEnabledFolders(): List<WatchedFolderEntity>

    @Query("SELECT * FROM watched_folders WHERE treeUri = :treeUri LIMIT 1")
    suspend fun getFolderByUri(treeUri: String): WatchedFolderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolder(folder: WatchedFolderEntity)

    @Update
    suspend fun updateFolder(folder: WatchedFolderEntity)

    @Query("UPDATE watched_folders SET isEnabled = :enabled WHERE treeUri = :treeUri")
    suspend fun setFolderEnabled(treeUri: String, enabled: Boolean)

    @Query("DELETE FROM watched_folders WHERE treeUri = :treeUri")
    suspend fun deleteFolder(treeUri: String)
}

@Dao
interface BackupFileDao {
    @Query("SELECT * FROM backup_file_records ORDER BY CASE status WHEN 'UPLOADING' THEN 0 WHEN 'FAILED' THEN 1 WHEN 'PENDING' THEN 2 WHEN 'BACKED_UP' THEN 3 ELSE 4 END, lastModified DESC")
    fun observeAllFiles(): Flow<List<BackupFileRecordEntity>>

    @Query("SELECT * FROM backup_file_records WHERE folderUri = :folderUri")
    suspend fun getFilesForFolder(folderUri: String): List<BackupFileRecordEntity>

    @Query("SELECT * FROM backup_file_records WHERE localKey = :localKey LIMIT 1")
    suspend fun getFileByKey(localKey: String): BackupFileRecordEntity?

    @Query("SELECT * FROM backup_file_records WHERE status IN ('PENDING', 'FAILED', 'UPLOADING') ORDER BY lastModified DESC")
    suspend fun getPendingOrFailedFiles(): List<BackupFileRecordEntity>

    @Query("SELECT * FROM backup_file_records WHERE folderUri = :folderUri AND status IN ('PENDING', 'FAILED', 'UPLOADING') ORDER BY lastModified DESC")
    suspend fun getPendingOrFailedForFolder(folderUri: String): List<BackupFileRecordEntity>

    @Query("SELECT COUNT(*) FROM backup_file_records WHERE folderUri = :folderUri")
    suspend fun countFilesForFolder(folderUri: String): Int

    @Query("SELECT COUNT(*) FROM backup_file_records WHERE folderUri = :folderUri AND status = 'BACKED_UP'")
    suspend fun countBackedUpForFolder(folderUri: String): Int

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM backup_file_records WHERE folderUri = :folderUri")
    suspend fun sumSizeForFolder(folderUri: String): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFiles(files: List<BackupFileRecordEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFile(file: BackupFileRecordEntity)

    @Query("UPDATE backup_file_records SET status = :status, errorMessage = :errorMessage WHERE localKey = :localKey")
    suspend fun updateStatus(localKey: String, status: String, errorMessage: String? = null)

    @Query("UPDATE backup_file_records SET status = 'PENDING', errorMessage = NULL WHERE localKey = :localKey")
    suspend fun resetToPending(localKey: String)

    @Query("UPDATE backup_file_records SET status = 'PENDING', errorMessage = NULL WHERE status = 'UPLOADING'")
    suspend fun resetStuckUploading()

    @Query("DELETE FROM backup_file_records WHERE folderUri = :folderUri")
    suspend fun deleteFilesForFolder(folderUri: String)

    @Query("DELETE FROM backup_file_records")
    suspend fun clearAll()
}

@Dao
interface BackupSessionDao {
    @Query("SELECT * FROM backup_session_logs ORDER BY startedAt DESC LIMIT 50")
    fun observeRecentSessions(): Flow<List<BackupSessionLogEntity>>

    @Insert
    suspend fun insertSession(session: BackupSessionLogEntity): Long

    @Update
    suspend fun updateSession(session: BackupSessionLogEntity)

    @Query("DELETE FROM backup_session_logs")
    suspend fun clearAll()
}
