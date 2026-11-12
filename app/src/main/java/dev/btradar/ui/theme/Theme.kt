package dev.btradar.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import dev.btradar.domain.Proximity

object RadarColors {
    val Background = Color(0xFF050B0A)
    val Surface = Color(0xFF0B1614)
    val SurfaceHigh = Color(0xFF12211E)
    val Outline = Color(0xFF1E3A33)
    val Grid = Color(0xFF1C4A3D)
    val Primary = Color(0xFF3DFFB0)
    val Secondary = Color(0xFF2EC4FF)
    val Warning = Color(0xFFFFC857)
    val Error = Color(0xFFFF5370)
    val Text = Color(0xFFE2F5EE)
    val TextMuted = Color(0xFF7FA89A)
    val TextDim = Color(0xFF4F6E64)
}

val Mono = FontFamily.Monospace

fun proximityColor(p: Proximity): Color = when (p) {
    Proximity.IMMEDIATE -> Color(0xFFFF6B6B)
    Proximity.NEAR -> Color(0xFFFFC857)
    Proximity.MEDIUM -> Color(0xFF3DFFB0)
    Proximity.FAR -> Color(0xFF2EC4FF)
    Proximity.EDGE -> Color(0xFF6C8A96)
}

private val scheme = darkColorScheme(
    primary = RadarColors.Primary,
    onPrimary = Color(0xFF00281A),
    primaryContainer = Color(0xFF0F3A2C),
    onPrimaryContainer = RadarColors.Primary,
    secondary = RadarColors.Secondary,
    onSecondary = Color(0xFF00243A),
    secondaryContainer = Color(0xFF0E2E3D),
    onSecondaryContainer = RadarColors.Secondary,
    tertiary = RadarColors.Warning,
    background = RadarColors.Background,
    onBackground = RadarColors.Text,
    surface = RadarColors.Background,
    onSurface = RadarColors.Text,
    surfaceVariant = RadarColors.SurfaceHigh,
    onSurfaceVariant = RadarColors.TextMuted,
    surfaceContainerLowest = RadarColors.Background,
    surfaceContainerLow = RadarColors.Surface,
    surfaceContainer = RadarColors.Surface,
    surfaceContainerHigh = RadarColors.SurfaceHigh,
    surfaceContainerHighest = Color(0xFF172A26),
    outline = RadarColors.Outline,
    outlineVariant = Color(0xFF14261F),
    error = RadarColors.Error,
)

@Composable
fun BtRadarTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}
