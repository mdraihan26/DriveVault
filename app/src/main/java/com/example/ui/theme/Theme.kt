package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightColors = lightColorScheme(
    primary = CobaltPrimary,
    onPrimary = Color.White,
    primaryContainer = CobaltContainerLight,
    onPrimaryContainer = CobaltDark,
    secondary = GlacierTeal,
    onSecondary = Color.White,
    secondaryContainer = GlacierTealContainerLight,
    onSecondaryContainer = Color(0xFF005141),
    tertiary = AmberWarning,
    onTertiary = Color.White,
    tertiaryContainer = AmberContainerLight,
    onTertiaryContainer = Color(0xFF78350F),
    error = CoralError,
    onError = Color.White,
    errorContainer = CoralContainerLight,
    onErrorContainer = Color(0xFF7F1D1D),
    background = AlabasterBg,
    onBackground = InkDark,
    surface = SurfaceWhite,
    onSurface = InkDark,
    surfaceVariant = SurfaceTintLight,
    onSurfaceVariant = SlateMuted,
    surfaceContainerLowest = SurfaceWhite,
    surfaceContainerLow = Color(0xFFFAFBFD),
    surfaceContainer = SurfaceTintLight,
    surfaceContainerHigh = SurfaceHighLight,
    outline = OutlineLight,
    outlineVariant = OutlineSubtleLight,
)

private val DarkColors = darkColorScheme(
    primary = CobaltLight,
    onPrimary = Color(0xFF001C5A),
    primaryContainer = CobaltContainerDark,
    onPrimaryContainer = Color(0xFFD5E2FF),
    secondary = GlacierTealBright,
    onSecondary = Color(0xFF00372C),
    secondaryContainer = GlacierTealContainerDark,
    onSecondaryContainer = Color(0xFF8EF4DC),
    tertiary = Color(0xFFFBBF24),
    onTertiary = Color(0xFF451A03),
    tertiaryContainer = AmberContainerDark,
    onTertiaryContainer = Color(0xFFFDE68A),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A),
    errorContainer = CoralContainerDark,
    onErrorContainer = Color(0xFFFECACA),
    background = MidnightBg,
    onBackground = AlabasterText,
    surface = SurfaceNavy,
    onSurface = AlabasterText,
    surfaceVariant = SurfaceNavyHigh,
    onSurfaceVariant = SteelMuted,
    surfaceContainerLowest = MidnightBg,
    surfaceContainerLow = Color(0xFF0F172A),
    surfaceContainer = SurfaceNavy,
    surfaceContainerHigh = SurfaceNavyHigh,
    surfaceContainerHighest = SurfaceNavyHighest,
    outline = OutlineDark,
    outlineVariant = OutlineSubtleDark,
)

val DriveVaultShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun DriveVaultTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColors else LightColors
    MaterialTheme(
        colorScheme = colorScheme,
        typography = DriveVaultTypography,
        shapes = DriveVaultShapes,
        content = content,
    )
}
