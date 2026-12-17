package com.example.slideshow

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.slideshow.license.LicenseState
import com.example.slideshow.model.Settings
import com.example.slideshow.ui.gate.LicenseGate
import com.example.slideshow.ui.pro.ProScreen
import com.example.slideshow.ui.pro.ProViewModel
import com.example.slideshow.ui.theme.SlideShowTheme
import com.example.slideshow.ui.selection.SelectionScreen
import com.example.slideshow.ui.selection.SelectionViewModel
import com.example.slideshow.ui.settings.SettingsScreen
import com.example.slideshow.ui.settings.SettingsViewModel
import com.example.slideshow.ui.slideshow.SlideshowScreen
import com.example.slideshow.ui.slideshow.SlideshowViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object Routes {
    const val SELECTION = "selection"
    const val SLIDESHOW = "slideshow?resume={resume}&music={music}&continueMusic={continueMusic}"
    const val SETTINGS = "settings"
    const val PRO = "pro"

    fun slideshow(resume: Boolean, music: Boolean, continueMusic: Boolean) =
        "slideshow?resume=$resume&music=$music&continueMusic=$continueMusic"
}

@Composable
fun SlideShowApp(autostart: Boolean = false) {
    val navController = rememberNavController()
    val app = LocalContext.current.applicationContext as? SlideShowApplication
        ?: error("Application must be SlideShowApplication (check AndroidManifest android:name)")
    val factory = remember { AppViewModelFactory(app) }
    val settings by app.settingsRepository.settings.collectAsStateWithLifecycle(initialValue = Settings())

    SlideShowTheme(themeMode = settings.theme) {
        // Блок 56: grandfathered проходят сразу; остальным — гейт первого
        // запуска (/ping) и защита от отката часов (/time) до любого экрана.
        LicenseGate(
            installInfo = app.installInfo,
            settingsRepository = app.settingsRepository,
            licenseRepository = app.licenseRepository,
            licenseApi = app.licenseApi
        ) {
            AppUpdateHelper()
            // Автозапуск (блок 61): открываем показ только для действующего Pro,
            // и только если есть фото. Иначе остаёмся на экране выбора.
            LaunchedEffect(autostart) {
                if (!autostart) return@LaunchedEffect
                val canStart = withContext(Dispatchers.IO) {
                    val state = app.licenseRepository.currentState()
                    val pro = state is LicenseState.Pro || state is LicenseState.Grandfathered
                    pro && app.imageRepository.getUris().isNotEmpty()
                }
                if (canStart) {
                    navController.navigate(
                        Routes.slideshow(resume = true, music = true, continueMusic = true)
                    ) {
                        launchSingleTop = true
                    }
                }
            }
            NavHost(navController = navController, startDestination = Routes.SELECTION) {
                composable(Routes.SELECTION) {
                    val vm: SelectionViewModel = viewModel(factory = factory)
                    SelectionScreen(
                        viewModel = vm,
                        onStartSlideshow = { resume, music, continueMusic ->
                            navController.navigate(Routes.slideshow(resume, music, continueMusic)) {
                                launchSingleTop = true
                            }
                        },
                        onOpenSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                        onOpenPro = { navController.navigate(Routes.PRO) { launchSingleTop = true } }
                    )
                }
                composable(
                    route = Routes.SLIDESHOW,
                    arguments = listOf(
                        navArgument("resume") { type = NavType.BoolType; defaultValue = false },
                        navArgument("music") { type = NavType.BoolType; defaultValue = true },
                        navArgument("continueMusic") { type = NavType.BoolType; defaultValue = false }
                    )
                ) { entry ->
                    val resume = entry.arguments?.getBoolean("resume") ?: false
                    val music = entry.arguments?.getBoolean("music") ?: true
                    val continueMusic = entry.arguments?.getBoolean("continueMusic") ?: false
                    val vm: SlideshowViewModel = viewModel(factory = factory)
                    // Второй вопрос диалога запуска: решение про музыку применяем до старта.
                    LaunchedEffect(Unit) {
                        vm.setMusicEnabledForSession(music)
                        vm.startMusicSession(continueMusic)
                        if (resume) vm.resumeFromLastSession()
                    }
                    SlideshowScreen(
                        viewModel = vm,
                        onBack = {
                            vm.onExit()
                            navController.popBackStack()
                        }
                    )
                }
                composable(Routes.SETTINGS) {
                    val vm: SettingsViewModel = viewModel(factory = factory)
                    SettingsScreen(
                        viewModel = vm,
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(Routes.PRO) {
                    val vm: ProViewModel = viewModel(factory = factory)
                    ProScreen(
                        viewModel = vm,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}
