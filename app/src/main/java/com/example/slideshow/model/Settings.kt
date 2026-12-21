package com.example.slideshow.model

import android.net.Uri

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

enum class PlayOrder {
    SEQUENTIAL,
    SHUFFLE
}

enum class TransitionMode {
    NONE,
    CROSSFADE,
    SLIDE,
    ZOOM,
    FLIP
}

// Скорость анимации перехода — АБСОЛЮТНАЯ длительность, НЕ зависит от «Времени
// показа»: «Медленно» даёт одинаковый переход и при 1 с, и при 100 с. Соотношение
// 1600 : 1200 : 800 = 4 : 3 : 2.
enum class TransitionSpeed(val durationMs: Int) {
    SLOW(1_600),
    MEDIUM(1_200),
    FAST(800)
}

enum class StartButtonPosition {
    LEFT,
    CENTER,
    RIGHT
}

data class Settings(
    val speedMs: Long = 5000L,
    val playOrder: PlayOrder = PlayOrder.SEQUENTIAL,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val transition: TransitionMode = TransitionMode.CROSSFADE,
    val transitionSpeed: TransitionSpeed = TransitionSpeed.SLOW,
    val startButtonPosition: StartButtonPosition = StartButtonPosition.CENTER,
    // Pro-фича: открывать слайд-шоу после загрузки устройства.
    val autostartEnabled: Boolean = false
)

// Снимок последней сессии слайд-шоу: набор URI, на котором остановились,
// позиция и конкретный кадр. Используется, чтобы при повторном запуске
// (после сворачивания/закрытия) предложить продолжить с того же места.
data class SlideshowSession(
    val uris: List<String> = emptyList(),
    val position: Int = 0,
    val currentUri: String? = null,
    val total: Int = 0
) {
    // Набор не менялся с момента сохранения сессии? Если фотографии добавили
    // или удалили, продолжать некорректно — сессия считается устаревшей.
    fun sameImages(currentUris: List<Uri>): Boolean =
        uris == currentUris.map { it.toString() }
}
