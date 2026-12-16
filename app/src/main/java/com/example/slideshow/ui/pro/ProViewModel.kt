package com.example.slideshow.ui.pro

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.slideshow.license.ApiResult
import com.example.slideshow.license.LicenseApi
import com.example.slideshow.license.LicenseRepository
import com.example.slideshow.license.LicenseState
import com.example.slideshow.model.PendingOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    val error: ProError? = null
)

/**
 * Экран Pro (блок 59): статус лицензии, покупка через сервер, восстановление
 * и промокод. Лицензия сохраняется через [LicenseRepository], поэтому Pro
 * включается без перезапуска приложения.
 */
class ProViewModel(
    private val licenseApi: LicenseApi,
    private val licenseRepository: LicenseRepository,
    private val devCode: String
) : ViewModel() {

    private val _uiState = MutableStateFlow(ProUiState(devCode = devCode))
    val uiState: StateFlow<ProUiState> = _uiState.asStateFlow()

    init {
        licenseRepository.refresh()
        licenseRepository.state
            .onEach { state -> _uiState.update { it.copy(licenseState = state) } }
            .launchIn(viewModelScope)
    }

    /** `POST /order` → сохранить заказ и открыть страницу оплаты. */
    fun startCheckout() {
        if (_uiState.value.buying) return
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

    fun onPayUrlHandled() {
        _uiState.update { it.copy(openPayUrl = null) }
    }

    /** Не удалось открыть страницу оплаты (нет браузера). */
    fun onOpenPaymentFailed() {
        _uiState.update { it.copy(error = ProError.GENERIC) }
    }

    fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }

    private fun mapOrderError(code: String?): ProError = when (code) {
        null -> ProError.NETWORK
        "rate_limited" -> ProError.RATE_LIMITED
        "payment_create_failed" -> ProError.PAYMENT
        else -> ProError.ORDER_CREATE
    }
}
