package com.example.slideshow.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * A1: постоянный кэш уменьшенных превью для сетки выбора.
 *
 * Зачем: HEIC/HEIF декодируются кастомным libheif-декодером, который умеет
 * только полный кадр. Для плитки 256 px это каждый раз чтение всего файла с
 * флешки и полный декод — на сотнях фото заметно. Здесь результат сохраняется
 * маленьким JPEG один раз, дальше плитка грузится из файла без libheif.
 *
 * Хранится в cacheDir: если Android почистит кэш при нехватке места, превью
 * просто перегенерируются. Лимит объёма жёсткий (не «проценты»), чтобы на
 * слабых устройствах с малым хранилищем кэш не разрастался.
 *
 * Ключ = sha256(uri) + размер стороны в px: разные плотности экрана не
 * перетирают друг друга. Полноразмерные кадры слайд-шоу этот кэш не трогает.
 */
class ThumbnailCache(private val context: Context) {

    private val dir = File(context.cacheDir, "thumbs")

    // Явные лимиты: объём и число файлов. При превышении вытесняем самые
    // старые (LRU по lastModified).
    private val maxBytes = 96L * 1024 * 1024
    private val maxFiles = 20_000

    private val lock = Any()

    /** Готовый файл превью, если он уже есть. */
    fun peek(uri: Uri, sizePx: Int): File? {
        val f = fileFor(uri, sizePx)
        return if (f.exists() && f.length() > 0L) f else null
    }

    /** Сохраняет превью атомарно (tmp + rename), затем подчищает лимиты. */
    fun put(uri: Uri, sizePx: Int, bitmap: Bitmap) {
        val target = fileFor(uri, sizePx)
        val tmp = File(target.parentFile, target.name + ".tmp")
        try {
            tmp.parentFile?.mkdirs()
            FileOutputStream(tmp).use { out ->
                // JPEG без прозрачности: превью плиток всё равно обрезаются.
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
                return
            }
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            Log.w(TAG, "Не удалось сохранить превью: ${e.javaClass.simpleName}")
            return
        }
        enforceLimits()
    }

    fun remove(uri: Uri) {
        val prefix = hash(uri)
        synchronized(lock) {
            dir.listFiles()?.forEach { f ->
                if (f.name.startsWith(prefix)) f.delete()
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            runCatching { dir.deleteRecursively() }
        }
    }

    private fun fileFor(uri: Uri, sizePx: Int): File =
        File(dir, "${hash(uri)}-$sizePx.jpg")

    private fun enforceLimits() {
        synchronized(lock) {
            val files = dir.listFiles() ?: return
            if (files.size <= maxFiles && files.sumOf { it.length() } <= maxBytes) return
            // Сначала по числу, затем по объёму — от самых старых.
            val sorted = files.sortedBy { it.lastModified() }
            var count = files.size
            var bytes = files.sumOf { it.length() }
            for (f in sorted) {
                if (count <= maxFiles && bytes <= maxBytes) break
                val len = f.length()
                if (f.delete()) {
                    count--
                    bytes -= len
                }
            }
        }
    }

    private fun hash(uri: Uri): String =
        MessageDigest.getInstance("SHA-256")
            .digest(uri.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG = "ThumbnailCache"
    }
}
