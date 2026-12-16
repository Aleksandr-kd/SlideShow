package com.example.slideshow.model

/**
 * Параметры запущенного 14-дневного триала.
 *
 * [startedAt] и [until] приходят с сервера (`POST /trial/start`) и хранятся в
 * DataStore как кеш: сервер остаётся источником истины (повторный
 * `/trial/start` идемпотентно вернёт те же даты).
 */
data class TrialInfo(
    val startedAt: Long,
    val until: Long
)
