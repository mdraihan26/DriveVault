package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.rounded.AutoMode
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.backup.ActiveBackupProgress
import com.example.backup.BackupPhase
import com.example.data.local.BackupPreferences
import com.example.data.local.BackupSessionLogEntity
import com.example.data.local.BackupSessionStatus
import com.example.ui.FileStatusFilter
import com.example.ui.FormatUtils
import com.example.ui.VaultDashboardStats
import com.example.ui.components.CircularHealthGauge
import com.example.ui.components.DriveQuotaBar
import com.example.ui.components.LiveBackupProgressCard
import com.example.ui.components.NotificationPermissionBanner
import com.example.ui.components.SectionHeader
import com.example.ui.theme.CobaltDark
import com.example.ui.theme.GlacierTealBright
import com.example.ui.theme.JetBrainsMono
import com.example.update.AppUpdateInfo
import androidx.compose.material.icons.rounded.SystemUpdate
import kotlinx.coroutines.delay

@Composable
fun HomeScreen(
    prefs: BackupPreferences,
    stats: VaultDashboardStats,
    activeProgress: ActiveBackupProgress,
    latestSession: BackupSessionLogEntity?,
    folderCount: Int,
    hasNotificationPermission: Boolean,
    isConnectingAccount: Boolean,
    availableUpdate: AppUpdateInfo?,
    onDownloadUpdate: (String) -> Unit,
    onDismissUpdate: () -> Unit,
    onBackUpNow: () -> Unit,
    onCancelBackup: () -> Unit,
    onConnectDrive: () -> Unit,
    onAddFolder: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenFoldersTab: () -> Unit,
    onOpenFilesTab: (FileStatusFilter) -> Unit,
    onOpenSettingsTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val previewLogoPainter = if (LocalInspectionMode.current) painterResource(R.drawable.ic_drivevault_logo) else null
    val previewHeroPainter = if (LocalInspectionMode.current) painterResource(R.drawable.img_drive_vault_hero) else null

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top Brand Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AsyncImage(
                            model = R.drawable.ic_drivevault_logo,
                            contentDescription = stringResource(R.string.cd_app_logo),
                            placeholder = previewLogoPainter,
                            error = previewLogoPainter,
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Crop,
                        )
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                            Text(
                                text = if (prefs.lastBackupTimestamp > 0L) {
                                    "Last backup ${FormatUtils.formatRelativeTime(prefs.lastBackupTimestamp)}"
                                } else {
                                    "Automatic Google Drive backup"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                if (!hasNotificationPermission) onRequestNotifications() else onOpenSettingsTab()
                            },
                            modifier = Modifier.testTag("home_notification_button"),
                        ) {
                            Icon(
                                imageVector = if (hasNotificationPermission) {
                                    Icons.Outlined.NotificationsActive
                                } else {
                                    Icons.Outlined.NotificationsOff
                                },
                                contentDescription = stringResource(R.string.cd_notification_bell),
                                tint = if (hasNotificationPermission) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.tertiary
                                },
                            )
                        }
                    }
                }
            }

            // Animated Hero Banner Card with twin upload streams, rotating orbital arc & 100%→0% completion animation
            item {
                val heroTransition = rememberInfiniteTransition(label = "hero_vault_motion")
                val bgScale by heroTransition.animateFloat(
                    initialValue = 1.04f,
                    targetValue = 1.12f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 6800, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "hero_bg_scale",
                )
                val bgShiftX by heroTransition.animateFloat(
                    initialValue = -12f,
                    targetValue = 12f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 8200, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "hero_bg_shift_x",
                )
                val streamProgress by heroTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(
                            durationMillis = if (activeProgress.isRunning) 1350 else 3600,
                            easing = LinearEasing,
                        ),
                        repeatMode = RepeatMode.Restart,
                    ),
                    label = "hero_stream_progress",
                )
                val orbitAngle by heroTransition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(
                            durationMillis = if (activeProgress.isRunning) 1800 else 9000,
                            easing = LinearEasing,
                        ),
                        repeatMode = RepeatMode.Restart,
                    ),
                    label = "hero_orbit_angle",
                )
                val pulseScale by heroTransition.animateFloat(
                    initialValue = 0.85f,
                    targetValue = 1.40f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(
                            durationMillis = if (activeProgress.isRunning) 600 else 1350,
                            easing = FastOutSlowInEasing,
                        ),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "hero_dot_pulse",
                )
                val haloAlpha by heroTransition.animateFloat(
                    initialValue = 0.16f,
                    targetValue = if (activeProgress.isRunning) 0.52f else 0.30f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(
                            durationMillis = if (activeProgress.isRunning) 850 else 2100,
                            easing = FastOutSlowInEasing,
                        ),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "hero_gauge_halo",
                )

                val isSyncingNow = activeProgress.isRunning
                val isCompletedPhase = activeProgress.phase == BackupPhase.COMPLETED && !isSyncingNow
                val isAutoActive = prefs.autoBackupEnabled && prefs.isAccountConnected

                // Smooth 100% -> 0% completion reset animation with "Backup Completed" celebration
                val completionGauge = remember { Animatable(0f) }
                var showCompletedCelebration by remember { mutableStateOf(false) }

                LaunchedEffect(activeProgress.phase, isSyncingNow) {
                    if (activeProgress.phase == BackupPhase.COMPLETED && !isSyncingNow) {
                        showCompletedCelebration = true
                        completionGauge.snapTo(1f)
                        delay(1800L)
                        completionGauge.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
                        )
                    } else if (isSyncingNow) {
                        showCompletedCelebration = false
                    } else if (activeProgress.phase == BackupPhase.IDLE || activeProgress.phase == BackupPhase.CANCELLED) {
                        showCompletedCelebration = false
                    }
                }

                val liveRemainingBytes = (
                    activeProgress.totalBytesPlanned - (activeProgress.totalBytesUploaded + activeProgress.currentFileBytesSent)
                    ).coerceAtLeast(0L)
                val liveEta = if (isSyncingNow) {
                    FormatUtils.formatEta(liveRemainingBytes, activeProgress.bytesPerSecond)
                } else {
                    ""
                }

                val displayedProgress = when {
                    showCompletedCelebration -> completionGauge.value
                    isSyncingNow && activeProgress.totalFiles > 0 -> activeProgress.overallProgressFraction
                    else -> stats.syncedRatio
                }.coerceIn(0f, 1f)
                val displayedPct = (displayedProgress * 100f).toInt().coerceIn(0, 100)

                val cyanStreamColor = Color(0xFF60A5FA)
                val accentColor = if (showCompletedCelebration) Color(0xFF34D399) else GlacierTealBright

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(26.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(26.dp)),
                    ) {
                        // Gentle floating/breathing background artwork
                        AsyncImage(
                            model = R.drawable.img_drive_vault_hero,
                            contentDescription = stringResource(R.string.cd_hero_banner),
                            placeholder = previewHeroPainter,
                            error = previewHeroPainter,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = bgScale
                                    scaleY = bgScale
                                    translationX = bgShiftX
                                },
                            contentScale = ContentScale.Crop,
                        )
                        // Rich cobalt scrim on left for crisp high-contrast text
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.horizontalGradient(
                                        colorStops = arrayOf(
                                            0.0f to CobaltDark.copy(alpha = 0.94f),
                                            0.55f to CobaltDark.copy(alpha = 0.72f),
                                            1.0f to CobaltDark.copy(alpha = 0.16f),
                                        ),
                                    ),
                                ),
                        )
                        // Animated twin curved upload streams, comet orbs & ambient shimmer beam
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height

                            fun drawStream(
                                start: Offset,
                                c1: Offset,
                                c2: Offset,
                                end: Offset,
                                color: Color,
                                phaseOffset: Float,
                                count: Int,
                            ) {
                                val path = Path().apply {
                                    moveTo(start.x, start.y)
                                    cubicTo(c1.x, c1.y, c2.x, c2.y, end.x, end.y)
                                }
                                drawPath(
                                    path = path,
                                    color = color.copy(alpha = if (isSyncingNow) 0.42f else 0.16f),
                                    style = Stroke(width = 2.6f, cap = StrokeCap.Round),
                                )
                                for (i in 0 until count) {
                                    val t = (streamProgress + phaseOffset + i.toFloat() / count) % 1f
                                    val inv = 1f - t
                                    val x = inv * inv * inv * start.x +
                                        3f * inv * inv * t * c1.x +
                                        3f * inv * t * t * c2.x +
                                        t * t * t * end.x
                                    val y = inv * inv * inv * start.y +
                                        3f * inv * inv * t * c1.y +
                                        3f * inv * t * t * c2.y +
                                        t * t * t * end.y
                                    val fade = kotlin.math.sin(t * Math.PI).toFloat().coerceIn(0f, 1f)
                                    drawCircle(
                                        color = color.copy(alpha = fade * if (isSyncingNow) 0.35f else 0.18f),
                                        radius = if (isSyncingNow) 14f else 10f,
                                        center = Offset(x, y),
                                    )
                                    drawCircle(
                                        color = color.copy(alpha = fade * if (isSyncingNow) 0.96f else 0.65f),
                                        radius = if (isSyncingNow) 6.5f else 4.5f,
                                        center = Offset(x, y),
                                    )
                                    drawCircle(
                                        color = Color.White.copy(alpha = fade * 0.9f),
                                        radius = 2.2f,
                                        center = Offset(x, y),
                                    )
                                }
                            }

                            drawStream(
                                start = Offset(w * 0.44f, h * 0.80f),
                                c1 = Offset(w * 0.60f, h * 0.72f),
                                c2 = Offset(w * 0.64f, h * 0.34f),
                                end = Offset(w * 0.84f, h * 0.30f),
                                color = accentColor,
                                phaseOffset = 0f,
                                count = if (isSyncingNow) 5 else 3,
                            )
                            drawStream(
                                start = Offset(w * 0.46f, h * 0.86f),
                                c1 = Offset(w * 0.68f, h * 0.82f),
                                c2 = Offset(w * 0.70f, h * 0.46f),
                                end = Offset(w * 0.87f, h * 0.36f),
                                color = cyanStreamColor,
                                phaseOffset = 0.25f,
                                count = if (isSyncingNow) 4 else 2,
                            )

                            // Ambient diagonal shimmer sweep
                            val beamX = (streamProgress * 1.5f - 0.25f) * w
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.White.copy(alpha = if (isSyncingNow) 0.12f else 0.05f),
                                        Color.Transparent,
                                    ),
                                    startX = beamX - w * 0.16f,
                                    endX = beamX + w * 0.16f,
                                ),
                            )
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 20.dp, vertical = 18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Surface(
                                    color = when {
                                        showCompletedCelebration -> accentColor.copy(alpha = 0.30f)
                                        isSyncingNow || isAutoActive -> accentColor.copy(alpha = 0.24f)
                                        else -> Color.White.copy(alpha = 0.18f)
                                    },
                                    shape = RoundedCornerShape(99.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (showCompletedCelebration) {
                                            Icon(
                                                imageVector = Icons.Rounded.CheckCircle,
                                                contentDescription = "Backup completed",
                                                tint = accentColor,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .graphicsLayer {
                                                        if (isAutoActive || isSyncingNow) {
                                                            scaleX = pulseScale
                                                            scaleY = pulseScale
                                                        }
                                                    }
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (isAutoActive || isSyncingNow) {
                                                            accentColor
                                                        } else {
                                                            Color.White.copy(alpha = 0.8f)
                                                        },
                                                    ),
                                            )
                                        }
                                        Text(
                                            text = when {
                                                showCompletedCelebration -> "BACKUP COMPLETED"
                                                isSyncingNow -> "SYNCING FAST"
                                                isAutoActive -> stringResource(R.string.hero_badge_auto_on)
                                                else -> stringResource(R.string.hero_badge_auto_off)
                                            },
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = Color.White,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                        )
                                    }
                                }
                                Text(
                                    text = if (showCompletedCelebration) {
                                        "Backup Completed!"
                                    } else {
                                        stringResource(R.string.hero_title)
                                    },
                                    style = MaterialTheme.typography.headlineSmall.copy(
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                    ),
                                    maxLines = 2,
                                )
                                Text(
                                    text = when {
                                        showCompletedCelebration -> activeProgress.statusMessage.ifBlank {
                                            "All files are safely backed up in Google Drive"
                                        }
                                        isSyncingNow && activeProgress.totalFiles > 0 -> buildString {
                                            append("${activeProgress.completedFiles}/${activeProgress.totalFiles}")
                                            if (liveEta.isNotBlank()) append(" • $liveEta")
                                            else append(" • ${FormatUtils.formatSpeed(activeProgress.bytesPerSecond)}")
                                        }
                                        stats.totalFiles > 0 -> "${stats.backedUpFiles} of ${stats.totalFiles} files • ${FormatUtils.formatBytes(stats.backedUpBytes)}"
                                        else -> stringResource(R.string.hero_subtitle)
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = Color.White.copy(alpha = 0.92f),
                                        fontFamily = if (stats.totalFiles > 0 || isSyncingNow) JetBrainsMono else MaterialTheme.typography.bodySmall.fontFamily,
                                    ),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Spacer(modifier = Modifier.width(14.dp))

                            Box(contentAlignment = Alignment.Center) {
                                // Breathing halo behind the circular gauge
                                Box(
                                    modifier = Modifier
                                        .size(104.dp)
                                        .graphicsLayer {
                                            scaleX = 0.95f + (haloAlpha * 0.28f)
                                            scaleY = 0.95f + (haloAlpha * 0.28f)
                                        }
                                        .clip(CircleShape)
                                        .background(
                                            Brush.radialGradient(
                                                colors = listOf(
                                                    accentColor.copy(alpha = haloAlpha),
                                                    Color.Transparent,
                                                ),
                                            ),
                                        ),
                                )
                                // Rotating orbital arc around the circular gauge
                                Canvas(modifier = Modifier.size(100.dp)) {
                                    val strokeW = 2.5.dp.toPx()
                                    val inset = strokeW / 2f
                                    drawArc(
                                        color = accentColor.copy(alpha = if (isSyncingNow) 0.90f else 0.42f),
                                        startAngle = orbitAngle,
                                        sweepAngle = if (isSyncingNow) 95f else 60f,
                                        useCenter = false,
                                        topLeft = Offset(inset, inset),
                                        size = Size(size.width - strokeW, size.height - strokeW),
                                        style = Stroke(width = strokeW, cap = StrokeCap.Round),
                                    )
                                    drawArc(
                                        color = cyanStreamColor.copy(alpha = if (isSyncingNow) 0.65f else 0.28f),
                                        startAngle = orbitAngle + 180f,
                                        sweepAngle = 45f,
                                        useCenter = false,
                                        topLeft = Offset(inset, inset),
                                        size = Size(size.width - strokeW, size.height - strokeW),
                                        style = Stroke(width = strokeW, cap = StrokeCap.Round),
                                    )
                                }
                                CircularHealthGauge(
                                    progress = displayedProgress,
                                    size = 86.dp,
                                    progressColor = accentColor,
                                    centerLabel = if (isCompletedPhase && displayedPct == 0) "DONE" else "$displayedPct%",
                                    centerSublabel = when {
                                        showCompletedCelebration -> if (displayedPct > 0) "DONE" else "SAFE"
                                        isSyncingNow -> "LIVE"
                                        else -> "SAFE"
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // Notification Permission Alert Banner (Android 13+)
            if (!hasNotificationPermission) {
                item {
                    NotificationPermissionBanner(onEnableClick = onRequestNotifications)
                }
            }

            // GitHub Releases Update Available Banner
            if (availableUpdate != null) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.2f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SystemUpdate,
                                    contentDescription = "App update available",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Update available • v${availableUpdate.versionName}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Text(
                                    text = "Tap Update to download the latest APK.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                                )
                            }
                            Button(
                                onClick = { onDownloadUpdate(availableUpdate.downloadUrl) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.secondary,
                                    contentColor = Color.White,
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.testTag("download_update_button"),
                            ) {
                                Text("Update", maxLines = 1)
                            }
                        }
                    }
                }
            }

            // Live Backup Progress Card
            item {
                AnimatedVisibility(
                    visible = activeProgress.isRunning,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    LiveBackupProgressCard(
                        progress = activeProgress,
                        onCancel = onCancelBackup,
                    )
                }
            }

            // Primary Smart Action Row
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val primaryText = when {
                        activeProgress.isRunning -> "Backing Up…"
                        !prefs.isAccountConnected -> stringResource(R.string.action_connect_drive)
                        folderCount == 0 -> stringResource(R.string.action_add_folder)
                        else -> stringResource(R.string.action_back_up_now)
                    }
                    Button(
                        onClick = {
                            when {
                                activeProgress.isRunning -> Unit
                                !prefs.isAccountConnected -> onConnectDrive()
                                folderCount == 0 -> onAddFolder()
                                else -> onBackUpNow()
                            }
                        },
                        enabled = !activeProgress.isRunning && !isConnectingAccount,
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(vertical = 15.dp, horizontal = 18.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("primary_backup_cta"),
                    ) {
                        if (isConnectingAccount || activeProgress.isRunning) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Icon(
                                imageVector = when {
                                    !prefs.isAccountConnected -> Icons.Outlined.CloudQueue
                                    folderCount == 0 -> Icons.Outlined.CreateNewFolder
                                    else -> Icons.Rounded.Backup
                                },
                                contentDescription = stringResource(R.string.cd_back_up_icon),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = primaryText,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                        )
                    }

                    FilledTonalButton(
                        onClick = onAddFolder,
                        shape = RoundedCornerShape(16.dp),
                        contentPadding = PaddingValues(vertical = 15.dp, horizontal = 14.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ),
                        modifier = Modifier.testTag("quick_add_folder_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CreateNewFolder,
                            contentDescription = stringResource(R.string.cd_add_folder),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // Status Metric Trio (tappable to jump into filtered Files tab)
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StatTile(
                        label = "Synced",
                        value = stats.backedUpFiles.toString(),
                        icon = Icons.Rounded.CloudDone,
                        accent = MaterialTheme.colorScheme.secondary,
                        onClick = { onOpenFilesTab(FileStatusFilter.BACKED_UP) },
                        modifier = Modifier.weight(1f),
                    )
                    StatTile(
                        label = "Pending",
                        value = stats.pendingFiles.toString(),
                        icon = Icons.Rounded.Schedule,
                        accent = MaterialTheme.colorScheme.tertiary,
                        onClick = { onOpenFilesTab(FileStatusFilter.PENDING) },
                        modifier = Modifier.weight(1f),
                    )
                    StatTile(
                        label = "Failed",
                        value = stats.failedFiles.toString(),
                        icon = Icons.Rounded.ErrorOutline,
                        accent = if (stats.failedFiles > 0) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        onClick = { onOpenFilesTab(FileStatusFilter.FAILED) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Drive Quota or Setup Checklist
            if (prefs.isAccountConnected && folderCount > 0 && hasNotificationPermission) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.5.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = prefs.connectedName ?: "Google Drive",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = prefs.connectedEmail.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(99.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoMode,
                                            contentDescription = "Auto schedule",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = FormatUtils.formatIntervalLabel(prefs.intervalMinutes),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = MaterialTheme.colorScheme.primary,
                                            ),
                                        )
                                    }
                                }
                            }
                            DriveQuotaBar(
                                usedBytes = prefs.quotaUsedBytes,
                                limitBytes = prefs.quotaLimitBytes,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Drive folder: ${prefs.driveRootFolderName}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "$folderCount folder(s)",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.clickable(onClick = onOpenFoldersTab),
                                )
                            }
                        }
                    }
                }
            } else {
                item {
                    SectionHeader(title = "Quick Setup")
                    Spacer(modifier = Modifier.height(8.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    ) {
                        Column {
                            SetupChecklistRow(
                                title = "Connect Google Drive",
                                subtitle = prefs.connectedEmail ?: "Authorize secure Drive backup access",
                                completed = prefs.isAccountConnected,
                                onClick = onConnectDrive,
                            )
                            HorizontalHairline()
                            SetupChecklistRow(
                                title = "Select storage folders",
                                subtitle = if (folderCount > 0) {
                                    "$folderCount folder(s) selected for all-file backup"
                                } else {
                                    "Pick DCIM, Documents, Downloads, or any folder"
                                },
                                completed = folderCount > 0,
                                onClick = onAddFolder,
                            )
                            HorizontalHairline()
                            SetupChecklistRow(
                                title = "Enable live notifications",
                                subtitle = if (hasNotificationPermission) {
                                    "Progress notifications are active"
                                } else {
                                    "Track uploads right from your notification shade"
                                },
                                completed = hasNotificationPermission,
                                onClick = onRequestNotifications,
                            )
                        }
                    }
                }
            }

            // Recent Backup Activity Card
            item {
                SectionHeader(
                    title = "Latest Activity",
                    actionLabel = "View all",
                    onActionClick = { onOpenFilesTab(FileStatusFilter.ALL) },
                )
                Spacer(modifier = Modifier.height(4.dp))
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenFilesTab(FileStatusFilter.ALL) },
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    if (latestSession == null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderCopy,
                                    contentDescription = "No activity yet",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "No backups run yet",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = "Complete setup and tap Back Up Now to start your first sync.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        val badgeColor = when (latestSession.statusEnum) {
                            BackupSessionStatus.COMPLETED -> MaterialTheme.colorScheme.secondary
                            BackupSessionStatus.PARTIAL -> MaterialTheme.colorScheme.tertiary
                            BackupSessionStatus.FAILED -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.primary
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(badgeColor.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudDone,
                                    contentDescription = "Latest session status",
                                    tint = badgeColor,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${latestSession.triggerEnum.name.lowercase().replaceFirstChar { it.uppercase() }} backup • ${FormatUtils.formatRelativeTime(latestSession.startedAt)}",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = latestSession.summary.ifBlank { "${latestSession.filesUploaded} uploaded" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = "Open history",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun StatTile(
    label: String,
    value: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.5.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = accent,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SetupChecklistRow(
    title: String,
    subtitle: String,
    completed: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !completed, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = if (completed) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = if (completed) "Completed" else "Pending step",
            tint = if (completed) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(24.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!completed) {
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "Complete step",
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun HorizontalHairline() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 52.dp)
            .height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant),
    )
}
