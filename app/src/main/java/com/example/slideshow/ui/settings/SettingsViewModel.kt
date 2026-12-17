package com.example.slideshow.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.slideshow.data.SettingsRepository
import com.example.slideshow.license.LicenseRepository
import com.example.slideshow.license.LicenseState
import com.example.slideshow.model.PlayOrder
import com.example.slideshow.model.Settings
import com.example.slideshow.model.StartButtonPosition
import com.example.slideshow.model.ThemeMode
import com.example.slideshow.model.TransitionMode
import com.example.slideshow.model.TransitionSpeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    // Запись переживает закрытие экрана: viewModelScope отменяется на
    // popBackStack, и DataStore.edit мог не успеть сохранить значение.
    private val writeScope: CoroutineScope? = null,
    licenseRepository: LicenseRepository
) : ViewModel() {

    val settings: StateFlow<Settings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Settings())

    // Для переключателя автозапуска: фича доступна только Pro/Grandfathered.
    val licenseState: StateFlow<LicenseState> = licenseRepository.state

    // FE-M7: DataStore.edit может бросить IOException (диск заполнен, файл
    // повреждён). Без перехвата это uncaught exception в viewModelScope и
    // падение процесса.
    private fun write(block: suspend () -> Unit) {
        // writeScope (application-scope) переживает закрытие экрана; без него
        // запись отменялась бы вместе с ViewModel на popBackStack.
        val scope = writeScope ?: viewModelScope
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Не удалось сохранить настройку: ${e.javaClass.simpleName}")
            }
        }
    }

    fun setSpeed(speedMs: Long) = write { settingsRepository.setSpeed(speedMs) }

    fun setPlayOrder(order: PlayOrder) = write { settingsRepository.setPlayOrder(order) }

    fun setTheme(theme: ThemeMode) = write { settingsRepository.setTheme(theme) }

    fun setTransition(transition: TransitionMode) = write { settingsRepository.setTransition(transition) }

    fun setTransitionSpeed(speed: TransitionSpeed) = write { settingsRepository.setTransitionSpeed(speed) }

    fun setStartButtonPosition(position: StartButtonPosition) =
        write { settingsRepository.setStartButtonPosition(position) }

    fun setAutostartEnabled(enabled: Boolean) =
        write { settingsRepository.setAutostartEnabled(enabled) }

    private companion object {
        const val TAG = "SettingsViewModel"
    }
}
