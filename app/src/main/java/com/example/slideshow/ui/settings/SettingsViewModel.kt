package com.example.slideshow.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.slideshow.data.SettingsRepository
import com.example.slideshow.model.PlayOrder
import com.example.slideshow.model.Settings
import com.example.slideshow.model.StartButtonPosition
import com.example.slideshow.model.ThemeMode
import com.example.slideshow.model.TransitionMode
import com.example.slideshow.model.TransitionSpeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    val settings: StateFlow<Settings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Settings())

    // FE-M7: DataStore.edit может бросить IOException (диск заполнен, файл
    // повреждён). Без перехвата это uncaught exception в viewModelScope и
    // падение процесса.
    private fun write(block: suspend () -> Unit) {
        viewModelScope.launch {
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

    private companion object {
        const val TAG = "SettingsViewModel"
    }
}
