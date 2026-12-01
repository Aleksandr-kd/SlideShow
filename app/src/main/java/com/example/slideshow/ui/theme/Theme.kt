package com.example.slideshow.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.example.slideshow.model.ThemeMode

// Явно задаём ВСЕ акцентные роли фиолетовыми. Раньше primary был фиолетовым,
// но secondary оставался бирюзовым (0xFF03DAC6) — на устройстве это читалось
// как «синий» акцент в элементах выбора. Теперь палитра целиком фиолетовая.
private val LightColors = lightColorScheme(
    primary = Color(0xFF6200EE),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEADDFF),
    onPrimaryContainer = Color(0xFF21005D),
    secondary = Color(0xFF6200EE),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEADDFF),
    onSecondaryContainer = Color(0xFF21005D),
    tertiary = Color(0xFF6200EE),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFEADDFF),
    onTertiaryContainer = Color(0xFF21005D)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFBB86FC),
    onPrimary = Color(0xFF3700B3),
    primaryContainer = Color(0xFF3700B3),
    onPrimaryContainer = Color(0xFFEADDFF),
    secondary = Color(0xFFBB86FC),
    onSecondary = Color(0xFF3700B3),
    secondaryContainer = Color(0xFF3700B3),
    onSecondaryContainer = Color(0xFFEADDFF),
    tertiary = Color(0xFFBB86FC),
    onTertiary = Color(0xFF3700B3),
    tertiaryContainer = Color(0xFF3700B3),
    onTertiaryContainer = Color(0xFFEADDFF)
)

@Composable
fun SlideShowTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val colorScheme = when {
        // Dynamic color (Material You) доступен только на Android 12+, для
        // консистентного вида на всех устройствах используем статичные палитры.
        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
