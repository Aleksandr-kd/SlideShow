package com.example.slideshow.license

import android.os.SystemClock
import com.example.slideshow.data.SettingsRepository
import kotlin.math.abs

/**
 * Защита от манипуляций системными часами (блоки 56.4, 62.8).
 *
 * Опора — серверное время + монотонные часы устройства:
 * - при старте процесса и при любом расхождении спрашиваем `GET /time`;
 * - сервер ответил → `max_seen_wall_clock` = серверное время,
 *   `max_seen_elapsed` = `elapsedRealtime()`, `max_seen_boot_count` = номер загрузки;
 * - внутри одной загрузки доверенное время = якорь + прошедшее
 *   `elapsedRealtime()`: перевод системных часов на него не влияет;
 * - после перезагрузки `elapsedRealtime()` сбрасывается: откат назад больше
 *   допуска → «Проверьте дату», ход вперёд — норма (телефон мог быть выключен
 *   несколько дней).
 *
 * Без сети и без серверного якоря (самый первый запуск) опора ставится по
 * локальным часам; гейт первого запуска всё равно требует сеть.
 */
object ClockGuard {
    /**
     * Допуск расхождения локальных часов с опорой: 10 минут.
     * Меньше — ложные срабатывания (коррекция NTP, дрейф RTC), больше —
     * пользователь может незаметно «подарить» себе лишние дни Pro.
     */
    const val TOLERANCE_MS: Long = 10L * 60L * 1000L

    enum class Status { OK, CLOCK_MISMATCH }

    data class Result(val status: Status, val nowMs: Long)

    /** Серверное время уже получено в этом процессе: не дёргаем `/time` зря. */
    @Volatile
    private var serverSyncedThisProcess = false

    suspend fun ensureClockIsTrusted(
        settingsRepository: SettingsRepository,
        api: LicenseApi,
        localNowMs: Long = System.currentTimeMillis(),
        elapsedNowMs: Long = SystemClock.elapsedRealtime()
    ): Result {
        val maxSeen = settingsRepository.getMaxSeenWallClock()
        val maxSeenElapsed = settingsRepository.getMaxSeenElapsed()
        val storedBootCount = settingsRepository.getMaxSeenBootCount()
        val bootCount = settingsRepository.getBootCount()

        // Номер загрузки меняется при перезагрузке — надёжнее, чем сравнение
        // elapsedRealtime (оно может совпасть при коротком предыдущем аптайме).
        val sameBoot = storedBootCount > 0 && bootCount > 0 && storedBootCount == bootCount
        val monotonicNow = if (sameBoot) {
            maxSeen + (elapsedNowMs - maxSeenElapsed)
        } else {
            maxSeen
        }

        val mismatch = when {
            maxSeen <= 0L -> true
            sameBoot -> abs(localNowMs - monotonicNow) > TOLERANCE_MS
            // После перезагрузки вперёд — нормальное течение времени,
            // подозрителен только откат назад.
            else -> localNowMs + TOLERANCE_MS < maxSeen
        }

        // Сеть — источник истины. Спрашиваем сервер при первом обращении в
        // процессе и при любом расхождении (в том числе когда часы перевели).
        if (!serverSyncedThisProcess || mismatch) {
            val serverNow = api.serverTime()
            if (serverNow != null) {
                serverSyncedThisProcess = true
                settingsRepository.setMaxSeenAnchor(serverNow, elapsedNowMs, bootCount)
                return Result(Status.OK, serverNow)
            }
        }

        // Якоря нет: первый запуск без сервера. Гейт первого запуска всё равно
        // не пустит без сети, поэтому ставим локальную опору.
        if (maxSeen <= 0L) {
            settingsRepository.setMaxSeenAnchor(localNowMs, elapsedNowMs, bootCount)
            return Result(Status.OK, localNowMs)
        }

        if (sameBoot) {
            // Монотонная опора: локальные часы только сравниваем. Внутри одной
            // загрузки любой перевод больше допуска — повод показать экран.
            if (abs(localNowMs - monotonicNow) > TOLERANCE_MS) {
                return Result(Status.CLOCK_MISMATCH, monotonicNow)
            }
            return Result(Status.OK, monotonicNow)
        }

        // После перезагрузки: назад — подозрительно, вперёд — принимаем.
        if (localNowMs + TOLERANCE_MS < maxSeen) {
            return Result(Status.CLOCK_MISMATCH, maxSeen)
        }
        settingsRepository.setMaxSeenAnchor(maxOf(localNowMs, maxSeen), elapsedNowMs, bootCount)
        return Result(Status.OK, localNowMs)
    }
}
