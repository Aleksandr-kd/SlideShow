package com.example.slideshow.license

import com.example.slideshow.data.SettingsRepository

/**
 * Защита от отката системных часов (блок 56.4).
 *
 * В DataStore хранится `max_seen_wall_clock` — максимальное виденное время
 * устройства. Если текущее время ушло назад больше чем на сутки от него —
 * один раз сверяемся с сервером (`/time`):
 * - сервер доступен → берём его время как новую опору (это же защищает от
 *   перевода часов далеко вперёд);
 * - сервер недоступен → [Result.CLOCK_ROLLBACK]: экран «Проверьте дату на
 *   устройстве», показ не стартует.
 *
 * В обычном случае (время идёт вперёд) сеть не нужна; просто двигаем опору.
 */
object ClockGuard {
    const val MAX_ROLLBACK_MS: Long = 24L * 60L * 60L * 1000L

    enum class Result { OK, CLOCK_ROLLBACK }

    suspend fun ensureClockIsTrusted(
        settingsRepository: SettingsRepository,
        api: LicenseApi,
        nowMs: Long = System.currentTimeMillis()
    ): Result {
        val maxSeen = settingsRepository.getMaxSeenWallClock()
        if (maxSeen > 0L && nowMs + MAX_ROLLBACK_MS < maxSeen) {
            val serverNow = api.serverTime() ?: return Result.CLOCK_ROLLBACK
            settingsRepository.setMaxSeenWallClock(serverNow)
            return Result.OK
        }
        if (nowMs > maxSeen) {
            settingsRepository.setMaxSeenWallClock(nowMs)
        }
        return Result.OK
    }
}
