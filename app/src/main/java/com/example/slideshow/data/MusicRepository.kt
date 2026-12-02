package com.example.slideshow.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.example.slideshow.model.MusicConfig
import com.example.slideshow.model.MusicException
import com.example.slideshow.model.MusicFailure
import com.example.slideshow.model.MusicSourceKind
import com.example.slideshow.model.MusicTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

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
    private val minFreeSpaceReserve = 16L * 1024 * 1024

    // M-02: общий потолок каталога музыки. 1.5 ГиБ покрывает переходный период
    // «старая папка 500 МиБ + новая папка 500 МиБ», но не даёт копиям расти
    // бесконечно при сбоях/повторных выборах.
    private val maxTotalMusicBytes = 1536L * 1024 * 1024

    // L-02: SelectionViewModel сериализует фото, но музыка жила вне мьютекса.
    // Два быстрых setSingleTrack/setFolder/clear могли оставить orphan-файлы
    // или удалить только что выбранный трек.
    private val mutationMutex = Mutex()

    private fun musicDir(): File = File(context.filesDir, "music")

    private fun musicDirBytes(): Long =
        musicDir().listFiles()
            ?.sumOf { if (it.isFile) it.length() else 0L }
            ?: 0L

    /** Выбрать один трек через SAF и заменить предыдущий. */
    suspend fun setSingleTrack(uri: Uri) = withContext(Dispatchers.IO) {
        mutationMutex.withLock {
            val name = queryDisplayName(uri) ?: "Трек"
            if (!isAudio(name, queryMime(uri))) throw MusicException(MusicFailure.UNSUPPORTED)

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
    }

    /** Полностью убрать музыку: удалить внутренние копии и очистить конфигурацию. */
    suspend fun clear() = withContext(Dispatchers.IO) {
        mutationMutex.withLock {
            deleteCopies(settingsRepository.getMusicConfig())
            settingsRepository.setMusicConfig(MusicConfig())
        }
    }

    /**
     * Выбрать папку с музыкой и собрать из неё плейлист.
     *
     * Ограничения выбраны так, чтобы сканирование не могло повесить устройство:
     * глубина 3, не больше [MAX_FOLDER_TRACKS] треков, общий бюджет [MAX_FOLDER_BYTES].
     * Битые и нечитаемые файлы пропускаются по одному — одна плохая песня не
     * должна ломать весь плейлист.
     *
     * @return сколько треков удалось добавить
     */
    suspend fun setFolder(treeUri: Uri): Int = withContext(Dispatchers.IO) {
        mutationMutex.withLock {
            // Грант не нужен: все треки сразу копируются внутрь приложения.
            // Persistable-грант на папку только расширял доступ без необходимости.
            val root = DocumentFile.fromTreeUri(context, treeUri)
                ?: throw MusicException(MusicFailure.UNREADABLE)

            val found = collectAudioFiles(root)
            if (found.isEmpty()) throw MusicException(MusicFailure.EMPTY_FOLDER)

            // Порядок фиксируем по имени: одинаковый плейлист при каждом запуске,
            // а не «как отдал провайдер». Перемешивание — отдельный флаг конфига.
            val ordered = found.sortedBy { it.second.lowercase() }
            val copied = ArrayList<MusicTrack>(ordered.size)
            var budget = MAX_FOLDER_BYTES
            // Папка уже могла быть создана предыдущим выбором, повторно не проверяем.
            musicDir().apply { if (!exists() && !mkdirs()) throw MusicException(MusicFailure.UNREADABLE) }

            for ((uri, name) in ordered) {
                if (copied.size >= MAX_FOLDER_TRACKS) break
                if (budget <= 0) break
                val size = querySize(uri)
                if (size != null && size > minOf(budget, maxTrackBytes)) continue
                // Один битый/нечитаемый файл не должен ломать весь плейлист:
                // пропускаем его и идём дальше по списку.
                val copy = runCatching { copyToInternal(uri, name, budget) }.getOrNull() ?: continue
                budget -= File(copy.path ?: continue).length()
                copied += MusicTrack(uri = copy, name = displayName(name))
            }

            if (copied.isEmpty()) {
                throw MusicException(MusicFailure.UNREADABLE)
            }

            val previous = settingsRepository.getMusicConfig()
            settingsRepository.setMusicConfig(
                MusicConfig(
                    kind = MusicSourceKind.FOLDER,
                    tracks = copied,
                    enabled = true,
                    shuffle = previous.shuffle
                )
            )
            deleteCopies(previous)
            copied.size
        }
    }

    suspend fun setShuffle(shuffle: Boolean) {
        settingsRepository.setMusicShuffle(shuffle)
    }

    // Итеративный BFS (без рекурсии): очередь хранит только папки. Симметрично
    // обходу фото в ImageRepository, чтобы одинаково вести себя на каталогах
    // с тысячами файлов.
    private fun collectAudioFiles(root: DocumentFile): List<Pair<Uri, String>> {
        val result = ArrayList<Pair<Uri, String>>()
        val queue = ArrayDeque<Pair<DocumentFile, Int>>()
        queue.addLast(root to 0)
        var visited = 0
        while (queue.isNotEmpty() && result.size < MAX_FOLDER_TRACKS) {
            if (++visited > MAX_FOLDER_VISITED_ENTRIES) break
            val (doc, depth) = queue.removeFirst()
            if (doc.isDirectory) {
                if (depth + 1 > MAX_FOLDER_DEPTH) continue
                val children = runCatching { doc.listFiles() }.getOrNull() ?: continue
                for (child in children) {
                    if (queue.size >= MAX_FOLDER_QUEUE_SIZE) break
                    queue.addLast(child to depth + 1)
                }
            } else if (doc.isFile) {
                val name = doc.name ?: continue
                if (!isAudio(name, doc.type)) continue
                val uri = doc.uri
                if (querySize(uri)?.let { it > maxTrackBytes } == true) continue
                result += uri to name
            }
        }
        return result
    }

    private fun isAudio(name: String, mime: String?): Boolean {
        if (name.startsWith(".") || name.startsWith("._")) return false
        if (!mime.isNullOrEmpty() && mime.startsWith("audio/")) return true
        return AUDIO_EXTENSIONS.any { name.endsWith(it, ignoreCase = true) }
    }

    private fun copyToInternal(uri: Uri, name: String, byteBudget: Long = maxTrackBytes): Uri {
        val dir = musicDir().apply { if (!exists() && !mkdirs()) throw MusicException(MusicFailure.UNREADABLE) }
        val limit = minOf(byteBudget, maxTrackBytes)
        val declaredSize = querySize(uri)
        if (declaredSize != null && declaredSize > limit) {
            throw MusicException(MusicFailure.TOO_LARGE)
        }
        val alreadyUsed = musicDirBytes()
        val required = declaredSize ?: limit
        if (alreadyUsed + required > maxTotalMusicBytes) {
            throw MusicException(MusicFailure.TOO_LARGE)
        }
        // Требуем место под реальный размер, если он известен; иначе — под потолок.
        if (dir.usableSpace < required + minFreeSpaceReserve) {
            throw MusicException(MusicFailure.NO_SPACE)
        }

        // nanoTime: при копировании папки несколько файлов попадают в одну
        // миллисекунду, и одинаковые имена затирали бы друг друга.
        var target: File
        do {
            target = File(dir, "${System.nanoTime()}_${sanitize(name)}")
        } while (target.exists())
        var written = 0L
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw MusicException(MusicFailure.UNREADABLE)
            input.use { stream ->
                FileOutputStream(target).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        written += read
                        if (written > limit) throw MusicException(MusicFailure.TOO_LARGE)
                        if (alreadyUsed + written > maxTotalMusicBytes) {
                            throw MusicException(MusicFailure.TOO_LARGE)
                        }
                        if (dir.usableSpace < minFreeSpaceReserve) {
                            throw MusicException(MusicFailure.NO_SPACE)
                        }
                        out.write(buffer, 0, read)
                    }
                }
            }
            if (written == 0L) throw MusicException(MusicFailure.UNREADABLE)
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

        // Лимиты обхода папки: без них каталог с тысячами файлов превращается
        // в многосекундный ANR и копирование мегабайтов «на всякий случай».
        const val MAX_FOLDER_TRACKS = 200
        const val MAX_FOLDER_DEPTH = 3

        // M-03: защита от патологических деревьев. Заметно выше нормальных
        // папок, поэтому 200 треков и глубина 3 не обрезаются.
        const val MAX_FOLDER_VISITED_ENTRIES = 10_000
        const val MAX_FOLDER_QUEUE_SIZE = 10_000

        // Общий бюджет на одну папку: 500 МБ — практический потолок, чтобы не
        // забить пользовательское хранилище и не упереться в OOM копирования.
        const val MAX_FOLDER_BYTES = 500L * 1024 * 1024
    }
}
