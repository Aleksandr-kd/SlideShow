package com.example.slideshow.image

import android.graphics.Bitmap
import android.util.Log

/**
 * Нативная (JNI) прослойка к C API libheif для извлечения встроенной
 * HEIC-миниатюры (item 'thmb'). Реализация: app/src/main/cpp/heifthumb.c.
 *
 * Нужен, потому что com.aliyun:libheif умеет декодировать только top-level
 * кадры (toRgba/imagesToRgba), а основной кадр HEIC с телефона — это grid из
 * десятков HEVC-плиток. Миниатюра (~320x240) декодируется в разы дешевле и
 * тем же libheif, поэтому цвета остаются корректными (нет зелёных помех).
 */
object HeifThumbNative {
    private const val TAG = "HeifThumbNative"

    private val available: Boolean = runCatching {
        System.loadLibrary("heifthumb")
    }.onFailure {
        Log.w(TAG, "Нативная библиотека heifthumb недоступна: ${it.javaClass.simpleName}")
    }.isSuccess

    /** Встроенная миниатюра или null, если её нет / библиотека недоступна. */
    fun decodeThumbnail(data: ByteArray): Bitmap? {
        if (!available) return null
        return runCatching { nativeDecodeThumbnail(data) }.getOrNull()
    }

    private external fun nativeDecodeThumbnail(data: ByteArray): Bitmap?
}
