package com.example.slideshow.license

import com.example.slideshow.BuildConfig

/**
 * Grandfathering: пользователи, установившие приложение в окне от публикации
 * 1.3 до платного релиза 3.2 и имеющие данные старой версии, сохраняют
 * Pro-функции бесплатно — тихо, без сетевого гейта и напоминаний.
 *
 * Окно: `firstInstallTime` в `[firstReleaseAt, upperExclusive)`, где
 * `upperExclusive` — `PAYWALL_RELEASE_AT`, если задана в сборке, иначе
 * `BUILD_TIME` (время сборки APK): свежая установка 3.2 всегда позже сборки,
 * а старый пользователь — раньше (его firstInstallTime не меняется при
 * обновлении). Плюс обязательны данные старой версии (см. [InstallInfo]).
 *
 * Важно: `firstInstallTime >= BUILD_TIME` (как было в первой редакции
 * roadmap) отсекло бы именно старых пользователей — поэтому верхняя граница
 * строгая `<`.
 */
object Grandfathering {
    fun isGrandfathered(
        installInfo: InstallInfo,
        firstReleaseAt: Long,
        paywallReleaseAt: Long
    ): Boolean {
        if (!installInfo.legacyDataPresent) return false
        val firstInstall = installInfo.firstInstallTime
        if (firstInstall <= 0L) return false
        if (firstInstall < firstReleaseAt) return false
        val upperExclusive = if (paywallReleaseAt > 0L) paywallReleaseAt else installInfo.buildTime
        return firstInstall < upperExclusive
    }

    fun isGrandfathered(installInfo: InstallInfo): Boolean =
        isGrandfathered(
            installInfo = installInfo,
            firstReleaseAt = BuildConfig.FIRST_RELEASE_AT,
            paywallReleaseAt = BuildConfig.PAYWALL_RELEASE_AT
        )
}
