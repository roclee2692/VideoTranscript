package dev.videotranscript.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import dev.videotranscript.core.model.ThemeMode

private val LightColors = lightColorScheme(
    primary = Color(0xFF0F4C81),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E8FF),
    onPrimaryContainer = Color(0xFF001C38),
    secondary = Color(0xFF4B607C),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD3E4FF),
    onSecondaryContainer = Color(0xFF071E36),
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE9EFF6),
    onSurfaceVariant = Color(0xFF475569),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF93C5FD),
    onPrimary = Color(0xFF002F5C),
    primaryContainer = Color(0xFF0F4C81),
    onPrimaryContainer = Color(0xFFD6E8FF),
    secondary = Color(0xFFB3C7E6),
    onSecondary = Color(0xFF1D324B),
    secondaryContainer = Color(0xFF344963),
    onSecondaryContainer = Color(0xFFD3E4FF),
    background = Color(0xFF0E141B),
    onBackground = Color(0xFFE2E8F0),
    surface = Color(0xFF141C24),
    onSurface = Color(0xFFE2E8F0),
    surfaceVariant = Color(0xFF1E2936),
    onSurfaceVariant = Color(0xFF94A3B8),
)

private fun amoledColors(baseDark: androidx.compose.material3.ColorScheme) = baseDark.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF080A0D),
    surfaceContainer = Color(0xFF0F1318),
    surfaceContainerHigh = Color(0xFF161B22),
    surfaceContainerHighest = Color(0xFF1E242D),
)

@Composable
fun VideoTranscriptTheme(
    themeMode: ThemeMode,
    dynamicColor: Boolean,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
        ThemeMode.SYSTEM -> systemDark
    }

    val baseScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        useDark -> DarkColors
        else -> LightColors
    }

    val colorScheme = if (themeMode == ThemeMode.AMOLED) {
        amoledColors(baseScheme)
    } else {
        baseScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
