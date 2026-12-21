package com.rawbridge.r50.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// High-contrast photography-oriented AMOLED dark palette inspired by Canon red accents + cool cyan highlights.
private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF4FC3F7),
    onPrimary = Color(0xFF002538),
    primaryContainer = Color(0xFF004B6E),
    onPrimaryContainer = Color(0xFFCDEEFF),
    secondary = Color(0xFFB0BEC5),
    onSecondary = Color(0xFF1C272C),
    secondaryContainer = Color(0xFF2B373E),
    onSecondaryContainer = Color(0xFFDCE5EA),
    tertiary = Color(0xFFFFB74D),
    onTertiary = Color(0xFF3E2200),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF440008),
    errorContainer = Color(0xFF5C1519),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF080A0D),
    onBackground = Color(0xFFE6EBF0),
    surface = Color(0xFF0D1117),
    onSurface = Color(0xFFE6EBF0),
    surfaceContainer = Color(0xFF151B23),
    surfaceContainerHigh = Color(0xFF1C242E),
    surfaceContainerHighest = Color(0xFF252F3C),
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF00678D),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDEEFF),
    onPrimaryContainer = Color(0xFF001E2E),
    secondary = Color(0xFF455A64),
    tertiary = Color(0xFFC77700),
    error = Color(0xFFB3261E),
    background = Color(0xFFF6F8FA),
    surface = Color(0xFFFFFFFF),
)

@Composable
fun RawBridgeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
