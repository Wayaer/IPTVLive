package com.iptv.live.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 全局配色，深色为主，适合电视/夜间观看 */
object AppColors {
    val Background = Color(0xFF0A0E14)
    val Surface = Color(0xFF111B2E)
    val SurfaceHigh = Color(0xFF1A2740)

    val Primary = Color(0xFF3B82F6)
    val PrimaryDim = Color(0xFF1D4ED8)

    val TextPrimary = Color(0xFFE8EEF9)
    val TextSecondary = Color(0xFF8FA3BF)
    val Divider = Color(0xFF1F2C42)

    val Error = Color(0xFFEF4444)
    val Success = Color(0xFF34D399)
    val Warning = Color(0xFFFBBF24)
}

private val PhoneColorScheme = darkColorScheme(
    primary = AppColors.Primary,
    onPrimary = Color.White,
    primaryContainer = AppColors.PrimaryDim,
    onPrimaryContainer = Color.White,
    background = AppColors.Background,
    onBackground = AppColors.TextPrimary,
    surface = AppColors.Surface,
    onSurface = AppColors.TextPrimary,
    surfaceVariant = AppColors.SurfaceHigh,
    onSurfaceVariant = AppColors.TextSecondary,
    error = AppColors.Error,
    onError = Color.White,
)

/** 手机端主题（Material3） */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = PhoneColorScheme, content = content)
}
