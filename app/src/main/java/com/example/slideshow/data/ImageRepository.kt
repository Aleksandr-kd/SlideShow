package com.example.slideshow.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.edit
import androidx.documentfile.provider.DocumentFile
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import coil.memory.MemoryCache
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.json.JSONArray

class ImageRepository(
    private val context: Context,
    private val thumbnailCache: ThumbnailCache
) {

    private val prefs = context.getSharedPreferences("images", Context.MODE_PRIVATE)

    companion object {
        private const val TAG = "ImageRepository"
    }

    // Максимальная глубина обхода дерева, чтобы защититься от StackOverflow
    // на глубоких/битых файловых системах.
    private val maxDepth = 32

    // Ограничение количества собираемых файлов из одного дерева, чтобы не
    // выгрузить всю флешку в память и не зависнуть на гигантских каталогах.
    private val maxCollectedFiles = 5000

    // SEC-06: предел размера файла, копируемого во внутреннее хранилище.
    // Без него выбор огромного файла заполнял /data и ронял устройство в DoS.
    private val maxCopyBytes = 64L * 1024 * 1024

    // Минимальный запас свободного места сверх размера копии.
    private val minFreeSpaceReserve = 16L * 1024 * 1024

    // M-02: общий потолок внутренних копий фото. Провайдер может врать про SIZE,
    // поэтому одного лимита на файл недостаточно: набор из тысяч копий способен
    // заполнить /data. Копии синхронизированы, чтобы параллельные копирования
    // не обходили общий лимит.
    private val maxTotalCopyBytes = 2L * 1024 * 1024 * 1024
    private val copyLock = Any()

    // M-03: защита от патологических деревьев. Лимит заметно выше обычных
    // 500–5000 фото, поэтому нормальные папки не обрезаются.
    private val maxVisitedEntries = 20_000
    // Очередь не должна обрезать обход раньше счётчика посещений: иначе
    // каталог с 6000 записей в одной папке терял бы файлы «хвоста».
    private val maxQueueSize = maxVisitedEntries

    // Размер порции при стриминге обхода дерева: каждые N найденных фото
    // список публикуется в поток, чтобы UI наполнялся постепенно, а не
    // «замирал» до конца обхода флешки.
    private val batchSize = 40

    // Поток изменений списка: экраны подписываются, чтобы не держать кэш
    // и всегда видеть актуальный набор картинок (слайдшоу в т.ч.).
    // extraBufferCapacity больше 1, чтобы порции при стриминге не терялись.
    private val _uris = MutableSharedFlow<List<Uri>>(replay = 1, extraBufferCapacity = 64)
    val uris: Flow<List<Uri>> = _uris.asSharedFlow()

    // Однократная очистка «сиротских» tmp-файлов от прерванных копий (процесс
    // убит между созданием tmp и атомарным renameTo) — иначе они копятся навсегда.
    // M-06: listFiles() — дисковый ввод-вывод, выносим с главного потока, чтобы
    // не тормозить старт приложения.
    init {
        Thread {
            runCatching {
                File(context.filesDir, "slideshow").listFiles()?.forEach { f ->
                    if (f.isFile && f.name.endsWith(".tmp")) f.delete()
                }
            }
        }.apply { isDaemon = true }.start()
    }

    // Расширения видео, которые надо исключать в любом случае. Нужны как fallback,
    // когда провайдер не отдаёт MIME (тип = null или application/octet-stream):
    // охватывают популярные контейнеры, чтобы видео не просочилось в слайд-шоу.
    private val videoExtensions = setOf(
        "mp4", "m4v", "mkv", "mov", "avi", "wmv", "flv", "webm", "3gp", "ts", "m2ts",
        "mpg", "mpeg", "m4p", "ogv", "vob"
    )

    // Возвращает true, если на входе видео. Проверяем и MIME, и расширение —
    // надёжнее, чем только MIME (у части провайдеров тип может быть null).
    private fun isVideo(fileName: String?, mime: String?): Boolean {
        if (!mime.isNullOrEmpty() && mime.startsWith("video/")) return true
        val ext = fileName?.substringAfterLast('.', "")?.lowercase()
        return ext in videoExtensions
    }

    // Возвращает true, если запись — изображение. MIME image/* либо, при его
    // отсутствии, расширение из известного списка (Video в любом случае не
    // проходит — см. isVideo). Служебные/скрытые файлы (AppleDouble «._*»,
    // «.DS_Store» и пр.) не считаются изображениями, даже если провайдер
    // отдаёт image/* по расширению имени.
    private fun isImage(fileName: String?, mime: String?): Boolean {
        val name = fileName?.substringAfterLast('/').orEmpty()
        if (name.startsWith("._") || name.startsWith(".")) return false
        if (isVideo(fileName, mime)) return false
        if (!mime.isNullOrEmpty() && mime.startsWith("image/")) return true
        if (mime.isNullOrEmpty() || mime == "application/octet-stream") {
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext in imageExtensions) return true
        }
        return false
    }

    // Расширения изображений для fallback, когда MIME недоступен.
    private val imageExtensions = setOf(
        "jpg", "jpeg", "png", "webp", "gif", "bmp", "svg", "avif",
        "heic", "heif", "jfif", "tif", "tiff"
    )

    // Emits current list to any collector that subscribes later.
    fun observeUris(): Flow<List<Uri>> = uris.flowOn(Dispatchers.IO)

    /** Результат добавления источника: сколько добавлено и упёрлись ли в лимит. */
    data class AddResult(val added: Int, val truncated: Boolean)

    // Adds a file or a tree. If it is a directory (tree URI), walks it recursively
    // and adds only images (MIME image/*), skipping video. The walk streams the
    // growing list in batches (batchSize), so the UI updates progressively instead
    // of waiting for the whole tree before showing anything.
    suspend fun addSource(uri: Uri): Int = addSourceLimited(uri, Int.MAX_VALUE).added

    /**
     * Как [addSource], но добавляет не больше [maxNew] новых URI (демо-лимит,
     * блок 58.3). Уже выбранные фото не трогаются; лишние новые не добавляются,
     * а [AddResult.truncated] сообщает, что пользователь упёрся в лимит.
     */
    suspend fun addSourceLimited(uri: Uri, maxNew: Int): AddResult {
        val limit = maxNew.coerceAtLeast(0)
        val existing = getUris().toMutableSet()
        val added = mutableListOf<Uri>()
        var truncated = false

        if (isTreeUri(uri)) {
            // Продлеваем (persistable) доступ к дереву до перезапуска, иначе после
            // перезапуска приложения URI детей из флэшки окажутся невалидными.
            persistTreeGrant(uri)
            val doc = DocumentFile.fromTreeUri(context, uri)
            var sinceLastSave = 0
            val collected = collectImages(doc, maxCollectedFiles) { child ->
                if (added.size >= limit) {
                    truncated = true
                    return@collectImages
                }
                if (existing.add(child.uri)) {
                    added.add(child.uri)
                    sinceLastSave++
                }
                // Публикуем промежуточные результаты порциями, чтобы главный экран
                // наполнялся по мере обхода, а не одним куском в самом конце.
                if (sinceLastSave >= batchSize) {
                    saveUris(existing.toList())
                    sinceLastSave = 0
                }
            }
            if (collected >= maxCollectedFiles) {
                // Обход упёрся в лимит — сообщаем в лог, чтобы обрезка не была тихой.
                Log.w(TAG, "Достигнут лимит $maxCollectedFiles файлов при обходе дерева")
            }
        } else {
            if (limit <= 0) {
                return AddResult(added = 0, truncated = true)
            }
            val mime = context.contentResolver.getType(uri) ?: ""
            if (isImage(queryDisplayName(uri), mime)) {
                val stored = makePersistent(uri)
                // Дубли: одна и та же картинка дважды не добавляется (URI стабилен).
                if (existing.add(stored)) added.add(stored)
            }
        }
        saveUris(existing.toList())
        return AddResult(added = added.size, truncated = truncated)
    }

    // Photo Picker grants a temporary Uri that is lost after a restart. Fix:
    // try to take a persistable grant; if that fails (Photo Picker), copy the
    // file into internal storage and return the internal Uri.
    private fun makePersistent(uri: Uri): Uri {
        // Внутренние копии уже персистентны.
        if (uri.scheme == "file" && isInternalCopy(uri)) return uri
        return try {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            uri
        } catch (e: SecurityException) {
            copyToInternal(uri)
        }
    }

    private fun copyToInternal(uri: Uri): Uri {
        return synchronized(copyLock) {
            val input = try {
                context.contentResolver.openInputStream(uri) ?: return@synchronized uri
            } catch (_: Exception) {
                return@synchronized uri
            }
            val declaredSize = querySize(uri)
            if (declaredSize != null && declaredSize > maxCopyBytes) {
                Log.w(TAG, "Файл больше лимита копирования, копия не создаётся")
                input.close()
                return@synchronized uri
            }
            val dir = File(context.filesDir, "slideshow").apply { mkdirs() }
            val ext = validExtension(queryDisplayName(uri))
            // Стабильное имя из SHA-256 исходного URI: повторное добавление той
            // же картинки даёт тот же файл и отсеивается как дубликат; коллизии
            // практически невозможны (в отличие от hashCode).
            val name = "${sha256(uri.toString()).substring(0, 24)}.$ext"
            val file = File(dir, name)
            // Уже скопированный файл не должен зависеть от общего квота:
            // иначе при достигнутом лимите повторное добавление теряло бы копию.
            if (file.exists()) {
                input.close()
                return@synchronized Uri.fromFile(file)
            }
            val alreadyUsed = internalCopiesBytes()
            if (declaredSize != null && alreadyUsed + declaredSize > maxTotalCopyBytes) {
                Log.w(TAG, "Превышен общий лимит внутренних копий")
                input.close()
                return@synchronized uri
            }
            // Для неизвестного размера резервируем место под максимальную копию,
            // а не только под запас: иначе поток может дописать диск до нуля.
            val requiredFree = (declaredSize ?: maxCopyBytes) + minFreeSpaceReserve
            if (dir.usableSpace < requiredFree) {
                Log.w(TAG, "Недостаточно свободного места для копии, пропуск")
                input.close()
                return@synchronized uri
            }
            // Пишем во временный файл и публикуем атомарным rename: если копия
            // оборвётся, в списке не останется «полузаписанного» битого файла.
            val tmp = File(dir, "$name.tmp")
            try {
                var written = 0L
                tmp.outputStream().use { outs ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        written += read
                        // SEC-06: жёсткий лимит, даже если провайдер соврал про SIZE.
                        if (written > maxCopyBytes) throw IOException("copy size limit exceeded")
                        if (alreadyUsed + written > maxTotalCopyBytes) {
                            throw IOException("total copy limit exceeded")
                        }
                        if (dir.usableSpace < minFreeSpaceReserve) {
                            throw IOException("not enough free space")
                        }
                        outs.write(buffer, 0, read)
                    }
                }
                if (tmp.renameTo(file)) {
                    Uri.fromFile(file)
                } else {
                    tmp.delete()
                    uri
                }
            } catch (_: Exception) {
                tmp.delete()
                uri
            } finally {
                input.close()
            }
        }
    }

    // Размер файла из провайдера (OpenableColumns.SIZE); null, если провайдер
    // его не сообщает — тогда работает только потоковый лимит записи.
    private fun querySize(uri: Uri): Long? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) {
                    cursor.getLong(idx).takeIf { it > 0 }
                } else {
                    null
                }
            }

    // Возвращает только «чистое» расширение (латиница/цифры, длина ≤ 5),
    // иначе фолбэк на "jpg". Не даёт "photo.v1" дать расширение "v1".
    // Расширение из одних цифр ("photo.2023") тоже не валидно — Coil не
    // распознает такой файл как изображение.
    private fun validExtension(displayName: String): String {
        val lastDot = displayName.lastIndexOf('.')
        if (lastDot <= 0 || lastDot == displayName.length - 1) {
            Log.w(TAG, "Нет понятного расширения, fallback jpg")
            return "jpg"
        }
        val ext = displayName.substring(lastDot + 1)
        return if (ext.matches(Regex("[a-zA-Z0-9]{1,5}")) && ext.any { it.isLetter() }) {
            ext.lowercase()
        } else {
            Log.w(TAG, "Невалидное расширение, fallback jpg")
            "jpg"
        }
    }

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    // Non-suspend имя файла (для использования в синхронных путях).
    private fun queryDisplayName(uri: Uri): String =
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx)
                ?: uri.lastPathSegment ?: ""
            else uri.lastPathSegment ?: ""
        } ?: uri.lastPathSegment ?: ""

    // SEC-03: проверка внутренней копии по каноническому пути и точному
    // родительскому каталогу. Строковый startsWith(filesDir.path) пропускал
    // ".../files/../../shared_prefs/..." и позволял удалять произвольные файлы
    // sandbox при подмене сохранённого списка URI (например, через backup).
    private fun internalCopiesDir(): File = File(context.filesDir, "slideshow")

    private fun internalCopiesBytes(): Long =
        internalCopiesDir().listFiles()
            ?.sumOf { if (it.isFile) it.length() else 0L }
            ?: 0L

    private fun isInternalCopy(uri: Uri): Boolean {
        if (uri.scheme != "file") return false
        val raw = uri.path ?: return false
        return runCatching {
            val root = internalCopiesDir().canonicalFile
            val target = File(raw).canonicalFile
            target.parentFile == root && target.isFile
        }.getOrDefault(false)
    }

    private fun isTreeUri(uri: Uri): Boolean {
        return try {
            DocumentsContract.isTreeUri(uri)
        } catch (_: Exception) {
            false
        }
    }

    // Запрашивает persistable-доступ к дереву. Если грант уже есть или система
    // его не даёт (например, на некоторых TV), безмолвно пропускаем — дети дерева
    // всё равно могут быть доступны на время сессии.
    private fun persistTreeGrant(uri: Uri) {
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    // L-01: для дерева грант общий на всех детей. Пока в списке есть хотя бы
    // один ребёнок этого дерева, грант нужен; после последнего — отпускаем.
    private fun releaseGrantIfUnused(removed: Uri, remaining: List<Uri>) {
        if (removed.scheme != "content") return

        if (isTreeChild(removed)) {
            val prefix = treeChildPrefix(removed)
            val stillUsed = remaining.any { isTreeChild(it) && treeChildPrefix(it) == prefix }
            if (!stillUsed) releaseGrant(Uri.parse(prefix))
        } else if (remaining.none { it == removed }) {
            releaseGrant(removed)
        }
    }

    // Отпускаем только гранты удаляемых фото. Нельзя брать все persisted grants:
    // среди них может быть грант папки с музыкой.
    private fun releaseGrantsFor(uris: List<Uri>) {
        val treePrefixes = uris
            .filter { it.scheme == "content" && isTreeChild(it) }
            .map { treeChildPrefix(it) }
            .toSet()
        treePrefixes.forEach { releaseGrant(Uri.parse(it)) }
        uris.filter { it.scheme == "content" && !isTreeChild(it) }
            .forEach { releaseGrant(it) }
    }

    private fun releaseGrant(uri: Uri) {
        runCatching {
            context.contentResolver.releasePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    // Итеративный BFS-обход дерева: не рекурсия и не материализация всей
    // директории разом. Очередь хранит только ещё не пройденные папки (а не файлы),
    // что резко снижает пик памяти на каталогах с десятками тысяч файлов.
    private fun collectImages(root: DocumentFile?, maxImages: Int, sink: (DocumentFile) -> Unit): Int {
        if (root == null) return 0
        val queue = ArrayDeque<Pair<DocumentFile, Int>>()
        queue.addLast(root to 0)
        var collected = 0
        var visited = 0
        while (queue.isNotEmpty()) {
            if (collected >= maxImages) return collected
            if (++visited > maxVisitedEntries) {
                Log.w(TAG, "Достигнут лимит $maxVisitedEntries записей при обходе дерева")
                return collected
            }
            val (doc, depth) = queue.removeFirst()
            if (doc.isDirectory) {
                if (depth + 1 > maxDepth) continue
                val children = runCatching { doc.listFiles() }.getOrNull() ?: continue
                for (child in children) {
                    if (queue.size >= maxQueueSize) break
                    queue.addLast(child to depth + 1)
                }
            } else if (doc.isFile) {
                val mime = doc.type ?: ""
                // image/* includes HEIF/HEIC, WebP, AVIF, GIF, BMP, SVG; video is skipped.
                // isImage дополнительно отсекает видео по расширению, если MIME пуст.
                if (isImage(doc.name, mime)) {
                    sink(doc)
                    collected++
                }
            }
        }
        return collected
    }

    fun getUris(): List<Uri> = loadUris()

    // Фото из папки (флэшки) хранятся как дети tree-URI, а фото из галереи —
    // как одиночные content:// (Photo Picker) или внутренние file:// копии.
    // Этого признака достаточно, чтобы разделить счётчики по плиткам без
    // дополнительного хранения источника в prefs.
    fun isFolderImage(uri: Uri): Boolean = isTreeChild(uri)

    // Removes URIs whose access grant is gone (e.g. expired Photo Picker grants
    // after a reinstall). Otherwise the list would keep dead "✕" tiles.
    suspend fun retainReadableUris(): List<Uri> = withContext(Dispatchers.IO) {
        val current = getUris()
        // Дерево (tree URI) даёт грант на ВСЕХ детей сразу: если доступен корень
        // дерева, валидны и все его дети. Проверяем по одному представителю на
        // дерево, а не каждый URI отдельно (для 500+ фото это 1 binder-запрос
        // вместо 1000+).
        val treeChecks = HashMap<String, Boolean>()
        val valid = current.filter { uri ->
            // Служебные файлы (AppleDouble «._*», dotfiles) — не изображения:
            // они не декодируются, а только «пустят» плитки в сетке.
            val name = uri.lastPathSegment
            if (name != null && (name.startsWith("._") || name.startsWith("."))) return@filter false
            if (isInternalCopy(uri)) {
                // Внутренние копии всегда доступны, если файл существует локально.
                uri.path?.let { File(it).exists() } == true
            } else if (isTreeChild(uri)) {
                val prefix = treeChildPrefix(uri)
                treeChecks.getOrPut(prefix) { checkIsReadableImage(uri) }
            } else {
                checkIsReadableImage(uri)
            }
        }
        if (valid.size != current.size) {
            val validSet = valid.toSet()
            current.filterNot { it in validSet }.forEach { releaseGrantIfUnused(it, valid) }
            saveUris(valid)
        }
        valid
    }

    // Дети дерева имеют вид content://authority/tree/<id>/document/<path>.
    // SEC-A2: проверяем структуру пути, а не подстроки: иначе любой URI вида
    // content://evil/tree/x/document/y считался «доверенным ребёнком дерева».
    private fun isTreeChild(uri: Uri): Boolean {
        if (uri.scheme != "content") return false
        val segs = uri.pathSegments ?: return false
        return segs.size >= 4 &&
            segs[0] == "tree" &&
            segs[1].isNotBlank() &&
            segs[2] == "document" &&
            segs.subList(3, segs.size).all { it.isNotBlank() }
    }

    // Ключ дерева — всё до первого /document/: children одного дерева обходят
    // его одинаково, достаточно проверить одного представителя.
    private fun treeChildPrefix(uri: Uri): String = uri.toString().substringBefore("/document/")

    // Проверяет доступность URI и то, что это изображение (MIME image/* без видео).
    private fun checkIsReadableImage(uri: Uri): Boolean = try {
        val mime = context.contentResolver.getType(uri).orEmpty()
        isImage(queryDisplayName(uri), mime.ifEmpty { null })
    } catch (_: Exception) {
        false
    }

    fun removeUri(uri: Uri) {
        deleteInternalCopy(uri)
        // SEC-05: удалённое фото не должно оставаться в декодированных кэшах Coil.
        invalidateImageCaches(uri)
        // A1: снимаем и постоянное превью, иначе плитка вернулась бы из кэша.
        thumbnailCache.remove(uri)
        val remaining = getUris().filterNot { it == uri }
        saveUris(remaining)
        // L-01: отпускаем persisted-грант только когда он больше не нужен.
        // Для дерева — лишь после удаления последнего ребёнка этого дерева,
        // иначе остальные фото папки станут недоступны.
        releaseGrantIfUnused(uri, remaining)
    }

    @OptIn(ExperimentalCoilApi::class)
    fun clear() {
        val current = getUris()
        current.forEach { uri ->
            deleteInternalCopy(uri)
            invalidateImageCaches(uri)
        }
        // Полная зачистка кэшей: иначе «Удалить всё» оставляло превью и кадры
        // слайд-шоу на диске (cacheDir/image_cache) и в памяти.
        context.imageLoader.memoryCache?.clear()
        context.imageLoader.diskCache?.clear()
        // A1: постоянный кэш превью — тоже под ноль, иначе плитки вернутся.
        thumbnailCache.clear()
        saveUris(emptyList())
        releaseGrantsFor(current)
    }

    // FE-M3: ключи памяти теперь содержат размер декодирования
    // («#preview@<px>», «#full@<w>x<h>»), поэтому точечно удалять нечего —
    // убираем все варианты по префиксу uri.
    @OptIn(ExperimentalCoilApi::class)
    private fun invalidateImageCaches(uri: Uri) {
        val key = uri.toString()
        val memoryCache = context.imageLoader.memoryCache
        if (memoryCache != null) {
            memoryCache.keys
                .map { it.key }
                .filter { it == key || it.startsWith("$key#") }
                .forEach { cacheKey ->
                    runCatching { memoryCache.remove(MemoryCache.Key(cacheKey)) }
                }
        }
        runCatching { context.imageLoader.diskCache?.remove(key) }
    }

    private fun deleteInternalCopy(uri: Uri) {
        if (!isInternalCopy(uri)) return
        val path = uri.path ?: return
        if (!File(path).delete()) {
            Log.w(TAG, "Не удалось удалить внутреннюю копию")
        }
    }

    private fun loadUris(): List<Uri> {
        val raw = prefs.getString("uris", null) ?: return emptyList()
        // Снимок persisted-грантов берём один раз: persistedUriPermissions —
        // binder-вызов, а URI в списке может быть несколько тысяч.
        val grants = persistedReadGrantUris()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    try {
                        val parsed = Uri.parse(arr.getString(i))
                        if (parsed.isValidUri(grants)) add(parsed)
                    } catch (_: Exception) {
                        // Пропускаем битые записи.
                    }
                }
            }
        } catch (_: Exception) {
            // Фолбэк на старый формат (перенос строки) при обновлении приложения.
            raw.split("\n")
                .filter { it.isNotBlank() && Uri.parse(it).isValidUri(grants) }
                .map { Uri.parse(it) }
        }
    }

    private fun persistedReadGrantUris(): List<Uri> = runCatching {
        context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission }
            .map { it.uri }
    }.getOrDefault(emptyList())

    // Допустимы только ссылки на файловые провайдеры (content://) либо нашу
    // внутреннюю копию (file://). Всё прочее (случайные строки после валидации
    // UI не пройдут) отбрасываем молча. Сегменты ".." запрещены: content-URI
    // с обходом каталога не должен доживать до ContentResolver.
    //
    // SEC-A2: persisted-грант обязателен для ЛЮБОГО content:// URI, включая
    // детей tree. Исключение «ребёнок дерева валиден без гранта» позволяло
    // подменённому images.xml подсунуть произвольный document-URI любого
    // провайдера. Без persisted-гранта доступ всё равно теряется после
    // перезапуска, поэтому retainReadableUris() такую запись удалил бы.
    private fun Uri.isValidUri(grants: List<Uri>): Boolean = when (scheme) {
        "content" -> pathSegments.none { it == ".." } &&
            hasPersistedReadGrant(this, grants)
        "file" -> isInternalCopy(this)
        else -> false
    }

    private fun hasPersistedReadGrant(uri: Uri, grants: List<Uri>): Boolean {
        val target = uri.toString()
        return grants.any { grant ->
            val granted = grant.toString()
            target == granted || target.startsWith(granted.trimEnd('/') + "/")
        }
    }

    private fun saveUris(uris: List<Uri>) {
        val json = JSONArray().apply {
            uris.forEach { put(it.toString()) }
        }
        prefs.edit { putString("uris", json.toString()) }
        _uris.tryEmit(uris)
    }
}
