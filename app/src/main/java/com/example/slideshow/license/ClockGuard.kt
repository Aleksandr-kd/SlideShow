package com.example.slideshow.license

import com.example.slideshow.data.SettingsRepository

/**
 * Защита от манипуляций системными часами (блоки 56.4, 62.8).
 *
 * В DataStore хранится `max_seen_wall_clock` — максимальное виденное время.
 * Доверенное время — `max(localNow, maxSeen)`: откат назад больше не продлевает
 * Pro, потому что проверка срока идёт по этой опоре, а не по «сырым» часам.
 *
 * - откат больше суток: нужна сверка `/time`; без сети — [Status.CLOCK_ROLLBACK]
 *   (экран «Проверьте дату»);
 * - скачок вперёд больше суток: при наличии сети сверяемся с сервером, без сети
 *   будущее не принимаем (опора остаётся `maxSeen`);
 * - обычный ход времени или небольшой откат: сеть не нужна.
 */
object ClockGuard {
    const val MAX_ROLLBACK_MS: Long = 24L * 60L * 60L * 1000L
    const val MAX_FORWARD_JUMP_MS: Long = 24L * 60L * 60L * 1000L

    enum class Status { OK, CLOCK_ROLLBACK }

    data class Result(val status: Status, val nowMs: Long)

    suspend fun ensureClockIsTrusted(
        settingsRepository: SettingsRepository,
        api: LicenseApi,
        nowMs: Long = System.currentTimeMillis()
    ): Result {
        val maxSeen = settingsRepository.getMaxSeenWallClock()

        // Большой откат назад: без серверного времени не доверяем.
        if (maxSeen > 0L && nowMs + MAX_ROLLBACK_MS < maxSeen) {
            val serverNow = api.serverTime()
                ?: return Result(Status.CLOCK_ROLLBACK, maxSeen)
            settingsRepository.setMaxSeenWallClock(serverNow)
            return Result(Status.OK, serverNow)
        }

        // Большой скачок вперёд: пробуем сервер, иначе не принимаем будущее.
        if (maxSeen > 0L && nowMs > maxSeen + MAX_FORWARD_JUMP_MS) {
            val serverNow = api.serverTime()
            if (serverNow != null) {
                settingsRepository.setMaxSeenWallClock(serverNow)
                return Result(Status.OK, serverNow)
            }
            return Result(Status.OK, maxSeen)
        }

        // Обычный ход времени или небольшой откат: монотонная опора.
        val effective = maxOf(nowMs, maxSeen)
        if (effective > maxSeen) {
            settingsRepository.setMaxSeenWallClock(effective)
        }
        return Result(Status.OK, effective)
    }
}