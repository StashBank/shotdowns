package ua.svitlo.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

data class SchedulePalette(
    val powerOn: Color,
    val powerOff: Color,
    val now: Color,
    val mute: Color,
    val line: Color,
)

private val LightPalette = SchedulePalette(
    powerOn = Color(0xFFBFE3DC),
    powerOff = Color(0xFF1B2A41),
    now = Color(0xFFF2A900),
    mute = Color(0xFF5B6B7D),
    line = Color(0xFFD5DDE5),
)

private val DarkPalette = SchedulePalette(
    powerOn = Color(0xFF2C6F66),
    powerOff = Color(0xFF05090F),
    now = Color(0xFFF2A900),
    mute = Color(0xFF92A3B5),
    line = Color(0xFF2A3A4F),
)

val LocalSchedulePalette = staticCompositionLocalOf { LightPalette }

private val LightColors = lightColorScheme(
    primary = Color(0xFF1B2A41),
    onPrimary = Color.White,
    background = Color(0xFFEDF1F4),
    onBackground = Color(0xFF101C2C),
    surface = Color.White,
    onSurface = Color(0xFF101C2C),
    surfaceVariant = Color(0xFFEDF1F4),
    outline = Color(0xFFD5DDE5),
    error = Color(0xFFB3261E),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFE8EEF4),
    onPrimary = Color(0xFF101C2C),
    background = Color(0xFF0D1520),
    onBackground = Color(0xFFE8EEF4),
    surface = Color(0xFF162233),
    onSurface = Color(0xFFE8EEF4),
    outline = Color(0xFF2A3A4F),
    error = Color(0xFFFFB4AB),
)

@Composable
fun SvitloTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    CompositionLocalProvider(LocalSchedulePalette provides if (dark) DarkPalette else LightPalette) {
        MaterialTheme(
            colorScheme = if (dark) DarkColors else LightColors,
            content = content,
        )
    }
}
