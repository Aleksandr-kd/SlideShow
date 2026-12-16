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
    PAYMENT_CANCELED
}

/** Ошибка экрана Pro, локализуется в UI. */
enum class ProError {
    NETWORK,
    ORDER_CREATE,
    RATE_LIMITED,
    PAYMENT,
    LICENSE,
    GENERIC
}

data class ProUiState(
    val licenseState: LicenseState = LicenseState.Demo,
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
            if (licenseRepository.currentState() is LicenseState.Pro) {
                withContext(Dispatchers.IO) { settingsRepository.clearPendingOrder() }
                return@launch
            }
            _uiState.update { it.copy(pendingOrder = pending) }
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
                    withContext(Dispatchers.IO) { settingsRepository.savePendingOrder(order) }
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
                        withContext(Dispatchers.IO) { settingsRepository.clearPendingOrder() }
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
                    withContext(Dispatchers.IO) { settingsRepository.clearPendingOrder() }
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

    private fun mapOrderError(code: String?): ProError = when (code) {
        null -> ProError.NETWORK
        "rate_limited" -> ProError.RATE_LIMITED
        "payment_create_failed" -> ProError.PAYMENT
        else -> ProError.ORDER_CREATE
    }

    companion object {
        const val POLL_INTERVAL_MS = 2_000L
        const val POLL_TIMEOUT_MS = 90_000L
    }
}
