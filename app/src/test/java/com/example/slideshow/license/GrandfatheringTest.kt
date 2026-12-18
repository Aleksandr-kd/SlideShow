package com.example.slideshow.license

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 62.1: окно grandfathering. Чистая логика без Android.
 *
 * Окно: firstInstallTime в [firstReleaseAt, upper), где upper = paywallReleaseAt
 * (если > 0) иначе buildTime; обязательны данные старой версии.
 */
class GrandfatheringTest {

    private val firstRelease = 1_000_000L
    private val buildTime = 2_000_000L

    private fun info(firstInstall: Long, build: Long = buildTime, legacy: Boolean = true) =
        InstallInfo(firstInstallTime = firstInstall, buildTime = build, legacyDataPresent = legacy)

    @Test
    fun `без данных старой версии не grandfather`() {
        assertFalse(Grandfathering.isGrandfathered(info(firstRelease + 1, legacy = false), firstRelease, 0L))
    }

    @Test
    fun `нулевое время установки не grandfather`() {
        assertFalse(Grandfathering.isGrandfathered(info(0L), firstRelease, 0L))
    }

    @Test
    fun `установка до первого релиза не grandfather`() {
        assertFalse(Grandfathering.isGrandfathered(info(firstRelease - 1), firstRelease, 0L))
    }

    @Test
    fun `нижняя граница включительно`() {
        assertTrue(Grandfathering.isGrandfathered(info(firstRelease), firstRelease, 0L))
    }

    @Test
    fun `верхняя граница buildTime строгая`() {
        assertTrue(Grandfathering.isGrandfathered(info(buildTime - 1), firstRelease, 0L))
        assertFalse(Grandfathering.isGrandfathered(info(buildTime), firstRelease, 0L))
    }

    @Test
    fun `paywallReleaseAt задан - верхняя граница строгая`() {
        val paywall = 1_500_000L
        assertTrue(Grandfathering.isGrandfathered(info(paywall - 1), firstRelease, paywall))
        assertFalse(Grandfathering.isGrandfathered(info(paywall), firstRelease, paywall))
    }

    @Test
    fun `paywallReleaseAt задан и перекрывает buildTime`() {
        val paywall = 3_000_000L
        // firstInstall между buildTime и paywall — всё ещё grandfather, т.к. граница = paywall
        assertTrue(Grandfathering.isGrandfathered(info(buildTime + 1), firstRelease, paywall))
    }
}
