package com.example.slideshow.license

import android.content.Context
import com.example.slideshow.BuildConfig
import java.io.File

/**
 * Сведения об установке, нужные для grandfathering (блок 56).
 *
 * @property firstInstallTime время первой установки приложения (PackageInfo).
 * @property buildTime время сборки текущего APK (BuildConfig.BUILD_TIME).
 * @property legacyDataPresent были ли данные до текущего APK (настройки/список фото).
 *   Фиксируется один раз при первом запуске после обновления: иначе пользователь
 *   со сбитыми назад часами мог бы «донастроить» приложение и задним числом
 *   получить старые данные.
 */
data class InstallInfo(
    val firstInstallTime: Long,
    val buildTime: Long,
    val legacyDataPresent: Boolean
) {
    companion object {
        private const val PREFS_NAME = "license_install"
        private const val KEY_LEGACY_DATA = "legacy_data_present"

        /** Читает сведения; при первом вызове фиксирует наличие старых данных. */
        fun read(context: Context): InstallInfo {
            val app = context.applicationContext
            val firstInstall = runCatching {
                app.packageManager.getPackageInfo(app.packageName, 0).firstInstallTime
            }.getOrDefault(0L)
            return InstallInfo(
                firstInstallTime = firstInstall,
                buildTime = BuildConfig.BUILD_TIME,
                legacyDataPresent = freezeLegacyData(app)
            )
        }

        private fun freezeLegacyData(context: Context): Boolean {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            if (prefs.contains(KEY_LEGACY_DATA)) {
                return prefs.getBoolean(KEY_LEGACY_DATA, false)
            }
            val present = detectLegacyData(context)
            // commit, а не apply: флаг должен пережить даже немедленное убийство процесса.
            prefs.edit().putBoolean(KEY_LEGACY_DATA, present).commit()
            return present
        }

        /**
         * Следы предыдущей версии: настройки DataStore и/или старый список фото.
         * Устанавливаемый впервые 3.2 не создаёт ни того, ни другого до действий
         * пользователя (getSharedPreferences сам файл не создаёт).
         */
        internal fun detectLegacyData(context: Context): Boolean {
            val settingsFile = File(context.filesDir, "datastore/settings.preferences_pb")
            if (settingsFile.isFile && settingsFile.length() > 0L) return true
            val imagesFile = File(context.applicationInfo.dataDir, "shared_prefs/images.xml")
            if (imagesFile.isFile && imagesFile.length() > 0L) return true
            return false
        }
    }
}
