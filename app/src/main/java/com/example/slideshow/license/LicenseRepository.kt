package com.example.slideshow.license

import com.example.slideshow.data.SettingsRepository
import com.example.slideshow.model.TrialInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
 *
 * Время окончания триала намеренно не тикает по таймеру: `refresh()` вызывается
 * при запуске/возврате на экран выбора и при старте показа (блок 58.5), чтобы
 * переход TRIAL → DEMO не обрывал уже идущее слайд-шоу.
 */
class LicenseRepository(
    private val settingsRepository: SettingsRepository,
    private val verifier: LicenseVerifier?,
    private val expectedPackage: String,
    private val expectedDev: String,
    private val installInfo: InstallInfo,
    private val licenseApi: LicenseApi,
    private val scope: CoroutineScope,
    private val nowProvider: () -> Long = System::currentTimeMillis
) {
    private val refreshTick = MutableStateFlow(0L)

    val state: StateFlow<LicenseState> = combine(
        settingsRepository.proLicense,
        settingsRepository.trialInfo,
        refreshTick
    ) { raw, trial, _ -> computeState(raw, trial, nowProvider()) }
        .stateIn(scope, SharingStarted.Eagerly, computeState(null, null, nowProvider()))

    /** Пересчитать состояние по текущему времени (без таймера). */
    fun refresh() {
        refreshTick.value = nowProvider()
    }

    /** Синхронно (в корутине) определить состояние по свежим данным DataStore. */
    suspend fun currentState(nowMs: Long = nowProvider()): LicenseState {
        val raw = settingsRepository.getProLicense()
        val trial = settingsRepository.getTrialInfo()
        return computeState(raw, trial, nowMs)
    }

    /** Проверить токен и сохранить его, только если подпись и привязка сошлись. */
    suspend fun saveLicense(raw: String): LicensePayload? {
        val payload = verifier?.verify(raw, expectedPackage, expectedDev) ?: return null
        settingsRepository.saveProLicense(raw)
        refresh()
        return payload
    }

    /**
     * Запустить триал, если пользователь не Pro/grandfathered и триал ещё не
     * начинался. Возвращает true, если триал запущен или уже был запущен;
     * false — сервер недоступен/ошибка (без старта).
     */
    suspend fun startTrialIfNeeded(): Boolean {
        val current = currentState()
        if (current is LicenseState.Pro || current is LicenseState.Grandfathered) return true
        if (settingsRepository.getTrialInfo() != null) return true
        val started = licenseApi.startTrial(expectedDev) ?: return false
        settingsRepository.saveTrial(TrialInfo(started.startedAt, started.until))
        refresh()
        return true
    }

    private fun computeState(rawLicense: String?, trial: TrialInfo?, nowMs: Long): LicenseState {
        if (verifier?.verify(rawLicense, expectedPackage, expectedDev) != null) {
            return LicenseState.Pro
        }
        if (Grandfathering.isGrandfathered(installInfo)) {
            return LicenseState.Grandfathered
        }
        if (trial != null && nowMs < trial.until) {
            return LicenseState.Trial(trial.until)
        }
        return LicenseState.Demo
    }
}
