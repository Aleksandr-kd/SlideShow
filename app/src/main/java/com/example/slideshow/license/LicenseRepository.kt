package com.example.slideshow.license

import com.example.slideshow.data.SettingsRepository
import com.example.slideshow.model.PurchaseRecord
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
    // Доверенное время: max(локальные часы, max_seen_wall_clock). Обновляется
    // ClockGuard при старте; откат назад больше не продлевает Pro (62.8).
    private val trustedNow = MutableStateFlow(nowProvider())

    // Авто-восстановление по dev проверяем один раз за процесс: гейт вызывается
    // и на каждом ON_RESUME, а дёргать /entitlement каждый раз не нужно.
    @Volatile
    private var entitlementChecked = false

    val state: StateFlow<LicenseState> = combine(
        settingsRepository.proLicense,
        settingsRepository.trialInfo,
        trustedNow
    ) { raw, trial, now -> computeState(raw, trial, now) }
        .stateIn(scope, SharingStarted.Eagerly, computeState(null, null, trustedNow.value))

    /** Установить доверенное время, полученное ClockGuard (сервер или maxSeen). */
    fun setTrustedNow(nowMs: Long) {
        trustedNow.value = nowMs
    }

    /** Пересчитать по доверенному времени; локальные часы только двигают его вперёд. */
    fun refresh() {
        val local = nowProvider()
        val trusted = trustedNow.value
        // Небольшой ход вперёд — принимаем. Большой скачок (перевод часов)
        // не должен отравлять опору: его проверяет ClockGuard через /time.
        if (local > trusted && local - trusted <= ClockGuard.MAX_FORWARD_JUMP_MS) {
            trustedNow.value = local
        }
    }

    /** Синхронно (в корутине) определить состояние по свежим данным DataStore. */
    suspend fun currentState(nowMs: Long = trustedNow.value): LicenseState {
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
     * Авто-восстановление Pro по `dev` (блок 59.5): если на это устройство уже
     * была активация оплаченного заказа, сервер вернёт лицензию — без ввода
     * номера заказа и без расхода слота активации. Возвращает true, если Pro
     * активирован (в том числе если он уже был).
     */
    suspend fun restoreFromServer(): Boolean {
        if (currentState() is LicenseState.Pro) return true
        if (entitlementChecked) return false
        entitlementChecked = true
        val result = licenseApi.entitlement(expectedDev)
        if (result !is ApiResult.Ok) return false
        // «Мои покупки» после переустановки: сервер знает заказы этого dev.
        if (result.value.orders.isNotEmpty()) {
            settingsRepository.importPurchases(
                result.value.orders.map { order ->
                    PurchaseRecord(
                        oid = order.oid,
                        createdAt = order.createdAt,
                        paidAt = order.paidAt,
                        status = "succeeded",
                        amountRub = order.amountRub
                    )
                }
            )
        }
        val license = result.value.license ?: return false
        return saveLicense(license) != null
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
        val payload = verifier?.verify(rawLicense, expectedPackage, expectedDev)
        // Pro действует, пока не истёк exp; 0 — бессрочная лицензия.
        if (payload != null && (payload.exp == 0L || nowMs < payload.exp)) {
            return LicenseState.Pro(payload.exp)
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
