package com.example.slideshow.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.slideshow.data.SettingsRepository
import com.example.slideshow.model.PlayOrder
import com.example.slideshow.model.Settings
import com.example.slideshow.model.StartButtonPosition
import com.example.slideshow.model.ThemeMode
import com.example.slideshow.model.TransitionMode
import com.example.slideshow.model.TransitionSpeed
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val settingsRepository: SettingsRepository
) : ViewModel() {

    val settings: StateFlow<Settings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Settings())

    fun setSpeed(speedMs: Long) {
        viewModelScope.launch { settingsRepository.setSpeed(speedMs) }
    }

    fun setPlayOrder(order: PlayOrder) {
        viewModelScope.launch { settingsRepository.setPlayOrder(order) }
    }

    fun setTheme(theme: ThemeMode) {
        viewModelScope.launch { settingsRepository.setTheme(theme) }
    }

    fun setTransition(transition: TransitionMode) {
        viewModelScope.launch { settingsRepository.setTransition(transition) }
    }

    fun setTransitionSpeed(speed: TransitionSpeed) {
        viewModelScope.launch { settingsRepository.setTransitionSpeed(speed) }
    }

    fun setStartButtonPosition(position: StartButtonPosition) {
        viewModelScope.launch { settingsRepository.setStartButtonPosition(position) }
    }
}
