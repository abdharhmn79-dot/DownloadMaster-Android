package com.downloadmaster.core.designsystem

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF1F55D6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE6FF),
    onPrimaryContainer = Color(0xFF0B1F52),
    secondaryContainer = Color(0xFFD5F1E7),
    onSecondaryContainer = Color(0xFF07382A),
    tertiary = Color(0xFF0F8A68),
    background = Color(0xFFF7F9FC),
    onBackground = Color(0xFF10203A),
    surface = Color(0xFFF7F9FC),
    onSurface = Color(0xFF10203A),
    surfaceVariant = Color(0xFFE5EAF3),
    onSurfaceVariant = Color(0xFF47546B),
    surfaceContainer = Color(0xFFEDF1F8),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF9DB8FF),
    onPrimary = Color(0xFF062A78),
    primaryContainer = Color(0xFF173B8F),
    onPrimaryContainer = Color(0xFFDCE6FF),
    secondaryContainer = Color(0xFF124D3C),
    onSecondaryContainer = Color(0xFFC4F2E1),
    tertiary = Color(0xFF65D6B0),
    background = Color(0xFF0E1626),
    onBackground = Color(0xFFE3E9F5),
    surface = Color(0xFF0E1626),
    onSurface = Color(0xFFE3E9F5),
    surfaceVariant = Color(0xFF283449),
    onSurfaceVariant = Color(0xFFBAC5D9),
    surfaceContainer = Color(0xFF172135),
)

@Composable
fun DownloadMasterTheme(darkTheme: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) Dark else Light, content = content)
}
