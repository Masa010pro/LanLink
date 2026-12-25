package com.lanlink.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.lanlink.domain.model.AvatarColorPreset

object LanLinkColors {
    val SurfaceDark = Color(0xFF0B0F14)
    val CardDark = Color(0xFF131A24)
    val ElevatedDark = Color(0xFF1B2533)
    val BorderDark = Color(0xFF243041)

    val SurfaceLight = Color(0xFFF4F6F9)
    val CardLight = Color(0xFFFFFFFF)
    val BorderLight = Color(0xFFE2E8F0)

    val SkyPrimary = Color(0xFF0EA5E9)
    val BlueAccent = Color(0xFF2563EB)
    val EmeraldOnline = Color(0xFF10B981)
    val AmberWarning = Color(0xFFF59E0B)
    val RoseDanger = Color(0xFFF43F5E)
}

private val DarkColors = darkColorScheme(
    primary = LanLinkColors.SkyPrimary,
    onPrimary = Color.White,
    secondary = LanLinkColors.EmeraldOnline,
    onSecondary = Color.White,
    tertiary = LanLinkColors.AmberWarning,
    background = LanLinkColors.SurfaceDark,
    onBackground = Color(0xFFF1F5F9),
    surface = LanLinkColors.CardDark,
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = LanLinkColors.ElevatedDark,
    onSurfaceVariant = Color(0xFF94A3B8),
    outline = LanLinkColors.BorderDark,
    error = LanLinkColors.RoseDanger
)

private val LightColors = lightColorScheme(
    primary = LanLinkColors.BlueAccent,
    onPrimary = Color.White,
    secondary = LanLinkColors.EmeraldOnline,
    onSecondary = Color.White,
    tertiary = LanLinkColors.AmberWarning,
    background = LanLinkColors.SurfaceLight,
    onBackground = Color(0xFF0F172A),
    surface = LanLinkColors.CardLight,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF64748B),
    outline = LanLinkColors.BorderLight,
    error = LanLinkColors.RoseDanger
)

fun AvatarColorPreset.toGradientBrush(): Brush {
    val start = Color(android.graphics.Color.parseColor(hexStart))
    val end = Color(android.graphics.Color.parseColor(hexEnd))
    return Brush.linearGradient(listOf(start, end))
}

@Composable
fun LanLinkTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
