package com.example.slideshow.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import androidx.annotation.RequiresApi
import coil.ImageLoader
import coil.decode.DecodeResult
import coil.decode.Decoder
import coil.decode.ImageSource
import coil.fetch.SourceResult
import coil.request.Options
import coil.size.Dimension
import coil.size.Size
import com.aliyun.libheif.HeifInfo
import com.aliyun.libheif.HeifNative
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Buffer

/**
 * Кастомный Coil-декодер для статичных HEIC/HEIF.
 *
 * Зачем: системный путь (ImageDecoder/BitmapFactory) на физических устройствах
 * часто уходит на аппаратный HEVC-кодек, который на ряде прошивок выдаёт битый
 * chroma (фиолетово-синий оттенок). На эмуляторе дефекта нет — там software-путь.
 * Здесь HEIC декодируется нативно через libheif (Aliyun) → libde265 — чистый
 * CPU-декодер, одинаковый на любой версии Android («как на эмуляторе»).
 *
 * Декодер захватывает ТОЛЬКО HEIC/HEIF. Прочие форматы (включая AVIF) идут
 * стандартным путём Coil и не затрагиваются.
 */
// SEC-04: жёсткий лимит на размер входного файла (защита от гигантского файла
// с флешки). Верхняя граница динамическая: не больше четверти heap, иначе
// чтение файла в память само по себе уронит процесс.
private const val MAX_HEIC_BYTES = 128L * 1024 * 1024

// Санити-потолок на заявленные в контейнере размеры. 300 МП — выше любого
// реального сенсора (200–250 МП); заголовок 60000x60000 (3.6 ГП) поддельный.
private const val MAX_SANE_PIXELS = 300_000_000L

private fun maxInputBytes(): Long =
    minOf(MAX_HEIC_BYTES, Runtime.getRuntime().maxMemory() / 4)
        .coerceAtLeast(16L * 1024 * 1024)

/**
 * Сколько пикселей libheif может декодировать в полном размере одновременно
 * с масштабированной копией. libheif умеет декодировать только в полный размер,
 * поэтому бюджет считаем от heap: ~40% доступной памяти на полный ARGB-битмап
 * (4 байта/пиксель). Всё, что не влезает, уходит системному декодеру с
 * сэмплированием — так показываются и 48, и 200 МП.
 */
private fun fullDecodePixelBudget(inputBytesSize: Int): Long {
    val maxHeap = Runtime.getRuntime().maxMemory()
    val available = (maxHeap - inputBytesSize).coerceAtLeast(maxHeap / 4)
    return (available * 2 / 5 / 4).coerceAtLeast(1_000_000L)
}

/** Бюджет на итоговый (уже уменьшенный) битмап для системного декодера. */
private fun resultPixelBudget(): Long =
    (Runtime.getRuntime().maxMemory() / 6 / 4).coerceAtLeast(1_000_000L)

/** Потолок длинной стороны, если Coil вообще не передал целевой размер. */
private const val MAX_UNDEFINED_TARGET = 4096

/**
 * Максимальная сторона квадратного запроса, при которой отдаём встроенную
 * HEIC-миниатюру вместо полного декода. Плитка сетки ≤ этого значения даже на
 * самой плотной раскладке; слайд-шоу запрашивает размер экрана (не квадрат).
 */
private const val THUMB_SQUARE_MAX = 1024

class HeicDecoder(
    private val source: ImageSource,
    private val options: Options,
) : Decoder {

    override suspend fun decode(): DecodeResult = withContext(Dispatchers.Default) {
        try {
            val inputBytes = readInput()
            try {
                decodeWithLibheif(inputBytes)
            } catch (_: Exception) {
                // libheif может не осилить отдельные варианты контейнера
                // (10-bit, aux-изображения, uncommon tiling) — не теряем кадр.
                decodeWithPlatform(inputBytes)
            }
        } catch (e: Throwable) {
            if (e is OutOfMemoryError) throw IllegalStateException("HEIC out of memory", e)
            throw e
        } finally {
            source.close()
        }
    }

    private fun readInput(): ByteArray {
        val declaredLength = source.fileOrNull()?.toFile()?.length() ?: 0L
        val limit = maxInputBytes()
        if (declaredLength > limit) {
            throw IllegalStateException("HEIC file too large: $declaredLength bytes")
        }

        // SEC-04 (single buffer): если размер известен заранее (файл или
        // провайдер, отдающий длину), читаем сразу в один ByteArray точного
        // размера. Раньше путь шёл через okio.Buffer + readByteArray(), и на
        // пике в памяти лежали и сегменты Buffer, и итоговый массив (2× файл).
        if (declaredLength in 1L..limit) {
            return readExact(declaredLength.toInt())
        }

        // Размер неизвестен (типичный content:// из Photo Picker/SAF): читаем
        // поток порциями и проверяем лимит ДО записи очередного куска.
        // readByteArray() сначала тянул весь файл в память, поэтому content://
        // с неизвестным размером мог уронить процесс ещё до проверки :109.
        val out = Buffer()
        val buffer = ByteArray(64 * 1024)
        var total = 0L

        source.source().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break

                total += read
                if (total > limit) {
                    throw IllegalStateException("HEIC file too large: $total bytes")
                }
                out.write(buffer, 0, read)
            }
        }

        if (out.size == 0L) throw IllegalStateException("HEIC empty input")
        return out.readByteArray()
    }

    /** Точный буфер под уже известную длину — без промежуточной копии. */
    private fun readExact(length: Int): ByteArray {
        val bytes = ByteArray(length)
        var offset = 0
        source.source().use { input ->
            while (offset < length) {
                val read = input.read(bytes, offset, length - offset)
                if (read == -1) break
                offset += read
            }
        }
        if (offset == 0) throw IllegalStateException("HEIC empty input")
        // Провайдер мог отдать длину больше фактической — обрезаем.
        return if (offset == length) bytes else bytes.copyOf(offset)
    }

    private fun decodeWithLibheif(inputBytes: ByteArray): DecodeResult {
        if (!HeifNative.isHeic(inputBytes.size.toLong(), inputBytes)) {
            throw IllegalStateException("Not a HEIC container")
        }

        val info = HeifInfo()
        if (!HeifNative.getInfo(info, inputBytes.size.toLong(), inputBytes)) {
            throw IllegalStateException("Unable to read HEIC info")
        }
        val frames = info.frameList
        if (frames.isEmpty()) throw IllegalStateException("HEIC has no frames")
        val srcWidth = frames[0].width
        val srcHeight = frames[0].height
        if (srcWidth <= 0 || srcHeight <= 0) throw IllegalStateException("HEIC invalid size")

        val pixels = srcWidth.toLong() * srcHeight.toLong()
        // SEC-04: поддельный заголовок (гигапиксели) не декодируем вообще.
        if (pixels > MAX_SANE_PIXELS) {
            throw IllegalStateException("HEIC dimensions are not plausible: ${srcWidth}x${srcHeight}")
        }

        val (outWidth, outHeight) = resolveOutputSize(srcWidth, srcHeight)

        // Быстрый путь для плиток сетки: маленький квадратный запрос (так грузит
        // только сетка выбора — .size(previewSizePx) ставит равные стороны).
        // Берём встроенную HEIC-миниатюру 'thmb' вместо полного декода. Основной
        // кадр в HEIC с телефона — grid из десятков HEVC-плиток (напр. 48×512²
        // для 4032×3024), поэтому это единственный реальный способ ускорить
        // первый проход без потери корректности цветов (декодирует тот же
        // libheif). Полноэкранное слайд-шоу запрашивает пару (screenW, screenH),
        // ширина != высота, и сюда не попадает.
        if (isSmallSquareRequest()) {
            val thumb = HeifThumbNative.decodeThumbnail(inputBytes)
            if (thumb != null) {
                return DecodeResult(
                    BitmapDrawable(options.context.resources, thumb),
                    isSampled = true,
                )
            }
        }

        // Полноразмерный декод возможен только если битмап влезает в память.
        // Для 48/200 МП libheif не умеет сэмплировать — отдаём системному.
        val budget = fullDecodePixelBudget(inputBytes.size)
        if (pixels > budget) {
            // Целевой размер пересчитываем в decodeWithPlatform: он умеет
            // ограничить кадр, если Coil не передал размер вообще.
            return decodeWithPlatform(inputBytes, srcWidth to srcHeight)
        }

        val fullBitmap = try {
            Bitmap.createBitmap(srcWidth, srcHeight, Bitmap.Config.ARGB_8888)
        } catch (e: OutOfMemoryError) {
            throw IllegalStateException("HEIC bitmap allocation failed", e)
        }
        val ok = HeifNative.toRgba(inputBytes.size.toLong(), inputBytes, fullBitmap)
        if (!ok) {
            fullBitmap.recycle()
            throw IllegalStateException("libheif decode failed")
        }

        val result = if (outWidth != srcWidth || outHeight != srcHeight) {
            val scaled = try {
                Bitmap.createScaledBitmap(fullBitmap, outWidth, outHeight, /* filter = */ true)
            } catch (e: OutOfMemoryError) {
                fullBitmap.recycle()
                throw IllegalStateException("HEIC scaling failed", e)
            }
            fullBitmap.recycle()
            scaled
        } else {
            fullBitmap
        }

        val sampled = result.width != srcWidth || result.height != srcHeight
        return DecodeResult(BitmapDrawable(options.context.resources, result), isSampled = sampled)
    }

    /**
     * Системный декодер с сэмплированием: единственный путь для кадров, которые
     * libheif физически не может декодировать без гигантской аллокации
     * (48 МП, 200 МП). Итоговый битмап ограничен размером экрана/ячейки.
     */
    private fun decodeWithPlatform(
        inputBytes: ByteArray,
        knownSize: Pair<Int, Int>? = null,
        knownTarget: Pair<Int, Int>? = null,
    ): DecodeResult {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { decodeWithImageDecoder(inputBytes) }
                .getOrNull()
                ?.let { bmp ->
                    return DecodeResult(BitmapDrawable(options.context.resources, bmp), isSampled = true)
                }
        }

        val src = knownSize ?: readBounds(inputBytes)
            ?: throw IllegalStateException("Unable to read image bounds")
        val target = knownTarget ?: safeOutputSize(src.first, src.second)
        val bmp = decodeWithBitmapFactory(inputBytes, target.first, target.second)
            ?: throw IllegalStateException("Platform HEIC decode failed")
        return DecodeResult(BitmapDrawable(options.context.resources, bmp), isSampled = true)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeWithImageDecoder(inputBytes: ByteArray): Bitmap {
        val imageSource = ImageDecoder.createSource(ByteBuffer.wrap(inputBytes))
        return ImageDecoder.decodeBitmap(imageSource) { decoder, info, _ ->
            // Аппаратный аллокатор, если доступен: 200 МП в software слишком долго.
            decoder.allocator = ImageDecoder.ALLOCATOR_DEFAULT
            decoder.isMutableRequired = false
            // info.size — размер ПОСЛЕ трансформаций контейнера (irot/imir) и
            // EXIF-ориентации: для 400x300 с irot=90° ImageDecoder отдаёт 300x400.
            // BitmapFactory bounds при этом возвращает ispe (400x300) без поворота,
            // и setTargetSize по ним растягивал/сплющивал кадр. Считаем цель от
            // реальных (ориентированных) размеров.
            val orientedWidth = info.size.width
            val orientedHeight = info.size.height
            val target = safeOutputSize(orientedWidth, orientedHeight)
            decoder.setTargetSize(target.first, target.second)
        }
    }

    private fun decodeWithBitmapFactory(inputBytes: ByteArray, outWidth: Int, outHeight: Int): Bitmap? {
        val src = readBounds(inputBytes) ?: return null
        // Не опускаемся ниже 4x пикселей цели: крупный сэмпл + точный ресайз
        // фильтром дают заметно лучшую детализацию, чем максимально грубый декод.
        val targetPixels = outWidth.toLong() * outHeight.toLong() * 4
        var sample = 1
        while (sample < 32) {
            val w = src.first / (sample * 2)
            val h = src.second / (sample * 2)
            if (w <= 0 || h <= 0 || w.toLong() * h.toLong() <= targetPixels) break
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = runCatching {
            BitmapFactory.decodeByteArray(inputBytes, 0, inputBytes.size, opts)
        }.getOrNull() ?: return null
        // Вписываем в цель с сохранением собственных пропорций raw: если bounds
        // не совпали с ориентацией контента, лучше уменьшить, чем исказить.
        val fit = fitWithin(raw.width, raw.height, outWidth, outHeight)
        if (raw.width == fit.first && raw.height == fit.second) return raw
        val scaled = runCatching {
            Bitmap.createScaledBitmap(raw, fit.first, fit.second, /* filter = */ true)
        }.getOrNull()
        if (scaled != null && scaled !== raw) raw.recycle()
        return scaled ?: raw
    }

    private fun readBounds(inputBytes: ByteArray): Pair<Int, Int>? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(inputBytes, 0, inputBytes.size, opts)
        return if (opts.outWidth > 0 && opts.outHeight > 0) opts.outWidth to opts.outHeight else null
    }

    /** Размер вывода по запросу Coil (не апскейлим, пропорции сохраняем). */
    private fun resolveOutputSize(srcWidth: Int, srcHeight: Int): Pair<Int, Int> {
        val targetWidth = options.size.resolveWidth(srcWidth)
        val targetHeight = options.size.resolveHeight(srcHeight)
        return fitWithin(srcWidth, srcHeight, targetWidth, targetHeight)
    }

    /**
     * Маленький квадратный запрос — сигнатура плитки сетки выбора: она грузит
     * `.size(previewSizePx)`, то есть ширину = высоте. Слайд-шоу запрашивает
     * пару (screenW, screenH), и на реальных экранах ширина != высота.
     */
    private fun isSmallSquareRequest(): Boolean {
        val w = options.size.width
        val h = options.size.height
        return w is Dimension.Pixels && h is Dimension.Pixels &&
            w.px == h.px && w.px <= THUMB_SQUARE_MAX
    }

    /**
     * Целевой размер для системного декодера с защитой от «размер не задан»:
     * если Coil не передал целевой размер, огромный кадр всё равно уменьшаем
     * до безопасного бюджета, иначе сэмплирование бессмысленно.
     */
    private fun safeOutputSize(srcWidth: Int, srcHeight: Int): Pair<Int, Int> {
        val undefined = options.size.width is Dimension.Undefined &&
            options.size.height is Dimension.Undefined
        if (undefined) {
            val longSide = maxOf(srcWidth, srcHeight)
            if (longSide > MAX_UNDEFINED_TARGET) {
                return fitWithin(
                    srcWidth,
                    srcHeight,
                    MAX_UNDEFINED_TARGET,
                    MAX_UNDEFINED_TARGET,
                )
            }
        }
        val (w0, h0) = resolveOutputSize(srcWidth, srcHeight)
        val limit = resultPixelBudget()
        val pixels = w0.toLong() * h0.toLong()
        if (pixels <= limit) return w0 to h0
        val k = kotlin.math.sqrt(limit.toDouble() / pixels)
        return (w0 * k).roundToInt().coerceAtLeast(1) to
            (h0 * k).roundToInt().coerceAtLeast(1)
    }

    class Factory : Decoder.Factory {
        override fun create(
            result: SourceResult,
            options: Options,
            imageLoader: ImageLoader,
        ): Decoder? {
            val name = result.source.fileOrNull()?.name?.lowercase(Locale.US).orEmpty()
            val mime = result.mimeType?.lowercase(Locale.US).orEmpty()
            // Матчим расширение целиком, а не подстроку: файл "photo.heic.jpg"
            // — это JPEG и должен идти стандартным путём Coil.
            if (name.endsWith(".heic") || name.endsWith(".heif") ||
                mime.startsWith("image/heic") || mime.startsWith("image/heif")
            ) {
                return HeicDecoder(result.source, options)
            }
            return null
        }
    }
}

private fun Size.resolveWidth(original: Int): Int = when (val w = width) {
    is Dimension.Pixels -> w.px
    Dimension.Undefined -> original
}

private fun Size.resolveHeight(original: Int): Int = when (val h = height) {
    is Dimension.Pixels -> h.px
    Dimension.Undefined -> original
}

/**
 * Вписывает srcWidth×srcHeight в maxWidth×maxHeight с сохранением пропорций
 * и без апскейла. Общая логика для libheif-пути, ImageDecoder и BitmapFactory:
 * после irot/EXIF размеры источника могут быть повёрнуты (300×400 вместо
 * 400×300), и расчёт цели по «сырым» bounds ломал пропорции.
 */
internal fun fitWithin(
    srcWidth: Int,
    srcHeight: Int,
    maxWidth: Int,
    maxHeight: Int,
): Pair<Int, Int> {
    if (srcWidth <= 0 || srcHeight <= 0 || maxWidth <= 0 || maxHeight <= 0) {
        return srcWidth.coerceAtLeast(1) to srcHeight.coerceAtLeast(1)
    }
    val scale = minOf(
        maxWidth.toFloat() / srcWidth,
        maxHeight.toFloat() / srcHeight,
        1f,
    )
    if (scale >= 1f) return srcWidth to srcHeight
    return (srcWidth * scale).roundToInt().coerceAtLeast(1) to
        (srcHeight * scale).roundToInt().coerceAtLeast(1)
}
