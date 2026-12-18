package com.example.slideshow.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.example.slideshow.model.ThemeMode

// Светлая тема: акценты и текст — фиолетовые, фоны кнопок/плиток — серые.
// Раньше контейнеры были светло-фиолетовыми (primaryContainer = #EADDFF), что
// читалось как «синева» в выборных элементах; теперь нейтральный серый.
private val LightColors = lightColorScheme(
    primary = Color(0xFF7C4DFF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE4E4E7),
    onPrimaryContainer = Color(0xFF5B21B6),
    inversePrimary = Color(0xFFBB86FC),
    secondary = Color(0xFF7C4DFF),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE4E4E7),
    onSecondaryContainer = Color(0xFF5B21B6),
    tertiary = Color(0xFF7C4DFF),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE4E4E7),
    onTertiaryContainer = Color(0xFF5B21B6),
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF7C4DFF),
    surface = Color(0xFFFAFAFA),
    // Текст и иконки по умолчанию — фиолетовые (как акцент ночной темы).
    onSurface = Color(0xFF7C4DFF),
    surfaceVariant = Color(0xFFE4E4E7),
    onSurfaceVariant = Color(0xFF9B6BFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF2F2F4),
    surfaceContainer = Color(0xFFEDEDEF),
    surfaceContainerHigh = Color(0xFFEDEDEF),
    surfaceContainerHighest = Color(0xFFE0E0E3),
    outline = Color(0xFFBDBDBD),
    outlineVariant = Color(0xFFD6D6D9),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF)
)

// Тёмная тема: акценты фиолетовые (синий #3700B3 убран), а текст и иконки —
// мягкий красный: считается «безопасным» для глаз в тёмное время суток
// (минимум синей составляющей, ниже нагрузка на циркадные рецепторы).
private val DarkColors = darkColorScheme(
    primary = Color(0xFFBB86FC),
    onPrimary = Color(0xFF1A0B2E),
    primaryContainer = Color(0xFF4C1D95),
    onPrimaryContainer = Color(0xFFFFB4AB),
    secondary = Color(0xFFBB86FC),
    onSecondary = Color(0xFF1A0B2E),
    secondaryContainer = Color(0xFF4C1D95),
    onSecondaryContainer = Color(0xFFFFB4AB),
    tertiary = Color(0xFFBB86FC),
    onTertiary = Color(0xFF1A0B2E),
    tertiaryContainer = Color(0xFF4C1D95),
    onTertiaryContainer = Color(0xFFFFB4AB),
    background = Color(0xFF121212),
    onBackground = Color(0xFFFFB4AB),
    surface = Color(0xFF121212),
    onSurface = Color(0xFFFFB4AB),
    surfaceVariant = Color(0xFF2A2A2E),
    onSurfaceVariant = Color(0xFFFFB4AB),
    surfaceContainerLowest = Color(0xFF0D0D0F),
    surfaceContainerLow = Color(0xFF1A1A1E),
    surfaceContainer = Color(0xFF1E1E22),
    surfaceContainerHigh = Color(0xFF1E1E22),
    surfaceContainerHighest = Color(0xFF2A2A2E),
    outline = Color(0xFF5A5A5F),
    outlineVariant = Color(0xFF3A3A3F),
    // Явный красный для ошибок/предупреждений: мягкий #FFB4AB читался как
    // розовый, а подсказка «Проверьте дату…» должна быть красной в обеих темах.
    error = Color(0xFFFF5252),
    onError = Color(0xFF601410)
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

    val colorScheme = if (darkTheme) DarkColors else LightColors

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}
