package com.example.slideshow.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.example.slideshow.model.MusicConfig
import com.example.slideshow.model.MusicSourceKind
import com.example.slideshow.model.MusicTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Хранилище фоновой музыки.
 *
 * Договор: все треки копируются во внутреннее хранилище приложения, поэтому
 * плейлист не зависит от флешки/облака и не требует persistable-гранта.
 * Конфигурация (источник, список треков, enabled/shuffle) живёт в DataStore —
 * там же, где и остальные настройки.
 */
class MusicRepository(
    private val context: Context,
    private val settingsRepository: SettingsRepository
) {
    private val maxTrackBytes = 64L * 1024 * 1024

    private fun musicDir(): File = File(context.filesDir, "music")

    /** Выбрать один трек через SAF и заменить предыдущий. */
    suspend fun setSingleTrack(uri: Uri) = withContext(Dispatchers.IO) {
        val name = queryDisplayName(uri) ?: "Трек"
        if (!isAudio(name, queryMime(uri))) throw IOException("Неподдерживаемый аудиоформат")

        // Сначала копируем новый файл, и только после успеха удаляем старый:
        // иначе при ошибке копирования конфигурация ссылалась бы на удалённый файл.
        val copied = copyToInternal(uri, name)
        val previous = settingsRepository.getMusicConfig()
        settingsRepository.setMusicConfig(
            MusicConfig(
                kind = MusicSourceKind.FILE,
                tracks = listOf(MusicTrack(uri = copied, name = displayName(name))),
                enabled = true,
                shuffle = false
            )
        )
        deleteCopies(previous, keep = copied)
    }

    /** Полностью убрать музыку: удалить внутренние копии и очистить конфигурацию. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        deleteCopies(settingsRepository.getMusicConfig())
        settingsRepository.setMusicConfig(MusicConfig())
    }

    private fun isAudio(name: String, mime: String?): Boolean {
        if (name.startsWith(".") || name.startsWith("._")) return false
        if (!mime.isNullOrEmpty() && mime.startsWith("audio/")) return true
        return AUDIO_EXTENSIONS.any { name.endsWith(it, ignoreCase = true) }
    }

    private fun copyToInternal(uri: Uri, name: String): Uri {
        val dir = musicDir().apply { if (!exists() && !mkdirs()) throw IOException("Не удалось создать папку музыки") }
        val declaredSize = querySize(uri)
        if (declaredSize != null && declaredSize > maxTrackBytes) {
            throw IOException("Файл слишком большой")
        }
        // Требуем место под реальный размер, если он известен; иначе — под потолок.
        if (dir.usableSpace < (declaredSize ?: maxTrackBytes)) {
            throw IOException("Недостаточно свободного места")
        }

        val target = File(dir, "${System.currentTimeMillis()}_${sanitize(name)}")
        var written = 0L
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("Не удалось открыть файл")
            input.use { stream ->
                FileOutputStream(target).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        written += read
                        if (written > maxTrackBytes) throw IOException("Файл слишком большой")
                        out.write(buffer, 0, read)
                    }
                }
            }
            if (written == 0L) throw IOException("Пустой файл")
        } catch (e: Exception) {
            // Не оставляем мусорный огрызок файла при любой ошибке копирования.
            target.delete()
            throw e
        }
        return Uri.fromFile(target)
    }

    // keep — файл, который НЕ надо удалять (только что скопированный новый трек).
    private fun deleteCopies(config: MusicConfig, keep: Uri? = null) {
        config.tracks.forEach { track ->
            if (track.uri == keep) return@forEach
            if (!isInternalCopy(track.uri)) return@forEach
            val path = track.uri.path ?: return@forEach
            runCatching { File(path).delete() }
        }
    }

    // Защита от path traversal: удаляем только файлы, лежащие непосредственно
    // в нашей папке music (та же схема, что в ImageRepository для фото).
    private fun isInternalCopy(uri: Uri): Boolean {
        if (uri.scheme != "file") return false
        val raw = uri.path ?: return false
        return runCatching {
            File(raw).canonicalFile.parentFile?.canonicalFile == musicDir().canonicalFile
        }.getOrDefault(false)
    }

    private fun queryDisplayName(uri: Uri): String? = queryString(uri, DocumentsContract.Document.COLUMN_DISPLAY_NAME)

    private fun queryMime(uri: Uri): String? = queryString(uri, DocumentsContract.Document.COLUMN_MIME_TYPE)

    private fun queryString(uri: Uri, column: String): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && cursor.getColumnCount() > 0 && !cursor.isNull(0)) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun querySize(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
        }
    }.getOrNull()

    private fun sanitize(name: String): String {
        val base = name.trim().ifEmpty { "track" }
        val cleaned = base.map { ch ->
            if (ch.isLetterOrDigit() || ch == '.' || ch == '-' || ch == '_') ch else '_'
        }.joinToString("")
        return cleaned.take(120).ifEmpty { "track" }
    }

    private fun displayName(name: String): String =
        name.substringBeforeLast('.', name).replace('_', ' ').trim().ifEmpty { "Трек" }

    private companion object {
        val AUDIO_EXTENSIONS = listOf(".mp3", ".m4a", ".aac", ".ogg", ".oga", ".opus", ".wav", ".flac", ".mid", ".midi")
    }
}
