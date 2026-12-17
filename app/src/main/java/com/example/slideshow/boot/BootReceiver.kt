package com.example.slideshow.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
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
 * На Android 10+ прямой запуск Activity из BOOT_COMPLETED блокируется
 * системой. Поэтому показываем high-priority уведомление с full-screen intent:
 * при разрешении на полноэкранные уведомления система откроет Activity сама,
 * иначе пользователь запустит показ нажатием. Для Xiaomi/Redmi дополнительно
 * нужно разрешение автозапуска в MIUI (подсказка в настройках приложения).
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

                // Прямой старт из BOOT_COMPLETED разрешён, если у приложения
                // есть «Поверх других приложений»: это одно из исключений
                // Android 10+ для background activity start. Тогда открываем
                // показ сразу, без уведомления.
                if (Settings.canDrawOverlays(context)) {
                    val launch = Intent(context, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        putExtra(EXTRA_AUTOSTART, true)
                    }
                    context.startActivity(launch)
                } else {
                    // Без разрешения overlay система блокирует прямой запуск:
                    // показываем full-screen intent — запуск по нажатию.
                    AutostartNotifier.show(context)
                }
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