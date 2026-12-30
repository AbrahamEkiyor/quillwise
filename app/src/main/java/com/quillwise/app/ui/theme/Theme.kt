package com.quillwise.app.ui.theme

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
import com.quillwise.app.data.local.ThemeMode

private val LightColors = lightColorScheme(
    primary = Color(0xFF7A4E22),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFADBB8),
    onPrimaryContainer = Color(0xFF2B1704),
    secondary = Color(0xFF5D534A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEBE0D5),
    onSecondaryContainer = Color(0xFF211A14),
    background = Color(0xFFFBF6F0),
    onBackground = Color(0xFF1D1814),
    surface = Color(0xFFFBF6F0),
    onSurface = Color(0xFF1D1814),
    surfaceVariant = Color(0xFFEEE5DA),
    onSurfaceVariant = Color(0xFF51473E),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6EFE7),
    surfaceContainer = Color(0xFFF0E8DE),
    surfaceContainerHigh = Color(0xFFEAE0D4),
    outline = Color(0xFF837568),
    outlineVariant = Color(0xFFD5C8BA),
    error = Color(0xFFB3261E),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFF4B266),
    onPrimary = Color(0xFF432605),
    primaryContainer = Color(0xFF5E3910),
    onPrimaryContainer = Color(0xFFFADBB8),
    secondary = Color(0xFFD1C3B6),
    onSecondary = Color(0xFF362D25),
    secondaryContainer = Color(0xFF453B32),
    onSecondaryContainer = Color(0xFFEEE1D5),
    background = Color(0xFF161310),
    onBackground = Color(0xFFEDE4DC),
    surface = Color(0xFF161310),
    onSurface = Color(0xFFEDE4DC),
    surfaceVariant = Color(0xFF2B2520),
    onSurfaceVariant = Color(0xFFCBBDB0),
    surfaceContainerLowest = Color(0xFF100E0C),
    surfaceContainerLow = Color(0xFF1E1A16),
    surfaceContainer = Color(0xFF241F1A),
    surfaceContainerHigh = Color(0xFF2E2822),
    outline = Color(0xFF96887B),
    outlineVariant = Color(0xFF473E36),
    error = Color(0xFFF2B8B5),
    errorContainer = Color(0xFF601410),
    onErrorContainer = Color(0xFFF9DEDC),
)

object QuillwiseDiffColors {
    val addedBackgroundLight = Color(0xFFCFF2D6)
    val addedForegroundLight = Color(0xFF114B22)
    val addedBackgroundDark = Color(0xFF1E4A29)
    val addedForegroundDark = Color(0xFFB8F0C4)
}

@Composable
fun QuillwiseTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    useDynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = when {
        useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}
