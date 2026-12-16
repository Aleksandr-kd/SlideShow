package com.example.slideshow.license

import com.example.slideshow.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Единственный источник истины о лицензии для UI.
 *
 * Источник — подписанный токен в DataStore (`pro_license`): подпись, пакет,
 * `dev` и план перепроверяются при каждом старте и при каждом изменении
 * хранилища (булев флаг «pro=true» не является источником истины). Смена
 * состояния применяется без перезапуска приложения через [StateFlow].
 *
 * Приоритет: Pro (валидная лицензия) → Grandfathered (блок 56) → Trial (блок 58)
 * → Demo.
 */
class LicenseRepository(
    private val settingsRepository: SettingsRepository,
    private val verifier: LicenseVerifier?,
    private val expectedPackage: String,
    private val expectedDev: String,
    private val installInfo: InstallInfo,
    scope: CoroutineScope
) {
    val state: StateFlow<LicenseState> = settingsRepository.proLicense
        .map { raw -> stateFor(verifier?.verify(raw, expectedPackage, expectedDev)) }
        .stateIn(scope, SharingStarted.Eagerly, LicenseState.Demo)

    /** Проверить токен и сохранить его, только если подпись и привязка сошлись. */
    suspend fun saveLicense(raw: String): LicensePayload? {
        val payload = verifier?.verify(raw, expectedPackage, expectedDev) ?: return null
        settingsRepository.saveProLicense(raw)
        return payload
    }

    private fun stateFor(payload: LicensePayload?): LicenseState =
        if (payload != null) LicenseState.Pro else fallbackState()

    private fun fallbackState(): LicenseState =
        if (Grandfathering.isGrandfathered(installInfo)) LicenseState.Grandfathered
        else LicenseState.Demo
}
