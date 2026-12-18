package com.example.slideshow.license

import android.os.SystemClock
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
    // Доверенное время: серверное время + прошедшее elapsedRealtime.
    // Обновляется ClockGuard при старте; откат назад больше не продлевает Pro
    // (62.8). Храним и монотонную метку, чтобы refresh() не зависел от
    // системных часов.
    private val trustedNow = MutableStateFlow(nowProvider())
    private var trustedElapsed = SystemClock.elapsedRealtime()

    // «Продолжить в демо» с экрана «Проверьте дату»: до перезапуска процесса
    // принудительно показываем демо, даже если на устройстве есть Pro.
    private val forceDemo = MutableStateFlow(false)
    // Демо включено именно из-за сбитых часов/недоступной сети: UI показывает
    // подсказку «Проверьте дату и время или включите интернет».
    private val demoByClock = MutableStateFlow(false)
    val forcedDemoByClock: StateFlow<Boolean> = demoByClock

    // Авто-восстановление по dev проверяем один раз за процесс: гейт вызывается
    // и на каждом ON_RESUME, а дёргать /entitlement каждый раз не нужно.
    @Volatile
    private var entitlementChecked = false

    val state: StateFlow<LicenseState> = combine(
        settingsRepository.proLicense,
        settingsRepository.trialInfo,
        trustedNow,
        forceDemo
    ) { raw, trial, now, demo ->
        if (demo) LicenseState.Demo else computeState(raw, trial, now)
    }.stateIn(
        scope,
        SharingStarted.Eagerly,
        computeState(null, null, trustedNow.value)
    )

    /** Установить доверенное время, полученное ClockGuard (сервер или опора). */
    fun setTrustedNow(nowMs: Long) {
        trustedNow.value = nowMs
        trustedElapsed = SystemClock.elapsedRealtime()
    }

    /** Принудительное демо с экрана «Проверьте дату» (до перезапуска процесса). */
    fun setForceDemo(enabled: Boolean, byClock: Boolean = false) {
        forceDemo.value = enabled
        demoByClock.value = enabled && byClock
    }

    /**
     * Пересчитать по доверенному времени. Идём по монотонным часам, а не по
     * системным: перевод даты не должен двигать срок Pro.
     */
    fun refresh() {
        val elapsed = SystemClock.elapsedRealtime()
        val delta = elapsed - trustedElapsed
        if (delta > 0L) {
            trustedNow.value = trustedNow.value + delta
            trustedElapsed = elapsed
        }
    }

    /** Синхронно (в корутине) определить состояние по свежим данным DataStore. */
    suspend fun currentState(nowMs: Long = trustedNow.value): LicenseState {
        if (forceDemo.value) return LicenseState.Demo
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
     * Полноценный отзыв (57.8): раз в сутки проверяем `/entitlement`. Если сервер
     * сообщает, что заказ отозван (возврат средств), удаляем локальную лицензию —
     * Pro отключается без переустановки. При недоступности сети лицензию не
     * трогаем: отзыв не должен срабатывать из-за обрыва связи.
     */
    suspend fun checkRevocationIfStale(nowMs: Long = nowProvider()): Boolean {
        if (currentState() !is LicenseState.Pro) return false
        val last = settingsRepository.getEntitlementCheckedAt()
        if (last > 0L && nowMs - last < ENTITLEMENT_CHECK_INTERVAL_MS) return false
        val result = licenseApi.entitlement(expectedDev)
        if (result !is ApiResult.Ok) return false
        settingsRepository.setEntitlementCheckedAt(nowMs)
        if (!result.value.revoked) return false
        settingsRepository.clearProLicense()
        refresh()
        return true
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

    private companion object {
        /** Интервал периодической проверки отзыва — раз в сутки. */
        const val ENTITLEMENT_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
    }
}
