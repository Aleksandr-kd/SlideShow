package com.example.slideshow.license

import com.example.slideshow.data.SettingsRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 62.1: защита от отката часов (блоки 56.4, 62.8).
 *
 * Опора — серверное время + elapsedRealtime; допуск 10 минут.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = com.example.slideshow.TestApplication::class)
class ClockGuardTest {

    private val settings = mockk<SettingsRepository>(relaxed = true)
    private val api = mockk<LicenseApi>(relaxed = true)

    private val tolerance = ClockGuard.TOLERANCE_MS

    @Before
    fun setUp() {
        ClockGuard.resetServerSyncForTests()
    }

    @Test
    fun `сервер доступен - время берётся с сервера`() = runTest {
        coEvery { api.serverTime() } returns 5_000_000L
        val result = ClockGuard.ensureClockIsTrusted(settings, api, localNowMs = 1L, elapsedNowMs = 100L)
        assertEquals(ClockGuard.Status.OK, result.status)
        assertEquals(5_000_000L, result.nowMs)
        coVerify { settings.setMaxSeenAnchor(5_000_000L, 100L, any()) }
    }

    @Test
    fun `нет сервера и нет якоря - локальная опора`() = runTest {
        coEvery { api.serverTime() } returns null
        coEvery { settings.getMaxSeenWallClock() } returns 0L
        coEvery { settings.getMaxSeenElapsed() } returns 0L
        val result = ClockGuard.ensureClockIsTrusted(settings, api, localNowMs = 777L, elapsedNowMs = 5L)
        assertEquals(ClockGuard.Status.OK, result.status)
        assertEquals(777L, result.nowMs)
    }

    @Test
    fun `та же загрузка - откат больше допуска - экран`() = runTest {
        val maxSeen = 10_000_000L
        coEvery { api.serverTime() } returns null
        coEvery { settings.getMaxSeenWallClock() } returns maxSeen
        coEvery { settings.getMaxSeenElapsed() } returns 1_000L
        coEvery { settings.getMaxSeenBootCount() } returns 1
        every { settings.getBootCount() } returns 1
        val monotonicNow = maxSeen + (2_000L - 1_000L)
        val localNow = monotonicNow - tolerance - 60_000L
        val result = ClockGuard.ensureClockIsTrusted(settings, api, localNowMs = localNow, elapsedNowMs = 2_000L)
        assertEquals(ClockGuard.Status.CLOCK_MISMATCH, result.status)
    }

    @Test
    fun `та же загрузка - в пределах допуска - ок`() = runTest {
        val maxSeen = 10_000_000L
        coEvery { api.serverTime() } returns null
        coEvery { settings.getMaxSeenWallClock() } returns maxSeen
        coEvery { settings.getMaxSeenElapsed() } returns 1_000L
        coEvery { settings.getMaxSeenBootCount() } returns 1
        every { settings.getBootCount() } returns 1
        val monotonicNow = maxSeen + (2_000L - 1_000L)
        val localNow = monotonicNow - tolerance / 2
        val result = ClockGuard.ensureClockIsTrusted(settings, api, localNowMs = localNow, elapsedNowMs = 2_000L)
        assertEquals(ClockGuard.Status.OK, result.status)
    }

    @Test
    fun `после перезагрузки назад больше допуска - экран`() = runTest {
        val maxSeen = 10_000_000L
        coEvery { api.serverTime() } returns null
        coEvery { settings.getMaxSeenWallClock() } returns maxSeen
        coEvery { settings.getMaxSeenElapsed() } returns 5_000L
        coEvery { settings.getMaxSeenBootCount() } returns 2
        every { settings.getBootCount() } returns 3
        val localNow = maxSeen - tolerance - 60_000L
        val result = ClockGuard.ensureClockIsTrusted(settings, api, localNowMs = localNow, elapsedNowMs = 1_000L)
        assertEquals(ClockGuard.Status.CLOCK_MISMATCH, result.status)
    }

    @Test
    fun `после перезагрузки вперёд - норма`() = runTest {
        val maxSeen = 10_000_000L
        coEvery { api.serverTime() } returns null
        coEvery { settings.getMaxSeenWallClock() } returns maxSeen
        coEvery { settings.getMaxSeenElapsed() } returns 5_000L
        coEvery { settings.getMaxSeenBootCount() } returns 2
        every { settings.getBootCount() } returns 3
        val localNow = maxSeen + 3_600_000L
        val result = ClockGuard.ensureClockIsTrusted(settings, api, localNowMs = localNow, elapsedNowMs = 1_000L)
        assertEquals(ClockGuard.Status.OK, result.status)
        assertEquals(localNow, result.nowMs)
    }
}
