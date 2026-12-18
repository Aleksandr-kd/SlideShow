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

    /** Сброс состояния между тестами (62.1). */
    @androidx.annotation.VisibleForTesting
    internal fun resetServerSyncForTests() {
        serverSyncedThisProcess = false
    }

    suspend fun ensureClockIsTrusted(
        settingsRepository: SettingsRepository,
        api: LicenseApi,
        localNowMs: Long = System.currentTimeMillis(),
        elapsedNowMs: Long = SystemClock.elapsedRealtime()
    ): Result {
        val rawMaxSeen = settingsRepository.getMaxSeenWallClock()
        val maxSeenElapsed = settingsRepository.getMaxSeenElapsed()
        val storedBootCount = settingsRepository.getMaxSeenBootCount()
        val bootCount = settingsRepository.getBootCount()
        // Якорь старой схемы (без elapsed) не привязан к загрузке: без сети
        // его «будущее» давало ложный экран «Проверьте дату» при верных
        // часах. Такой якорь используем только как повод сверить /time.
        val maxSeen = if (rawMaxSeen > 0L && maxSeenElapsed > 0L) rawMaxSeen else 0L

        // Номер загрузки меняется при перезагрузке — надёжнее, чем сравнение
        // elapsedRealtime (оно может совпасть при коротком предыдущем аптайме).
        // Дополнительно проверяем elapsedRealtime: если он стал меньше
        // сохранённого, загрузка точно сменилась (даже если BOOT_COUNT на
        // устройстве не изменился/не читается). Иначе отрицательная дельта
        // давала ложное «Проверьте дату» сразу после перезагрузки.
        // Если BOOT_COUNT недоступен (0) — опираемся только на elapsedRealtime.
        val sameBoot = maxSeen > 0L && elapsedNowMs >= maxSeenElapsed &&
            (storedBootCount <= 0 || bootCount <= 0 || storedBootCount == bootCount)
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

        // После перезагрузки: назад больше допуска — подозрительно, вперёд —
        // принимаем. Принятое время фиксируем как опору текущей загрузки:
        // иначе откат после истечения Pro (вперёд — истекло, назад — ожило)
        // не ловился бы до следующей сверки с сервером.
        if (localNowMs + TOLERANCE_MS < maxSeen) {
            return Result(Status.CLOCK_MISMATCH, maxSeen)
        }
        settingsRepository.setMaxSeenAnchor(maxOf(localNowMs, maxSeen), elapsedNowMs, bootCount)
        return Result(Status.OK, localNowMs)
    }
}
