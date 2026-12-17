package com.example.slideshow.ui.pro

import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.slideshow.data.SettingsRepository
import com.example.slideshow.license.ApiResult
import com.example.slideshow.license.OrderStatusResult
import com.example.slideshow.license.LicenseApi
import com.example.slideshow.license.LicenseRepository
import com.example.slideshow.license.LicenseState
import com.example.slideshow.model.PendingOrder
import com.example.slideshow.model.PurchaseRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Разовое уведомление экрана Pro, локализуется в UI. */
enum class ProNotice {
    PAYMENT_CANCELED,
    RESTORED,
    PROMO_ACTIVATED,
    PROMO_ALREADY
}

/** Ошибка экрана Pro, локализуется в UI. */
enum class ProError {
    NETWORK,
    ORDER_CREATE,
    RATE_LIMITED,
    PAYMENT,
    LICENSE,
    RESTORE_NOT_FOUND,
    RESTORE_NOT_PAID,
    RESTORE_REVOKED,
    RESTORE_LIMIT,
    RESTORE_COOLDOWN,
    RESTORE_INVALID,
    RESTORE_EXPIRED,
    PROMO_NOT_FOUND,
    PROMO_EXPIRED,
    PROMO_LIMIT,
    PROMO_INVALID,
    GENERIC
}

data class ProUiState(
    val licenseState: LicenseState = LicenseState.Demo,
    // Демо включено с экрана «Проверьте дату»: показываем причину.
    val demoByClock: Boolean = false,
    val devCode: String = "",
    // Идёт создание заказа (POST /order).
    val buying: Boolean = false,
    // Созданный, но не подтверждённый заказ.
    val pendingOrder: PendingOrder? = null,
    // Ссылка, которую UI должен открыть в браузере/Custom Tabs.
    val openPayUrl: String? = null,
    // Идёт опрос /status после возврата из оплаты.
    val polling: Boolean = false,
    val notice: ProNotice? = null,
    // «Мои покупки» (блок 59.4): номер заказа, дата, статус.
    val purchases: List<PurchaseRecord> = emptyList(),
    // Восстановление по номеру заказа (блок 59.5).
    val restoreInput: String = "",
    val restoring: Boolean = false,
    // Промокод (блок 59.6).
    val promoInput: String = "",
    val redeemingPromo: Boolean = false,
    val error: ProError? = null
)

/**
 * Экран Pro (блок 59): статус лицензии, покупка через сервер, восстановление
 * и промокод. Лицензия сохраняется через [LicenseRepository], поэтому Pro
 * включается без перезапуска приложения.
 */
class ProViewModel(
    private val settingsRepository: SettingsRepository,
    private val licenseApi: LicenseApi,
    private val licenseRepository: LicenseRepository,
    private val devCode: String
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProUiState(devCode = devCode))
    val uiState: StateFlow<ProUiState> = _uiState.asStateFlow()

    // Опрос /status запускается только после возврата из Custom Tabs (onResume).
    private var waitingForReturn = false
    private var pollingJob: Job? = null

    init {
        licenseRepository.refresh()
        licenseRepository.state
            .onEach { state -> _uiState.update { it.copy(licenseState = state) } }
            .launchIn(viewModelScope)
        licenseRepository.forcedDemoByClock
            .onEach { byClock -> _uiState.update { it.copy(demoByClock = byClock) } }
            .launchIn(viewModelScope)
        settingsRepository.purchases
            .onEach { list -> _uiState.update { it.copy(purchases = list) } }
            .launchIn(viewModelScope)
        loadPendingOrder()
    }

    /**
     * Поднимаем сохранённый неоплаченный заказ (блок 59.3): если приложение
     * закрыли во время оплаты, после запуска оставляем «Оплата обрабатывается»
     * и один раз проверяем /status — вдруг оплата уже подтвердилась.
     */
    private fun loadPendingOrder() {
        viewModelScope.launch {
            val pending = withContext(Dispatchers.IO) { settingsRepository.getPendingOrder() }
                ?: return@launch
            // Не очищаем pending при активном Pro: это может быть заказ на
            // продление, оформленный вручную (две оплаты подряд = два года).
            _uiState.update { it.copy(pendingOrder = pending) }
            if (_uiState.value.purchases.none { it.oid == pending.oid }) {
                withContext(Dispatchers.IO) {
                    settingsRepository.upsertPurchase(
                        PurchaseRecord(
                            oid = pending.oid,
                            createdAt = pending.createdAt,
                            paidAt = 0L,
                            status = STATUS_PENDING,
                            amountRub = pending.amountRub
                        )
                    )
                }
            }
            val result = withContext(Dispatchers.IO) { licenseApi.orderStatus(pending.oid) }
            handleStatus(result)
        }
    }

    /** `POST /order` → сохранить заказ и открыть страницу оплаты. */
    fun startCheckout() {
        if (_uiState.value.buying || _uiState.value.polling) return
        val pending = _uiState.value.pendingOrder
        if (pending != null && pending.payUrl.isNotEmpty()) {
            _uiState.update { it.copy(openPayUrl = pending.payUrl, error = null) }
            return
        }
        _uiState.update { it.copy(buying = true, error = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { licenseApi.createOrder(devCode) }
            when (result) {
                is ApiResult.Ok -> {
                    val order = PendingOrder(
                        oid = result.value.oid,
                        payUrl = result.value.payUrl,
                        amountRub = result.value.amountRub,
                        createdAt = System.currentTimeMillis()
                    )
                    withContext(Dispatchers.IO) {
                        settingsRepository.savePendingOrder(order)
                        settingsRepository.upsertPurchase(
                            PurchaseRecord(
                                oid = order.oid,
                                createdAt = order.createdAt,
                                paidAt = 0L,
                                status = STATUS_PENDING,
                                amountRub = order.amountRub
                            )
                        )
                    }
                    _uiState.update {
                        it.copy(
                            buying = false,
                            pendingOrder = order,
                            openPayUrl = order.payUrl
                        )
                    }
                }
                is ApiResult.Failure -> {
                    _uiState.update {
                        it.copy(buying = false, error = mapOrderError(result.code))
                    }
                }
            }
        }
    }

    fun openPendingPayment() {
        val pending = _uiState.value.pendingOrder ?: return
        if (pending.payUrl.isNotEmpty()) {
            _uiState.update { it.copy(openPayUrl = pending.payUrl, error = null) }
        }
    }

    fun onPayUrlHandled(opened: Boolean) {
        _uiState.update { it.copy(openPayUrl = null) }
        if (opened) {
            // Ждём возврата в приложение (onResume) — тогда начинаем опрос.
            waitingForReturn = true
        } else {
            _uiState.update { it.copy(error = ProError.GENERIC) }
        }
    }

    /**
     * Вызывается при ON_RESUME экрана Pro (блок 59.2). Если пользователь
     * вернулся из Custom Tabs после оплаты — опрашиваем /status каждые 2 с
     * до 90 с. При успехе лицензия сохраняется, Pro включается без перезапуска.
     */
    fun onResume() {
        if (!waitingForReturn) return
        waitingForReturn = false
        val pending = _uiState.value.pendingOrder ?: return
        startPolling(pending.oid)
    }

    /** Кнопка «Проверить снова» на карточке «Оплата обрабатывается». */
    fun retryStatus() {
        val pending = _uiState.value.pendingOrder ?: return
        if (_uiState.value.polling) return
        startPolling(pending.oid)
    }

    fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }

    fun dismissNotice() {
        _uiState.update { it.copy(notice = null) }
    }

    /** Ввод номера заказа: верхний регистр, без пробелов, максимум 10 символов. */
    fun setRestoreInput(value: String) {
        val normalized = value.uppercase().filter { !it.isWhitespace() }.take(10)
        _uiState.update { it.copy(restoreInput = normalized) }
    }

    /** `POST /license/reissue` → лицензия на этот `dev` (блок 59.5). */
    fun restorePurchase() {
        if (_uiState.value.restoring) return
        val oid = _uiState.value.restoreInput.trim().uppercase()
        if (oid.isEmpty()) return
        _uiState.update { it.copy(restoring = true, error = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { licenseApi.reissueLicense(devCode, oid) }
            when (result) {
                is ApiResult.Ok -> {
                    if (licenseRepository.saveLicense(result.value.license) != null) {
                        withContext(Dispatchers.IO) { markRestored(result.value.oid) }
                        _uiState.update {
                            it.copy(
                                restoring = false,
                                restoreInput = "",
                                notice = ProNotice.RESTORED
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(restoring = false, error = ProError.LICENSE)
                        }
                    }
                }
                is ApiResult.Failure -> {
                    _uiState.update {
                        it.copy(restoring = false, error = mapRestoreError(result.code))
                    }
                }
            }
        }
    }

    /** Ввод промокода: верхний регистр, без пробелов, максимум 32 символа. */
    fun setPromoInput(value: String) {
        val normalized = value.uppercase().filter { !it.isWhitespace() }.take(32)
        _uiState.update { it.copy(promoInput = normalized) }
    }

    /** `POST /promo` → лицензия Pro (блок 59.6). */
    fun redeemPromo() {
        if (_uiState.value.redeemingPromo) return
        val code = _uiState.value.promoInput.trim().uppercase()
        if (code.isEmpty()) return
        _uiState.update { it.copy(redeemingPromo = true, error = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { licenseApi.redeemPromo(devCode, code) }
            when (result) {
                is ApiResult.Ok -> {
                    if (licenseRepository.saveLicense(result.value.license) != null) {
                        withContext(Dispatchers.IO) { markPromo(result.value.oid) }
                        _uiState.update {
                            it.copy(
                                redeemingPromo = false,
                                promoInput = "",
                                notice = if (result.value.restored) {
                                    ProNotice.PROMO_ALREADY
                                } else {
                                    ProNotice.PROMO_ACTIVATED
                                }
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(redeemingPromo = false, error = ProError.LICENSE)
                        }
                    }
                }
                is ApiResult.Failure -> {
                    _uiState.update {
                        it.copy(redeemingPromo = false, error = mapPromoError(result.code))
                    }
                }
            }
        }
    }

    private suspend fun markPromo(oid: String) {
        settingsRepository.updatePurchases { list ->
            if (list.any { it.oid == oid }) {
                list
            } else {
                val now = System.currentTimeMillis()
                list + PurchaseRecord(
                    oid = oid,
                    createdAt = now,
                    paidAt = now,
                    status = STATUS_PROMO,
                    amountRub = "0.00"
                )
            }
        }
    }

    private fun mapPromoError(code: String?): ProError = when (code) {
        null -> ProError.NETWORK
        "promo_not_found" -> ProError.PROMO_NOT_FOUND
        "promo_expired" -> ProError.PROMO_EXPIRED
        "promo_limit_reached" -> ProError.PROMO_LIMIT
        "invalid_promo" -> ProError.PROMO_INVALID
        "rate_limited" -> ProError.RATE_LIMITED
        else -> ProError.GENERIC
    }

    private suspend fun markRestored(oid: String) {
        settingsRepository.updatePurchases { list ->
            val existing = list.firstOrNull { it.oid == oid }
            val now = System.currentTimeMillis()
            val record = PurchaseRecord(
                oid = oid,
                createdAt = existing?.createdAt ?: now,
                paidAt = existing?.paidAt?.takeIf { it > 0L } ?: now,
                status = STATUS_RESTORED,
                amountRub = existing?.amountRub ?: "499.00"
            )
            list.filterNot { it.oid == oid } + record
        }
    }

    private fun mapRestoreError(code: String?): ProError = when (code) {
        null -> ProError.NETWORK
        "order_not_found" -> ProError.RESTORE_NOT_FOUND
        "order_not_paid" -> ProError.RESTORE_NOT_PAID
        "order_revoked" -> ProError.RESTORE_REVOKED
        "activation_limit_reached" -> ProError.RESTORE_LIMIT
        "reissue_cooldown" -> ProError.RESTORE_COOLDOWN
        "order_expired" -> ProError.RESTORE_EXPIRED
        "invalid_oid", "invalid_dev" -> ProError.RESTORE_INVALID
        "rate_limited" -> ProError.RATE_LIMITED
        else -> ProError.GENERIC
    }

    private fun startPolling(oid: String) {
        if (pollingJob?.isActive == true) return
        pollingJob = viewModelScope.launch {
            _uiState.update { it.copy(polling = true, error = null) }
            try {
                val deadline = SystemClock.elapsedRealtime() + POLL_TIMEOUT_MS
                while (isActive) {
                    val result = withContext(Dispatchers.IO) { licenseApi.orderStatus(oid) }
                    if (handleStatus(result)) return@launch
                    val left = deadline - SystemClock.elapsedRealtime()
                    if (left <= 0L) break
                    delay(minOf(POLL_INTERVAL_MS, left))
                }
            } finally {
                _uiState.update { it.copy(polling = false) }
            }
        }
    }

    /** true — опрос нужно прекратить (успех, отмена или неустранимая ошибка). */
    private suspend fun handleStatus(result: ApiResult<OrderStatusResult>): Boolean {
        when (result) {
            is ApiResult.Ok -> when (result.value.status) {
                "succeeded" -> {
                    val raw = result.value.license
                    if (raw != null && licenseRepository.saveLicense(raw) != null) {
                        val paidAt = result.value.issuedAt.takeIf { it > 0L }
                            ?: System.currentTimeMillis()
                        withContext(Dispatchers.IO) {
                            settingsRepository.clearPendingOrder()
                            updatePurchaseStatus(oid = result.value.oid, status = STATUS_SUCCEEDED, paidAt = paidAt)
                        }
                        _uiState.update {
                            it.copy(pendingOrder = null, polling = false, error = null)
                        }
                    } else {
                        _uiState.update {
                            it.copy(polling = false, error = ProError.LICENSE)
                        }
                    }
                    return true
                }
                "canceled" -> {
                    withContext(Dispatchers.IO) {
                        settingsRepository.clearPendingOrder()
                        updatePurchaseStatus(oid = result.value.oid, status = STATUS_CANCELED, paidAt = 0L)
                    }
                    _uiState.update {
                        it.copy(pendingOrder = null, notice = ProNotice.PAYMENT_CANCELED)
                    }
                    return true
                }
                else -> return false
            }
            is ApiResult.Failure -> {
                // Сеть/5xx — продолжаем опрос до таймаута. 404/409/429 — нет смысла.
                when (result.code) {
                    null -> return false
                    "order_not_found", "order_revoked" -> {
                        withContext(Dispatchers.IO) { settingsRepository.clearPendingOrder() }
                        _uiState.update {
                            it.copy(pendingOrder = null, error = ProError.ORDER_CREATE)
                        }
                        return true
                    }
                    "rate_limited" -> {
                        _uiState.update { it.copy(error = ProError.RATE_LIMITED) }
                        return true
                    }
                    else -> return result.code.startsWith("http_5")
                }
            }
        }
    }

    override fun onCleared() {
        pollingJob?.cancel()
        super.onCleared()
    }

    /**
     * Меняет статус записи в «Моих покупках», сохраняя дату заказа и сумму
     * (upsert не должен переписывать createdAt текущим временем).
     */
    private suspend fun updatePurchaseStatus(oid: String, status: String, paidAt: Long) {
        settingsRepository.updatePurchases { list ->
            val existing = list.firstOrNull { it.oid == oid }
            val record = PurchaseRecord(
                oid = oid,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                paidAt = paidAt,
                status = status,
                amountRub = existing?.amountRub ?: "499.00"
            )
            list.filterNot { it.oid == oid } + record
        }
    }

    private fun mapOrderError(code: String?): ProError = when (code) {
        null -> ProError.NETWORK
        "rate_limited" -> ProError.RATE_LIMITED
        "payment_create_failed" -> ProError.PAYMENT
        else -> ProError.ORDER_CREATE
    }

    companion object {
        const val POLL_INTERVAL_MS = 2_000L
        const val POLL_TIMEOUT_MS = 90_000L

        const val STATUS_PENDING = "pending"
        const val STATUS_SUCCEEDED = "succeeded"
        const val STATUS_CANCELED = "canceled"
        const val STATUS_RESTORED = "restored"
        const val STATUS_PROMO = "promo"
    }
}
