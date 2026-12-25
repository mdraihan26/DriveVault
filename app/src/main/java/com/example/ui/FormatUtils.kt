package com.example.ui

import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class FileCategory(val label: String) {
    ALL("All"),
    IMAGES("Images"),
    VIDEOS("Videos"),
    DOCS("Docs"),
    AUDIO("Audio"),
    OTHER("Other"),
}

object FormatUtils {

    private val oneDecimal = DecimalFormat("0.0")

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> "${oneDecimal.format(safe / 1024.0)} KB"
            safe < 1024L * 1024L * 1024L -> "${oneDecimal.format(safe / (1024.0 * 1024.0))} MB"
            else -> "${DecimalFormat("0.00").format(safe / (1024.0 * 1024.0 * 1024.0))} GB"
        }
    }

    fun formatSpeed(bytesPerSecond: Long): String {
        if (bytesPerSecond <= 0L) return "Calculating…"
        return "${formatBytes(bytesPerSecond)}/s"
    }

    fun formatEta(remainingBytes: Long, bytesPerSecond: Long): String {
        if (remainingBytes <= 0L || bytesPerSecond <= 0L) return ""
        val secs = (remainingBytes / bytesPerSecond).coerceAtLeast(1L)
        return when {
            secs < 60 -> "~${secs}s left"
            secs < 3600 -> "~${secs / 60}m ${secs % 60}s left"
            else -> "~${secs / 3600}h ${(secs % 3600) / 60}m left"
        }
    }

    fun formatRelativeTime(timestampMs: Long): String {
        if (timestampMs <= 0L) return "Never"
        val diff = System.currentTimeMillis() - timestampMs
        return when {
            diff < 60_000L -> "Just now"
            diff < 3_600_000L -> "${diff / 60_000L}m ago"
            diff < 86_400_000L -> "${diff / 3_600_000L}h ago"
            diff < 7 * 86_400_000L -> "${diff / 86_400_000L}d ago"
            else -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(timestampMs))
        }
    }

    fun formatDateTime(timestampMs: Long): String {
        if (timestampMs <= 0L) return "—"
        return SimpleDateFormat("MMM d • h:mm a", Locale.getDefault()).format(Date(timestampMs))
    }

    fun formatIntervalLabel(minutes: Int): String = when (minutes) {
        15 -> "Every 15 min"
        60 -> "Every hour"
        360 -> "Every 6 hours"
        720 -> "Every 12 hours"
        1440 -> "Every 24 hours"
        4320 -> "Every 3 days"
        10080 -> "Every 7 days"
        else -> "Every $minutes min"
    }

    fun categorizeMime(mimeType: String, fileName: String): FileCategory {
        val m = mimeType.lowercase()
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when {
            m.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "raw") -> FileCategory.IMAGES
            m.startsWith("video/") || ext in setOf("mp4", "mkv", "mov", "avi", "webm", "3gp") -> FileCategory.VIDEOS
            m.startsWith("audio/") || ext in setOf("mp3", "m4a", "wav", "flac", "ogg", "aac") -> FileCategory.AUDIO
            m.contains("pdf") || m.contains("document") || m.contains("word") ||
                m.contains("sheet") || m.contains("presentation") || m.startsWith("text/") ||
                ext in setOf("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "csv", "md") -> FileCategory.DOCS
            else -> FileCategory.OTHER
        }
    }
}
