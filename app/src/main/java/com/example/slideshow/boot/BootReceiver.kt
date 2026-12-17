package com.example.slideshow.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.slideshow.MainActivity
import com.example.slideshow.SlideShowApplication
import com.example.slideshow.license.LicenseState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Автозапуск после включения устройства (Pro-фича, блок 61).
 *
 * Запускает приложение только если:
 * - пользователь включил «Запускать при включении» в настройках;
 * - лицензия действует (Pro или Grandfathered).
 *
 * На Android 10+ фоновый запуск Activity из broadcast может быть ограничен
 * системой; на ТВ/приставках и большинстве прошивок запуск проходит. Для
 * Xiaomi/Redmi дополнительно нужно разрешение автозапуска в MIUI (подсказка
 * есть в настройках приложения).
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != ACTION_QUICKBOOT_POWERON) {
            return
        }

        // BroadcastReceiver не даёт suspend-контекст: goAsync продлевает жизнь
        // приёмника, пока читаем DataStore и проверяем лицензию.
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as? SlideShowApplication ?: return@launch
                if (!app.settingsRepository.getAutostartEnabled()) return@launch
                val state = app.licenseRepository.currentState()
                val isPro = state is LicenseState.Pro || state is LicenseState.Grandfathered
                if (!isPro) return@launch

                val launch = Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra(EXTRA_AUTOSTART, true)
                }
                context.startActivity(launch)
            } catch (e: Exception) {
                // Автозапуск не должен ронять процесс; ничего не логируем.
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_AUTOSTART = "autostart"
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
    }
}