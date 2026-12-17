package com.example.slideshow

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.example.slideshow.license.DeviceIdentity
import com.example.slideshow.ui.pro.ProViewModel
import com.example.slideshow.ui.selection.SelectionViewModel
import com.example.slideshow.ui.settings.SettingsViewModel
import com.example.slideshow.ui.slideshow.SlideshowViewModel

class AppViewModelFactory(private val app: SlideShowApplication) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        // L-11: точное сравнение, а не isAssignableFrom. Иначе запрос любого
        // базового ViewModel вернул бы SelectionViewModel.
        val clazz: Class<*> = modelClass
        return when (clazz) {
            SelectionViewModel::class.java ->
                SelectionViewModel(app.imageRepository, app.settingsRepository, app.musicRepository, app.licenseRepository) as T
            SettingsViewModel::class.java ->
                SettingsViewModel(app.settingsRepository, app.appScope, app.licenseRepository) as T
            SlideshowViewModel::class.java ->
                SlideshowViewModel(app.imageRepository, app.settingsRepository, app.musicController, app.licenseRepository) as T
            ProViewModel::class.java ->
                ProViewModel(app.settingsRepository, app.licenseApi, app.licenseRepository, DeviceIdentity.get(app)) as T
            else -> throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
