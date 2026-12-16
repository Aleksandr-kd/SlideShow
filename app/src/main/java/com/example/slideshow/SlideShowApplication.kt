package com.example.slideshow

import android.app.Application
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.ImageDecoderDecoder
import coil.decode.SvgDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.slideshow.audio.MusicController
import com.example.slideshow.data.ImageRepository
import com.example.slideshow.data.MusicRepository
import com.example.slideshow.data.SettingsRepository
import com.example.slideshow.data.ThumbnailCache
import com.example.slideshow.image.HeicDecoder
import com.example.slideshow.license.DeviceIdentity
import com.example.slideshow.license.InstallInfo
import com.example.slideshow.license.LicenseApi
import com.example.slideshow.license.LicenseRepository
import com.example.slideshow.license.LicenseVerifier
import com.my.tracker.MyTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class SlideShowApplication : Application(), ImageLoaderFactory {

    // Запись настроек не должна обрываться при закрытии экрана: viewModelScope
    // отменяется на popBackStack, и DataStore.edit мог не дойти до диска.
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val settingsRepository: SettingsRepository by lazy { SettingsRepository(this) }
    // A1: постоянный кэш превью для сетки выбора (см. ThumbnailCache).
    val thumbnailCache: ThumbnailCache by lazy { ThumbnailCache(this) }
    val imageRepository: ImageRepository by lazy { ImageRepository(this, thumbnailCache) }
    val musicRepository: MusicRepository by lazy { MusicRepository(this, settingsRepository) }
    val musicController: MusicController by lazy { MusicController(this) }
    // Наличие данных старой версии фиксируется один раз при первом запуске
    // после обновления (см. InstallInfo) — трогаем в onCreate до любых записей.
    val installInfo: InstallInfo by lazy { InstallInfo.read(this) }
    // Служебные запросы /ping и /time (гейт первого запуска и защита часов).
    val licenseApi: LicenseApi by lazy { LicenseApi() }
    val licenseRepository: LicenseRepository by lazy {
        LicenseRepository(
            settingsRepository = settingsRepository,
            verifier = LicenseVerifier.fromResources(this),
            expectedPackage = packageName,
            expectedDev = DeviceIdentity.get(this),
            installInfo = installInfo,
            licenseApi = licenseApi,
            scope = appScope
        )
    }

    override fun onCreate() {
        super.onCreate()

        // Фиксируем признак старых данных сразу: до того, как 3.2 создаст
        // собственные настройки/prefs (иначе grandfathering можно подделать).
        installInfo

        val sdkKey = BuildConfig.MYTRACKER_SDK_KEY
        if (sdkKey.isNotEmpty()) {
            MyTracker.setDebugMode(BuildConfig.DEBUG)

            // SEC-09: постоянный ANDROID_ID больше не передаётся в трекер.
            // Он не нужен для атрибуции RuStore и создавал скрытый идентификатор
            // пользователя без согласия. Конфигурация трекера остаётся прежней:
            // события отправляются после установки/обновления сразу, далее раз
            // в 15 минут (буферизация).
            MyTracker.getTrackerConfig()
                .setForcingPeriod(86400)

            MyTracker.initTracker(sdkKey, this)
        }
    }

    // Анимированные GIF на Android 9+ через ImageDecoder; на более старых —
    // декодирование по-умолчанию (статичный первый кадр) без падения.
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components {
                // Кастомный software-декодер HEIC (libheif) — ставим ПЕРВЫМ,
                // чтобы статичные HEIC/HEIF не уходили на аппаратный HEVC-кодек
                // (даёт битый chroma на ряде прошивок). Прочие форматы он не
                // захватывает и идут стандартным путём.
                add(HeicDecoder.Factory())
                // SVG заявлен в поддерживаемых форматах (imageExtensions), но без
                // этого декодера Coil его не открывал — плитки были пустыми.
                add(SvgDecoder.Factory())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory())
                }
            }
            // Явные кэши: даунскейлнутые превью и кадры слайд-шоу кэшируются,
            // повторные показы/скроллы не читают и не декодируют флешку заново.
            .memoryCache(
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            )
            .diskCache(
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizePercent(0.02)
                    .build()
            )
            .build()
}
