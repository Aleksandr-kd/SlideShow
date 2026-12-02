package com.example.slideshow.model

import android.net.Uri
import java.io.IOException

// Откуда взята музыка. FILE — один трек, FOLDER — папка с плейлистом.
// FOLDER добавляется следующим шагом, но модель уже готова к обоим источникам:
// хранилище и плеер работают с общим списком MusicTrack без миграции.
enum class MusicSourceKind {
    FILE,
    FOLDER
}

data class MusicTrack(
    val uri: Uri,
    val name: String
)

data class MusicConfig(
    val kind: MusicSourceKind? = null,
    val tracks: List<MusicTrack> = emptyList(),
    val enabled: Boolean = true,
    val shuffle: Boolean = false
) {
    val hasMusic: Boolean get() = tracks.isNotEmpty()
}

// Причина отказа музыки в терминах UI, а не текста исключения.
// Сырой e.message в диалог не показываем: там пути и детали провайдера.
enum class MusicFailure {
    UNSUPPORTED,
    TOO_LARGE,
    NO_SPACE,
    EMPTY_FOLDER,
    UNREADABLE,
    UNKNOWN
}

class MusicException(val failure: MusicFailure) : IOException(failure.name)
