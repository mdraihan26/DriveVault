package com.example.backup

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ForegroundInfo
import androidx.work.WorkManager
import com.example.MainActivity
import com.example.R
import java.util.UUID

class BackupNotificationHelper(private val context: Context) {

    companion object {
        const val CHANNEL_PROGRESS_ID = "backup_progress_lockscreen_v2"
        const val CHANNEL_STATUS_ID = "backup_status_channel"

        const val NOTIFICATION_ID_PROGRESS = 1001
        const val NOTIFICATION_ID_STATUS = 1002
        const val NOTIFICATION_ID_AUTH = 1003
        const val NOTIFICATION_ID_UPDATE = 1005
    }

    fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return

            val progressChannel = NotificationChannel(
                CHANNEL_PROGRESS_ID,
                context.getString(R.string.notif_channel_progress_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.notif_channel_progress_desc)
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }

            val statusChannel = NotificationChannel(
                CHANNEL_STATUS_ID,
                context.getString(R.string.notif_channel_status_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.notif_channel_status_desc)
                setShowBadge(true)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }

            manager.createNotificationChannel(progressChannel)
            manager.createNotificationChannel(statusChannel)
        }
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    fun buildForegroundInfo(
        workId: UUID,
        title: String,
        contentText: String,
        progressPercent: Int,
        indeterminate: Boolean,
        subText: String? = null,
    ): ForegroundInfo {
        val cancelIntent = createInstantCancelPendingIntent()

        val notification = NotificationCompat.Builder(context, CHANNEL_PROGRESS_ID)
            .setSmallIcon(R.drawable.ic_stat_backup)
            .setContentTitle(title)
            .setContentText(contentText)
            .apply {
                if (!subText.isNullOrBlank()) setSubText(subText)
            }
            .setStyle(NotificationCompat.BigTextStyle().bigText(contentText))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setProgress(100, progressPercent.coerceIn(0, 100), indeterminate)
            .setContentIntent(createOpenAppPendingIntent())
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                context.getString(R.string.notif_action_cancel),
                cancelIntent,
            )
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID_PROGRESS, notification)
        }
    }

    fun updateProgressNotification(
        workId: UUID,
        title: String,
        contentText: String,
        progressPercent: Int,
        indeterminate: Boolean,
        subText: String? = null,
    ) {
        if (!hasNotificationPermission()) return
        val info = buildForegroundInfo(workId, title, contentText, progressPercent, indeterminate, subText)
        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_PROGRESS, info.notification)
        }
    }

    fun cancelProgressNotification() {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID_PROGRESS)
        }
    }

    private fun createInstantCancelPendingIntent(): PendingIntent {
        val intent = Intent(context, CancelBackupReceiver::class.java)
        return PendingIntent.getBroadcast(
            context,
            NOTIFICATION_ID_PROGRESS,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun postCompletionNotification(
        title: String,
        message: String,
    ) {
        if (!hasNotificationPermission()) return
        val notification = NotificationCompat.Builder(context, CHANNEL_STATUS_ID)
            .setSmallIcon(R.drawable.ic_stat_backup)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(createOpenAppPendingIntent())
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_STATUS, notification)
        }
    }

    fun postAuthRequiredNotification() {
        if (!hasNotificationPermission()) return
        val notification = NotificationCompat.Builder(context, CHANNEL_STATUS_ID)
            .setSmallIcon(R.drawable.ic_stat_backup)
            .setContentTitle(context.getString(R.string.notif_title_auth_needed))
            .setContentText(context.getString(R.string.notif_text_auth_needed))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(createOpenAppPendingIntent())
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_AUTH, notification)
        }
    }

    fun postUpdateAvailableNotification(versionName: String, downloadUrl: String) {
        if (!hasNotificationPermission()) return
        if (!downloadUrl.startsWith("https://")) return

        val viewIntent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(downloadUrl)).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID_UPDATE,
            viewIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_STATUS_ID)
            .setSmallIcon(R.drawable.ic_stat_backup)
            .setContentTitle("DriveVault v$versionName available")
            .setContentText("Tap to download the latest APK update from GitHub Releases.")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_UPDATE, notification)
        }
    }

    private fun createOpenAppPendingIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
