package com.example.slideshow.model

import kotlin.math.abs

/**
 * FE-M5: единый источник истины для «Времени показа».
 *
 * Раньше UI хранил свои пресеты 1/2/3/5/10 с, а SettingsRepository — отдельные
 * границы 1..999 с. Из-за этого при ручном значении (например, 7 с) слайдер
 * подсвечивал ближайший пресет, и пользователь видел неверную скорость.
 */
object SpeedPolicy {
    const val MIN_MS = 1_000L
    const val MAX_MS = 999_000L

    val PRESETS_MS = listOf(1_000L, 2_000L, 3_000L, 5_000L, 10_000L)

    fun coerce(ms: Long): Long = ms.coerceIn(MIN_MS, MAX_MS)

    fun isPreset(ms: Long): Boolean = ms in PRESETS_MS

    // Индекс ближайшего пресета — только для позиции ползунка.
    fun presetIndex(ms: Long): Int =
        PRESETS_MS.indices.minByOrNull { abs(PRESETS_MS[it] - ms) } ?: 0
}
