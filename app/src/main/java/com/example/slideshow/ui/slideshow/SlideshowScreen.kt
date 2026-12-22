package com.example.slideshow.ui.slideshow

import android.app.Activity
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import com.example.slideshow.R
import com.example.slideshow.model.TransitionMode
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

// Размер буфера предзагрузки слайд-шоу: сколько кадров вперёд (помимо текущего)
// держим «готовыми» в кэше Coil. Поднято с 3 до 5: software-декодирование HEIC
// (libheif) медленнее аппаратного, и следующий кадр успевает догрузиться к моменту
// перехода — меньше мигание/задержка на смене кадра. Дальше не растим, чтобы не
// повышать риск OOM пиково на слабых устройствах.
private const val BUFFER_SIZE = 5

// S1: размер запроса мгновенной заглушки кадра. Он КВАДРАТНЫЙ и маленький —
// по этому признаку HeicDecoder отдаёт встроенную HEIC-миниатюру ('thmb', ~320)
// вместо полного декода. Для прочих форматов это просто уменьшенный декод.
// Заглушка видна, пока грузится полный кадр (screenW×screenH), и убирает
// чёрную вспышку/«залипание» чужого кадра при смене.
private const val THUMB_FRAME_DIM = 512

// Сколько ждём готовности кадра перед показом (AOSP-паттерн «decode-ahead →
// show»). Пока кадр не готов — на экране держится предыдущий, чёрной вспышки
// нет. Ограничение нужно только чтобы вечно не ждать битый/недоступный файл.
private const val READY_TIMEOUT_MS = 4_000L

@Composable
fun SlideshowScreen(
    viewModel: SlideshowViewModel,
    onBack: () -> Unit
) {
    // Защита от повторного «назад» (быстрый двойной тап по кнопке-стрелке, либо
    // кнопка + BackHandler). Первый popBackStack запускает exit-анимацию перехода;
    // второй вызов в этот момент мог ломать стек навигации и оставлять белый экран.
    // Guard живёт вместе с экраном и исчезает, когда тот выходит из композиции.
    var backHandled by remember { mutableStateOf(false) }
    val handleBack: () -> Unit = {
        if (!backHandled) {
            backHandled = true
            onBack()
        }
    }

    val view = LocalView.current
    val activity = view.context as? Activity
    val controller = remember(activity) {
        activity?.let { WindowCompat.getInsetsController(it.window, view) }
    }
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // FE-M9: во время показа на экране личные фото — запрещаем скриншоты,
        // запись экрана и thumbnail в Recents. Флаг снимается при выходе.
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            controller?.show(WindowInsetsCompat.Type.systemBars())
            // Фиксируем снимок сессии и останавливаем музыку, когда экран закрывают.
            // Повторный вызов из onBack идемпотентен.
            viewModel.onExit()
        }
    }

    BackHandler { handleBack() }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val current = state.current

    // Размер кадра слайд-шоу (C1): декодируем до разрешения экрана, а не до
    // полного оригинала (обычно 12–50 МП, которые экран всё равно не покажет).
    // Это ускоряет загрузку каждого кадра в разы.
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val (screenW, screenH) = remember(configuration, density) {
        val size = with(density) {
            Size(configuration.screenWidthDp.dp.toPx(), configuration.screenHeightDp.dp.toPx())
        }
        size.width.roundToInt().coerceAtLeast(1) to
            size.height.roundToInt().coerceAtLeast(1)
    }
    val imageLoader = context.imageLoader

    // Постоянный слот предзагрузки: фоновый цикл (Dispatchers.IO) держит в кэше
    // текущий кадр и следующие 10. Работает параллельно таймеру и НЕ блокирует
    // UI (imageLoader.execute перенесён в IO). Слот не перезапускается на каждом
    // кадре (position не в ключах) — при смене позиции дозаливаются только
    // недостающие кадры, наработанный буфер не сбрасывается.
    // ВАЖНО: в «готовые» попадают ТОЛЬКО кадры, чей execute вернул drawable.
    // Битый/недоступный файл не помечается — иначе SubcomposeAsyncImage показал
    // бы чёрный error-слот как «кадр» слайд-шоу.
    val total = state.total
    val order = state.order
    val imageRequest: (Uri) -> ImageRequest = { uri ->
        ImageRequest.Builder(context)
            .data(uri)
            .size(screenW, screenH)
            // Явный и стабильный ключ памяти: без него getMemoryCacheKey() на
            // собранном запросе возвращает null (Coil вычисляет ключ позже в
            // конвейере), и проверка isCachedInMemory ниже ложно возвращала false,
            // снимая флаг готовности у ВСЕХ кадров — слайд-шоу застревало на первом.
            // Этот ключ используют и показ (SubcomposeAsyncImage), и prefetch,
            // поэтому сверка с кэшем точная.
            .memoryCacheKey("$uri#full@${screenW}x$screenH")
            .diskCacheKey(uri.toString())
            .build()
    }
    // S1: запрос мгновенной заглушки — встроенная HEIC-миниатюра текущего кадра.
    // Отдельный ключ памяти (#thumb), иначе маленькая миниатюра перетрёт кадр
    // слайд-шоу (#full) в memory cache. diskCacheKey общий с оригиналом — читаем
    // закодированные байты из disk-кэша Coil, а не с флешки повторно.
    val thumbRequest: (Uri) -> ImageRequest = { uri ->
        ImageRequest.Builder(context)
            .data(uri)
            .size(THUMB_FRAME_DIM)
            .memoryCacheKey("$uri#thumb")
            .diskCacheKey(uri.toString())
            .build()
    }
    // Реально ли кадр лежит в memory cache Coil. Ключ берём из памяти запроса
    // (memoryCacheKey вычисляется Coil из data+size), поэтому проверка точная.
    // Coil-кэш LRU: старые кадры вытесняются, и флаг readyUris без этой сверки
    // «застревает» — отсюда мелькание кадров спустя минуты прокрутки.
    val isCachedInMemory: (Uri) -> Boolean = { uri ->
        val key = imageRequest(uri).memoryCacheKey
        if (key == null) false else imageLoader.memoryCache?.get(key) != null
    }
    LaunchedEffect(state.images, order, screenW, screenH) {
        if (total <= 0) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            while (isActive) {
                val s = viewModel.uiState.value
                val t = s.total
                if (t <= 0) {
                    delay(300)
                    continue
                }
                // Окно готовности: текущий кадр (k = 0) + 5 следующих по кругу.
                // Кадры, у которых не истёк backoff после череды сбоев (shouldPreload),
                // пропускаются — битый файл не блокирует дозаливку остального буфера.
                // «Готовность» сверяется с РЕАЛЬНЫМ наличием в memory cache Coil:
                // если кадр помечен готовым, но его битмап вытеснен из кэша (LRU),
                // снимаем флаг — иначе таймер перескакивал такие кадры (мелькание
                // фото спустя несколько минут, когда кэш наполняется).
                val missing = (0 until BUFFER_SIZE + 1).firstNotNullOfOrNull { k ->
                    val idx = s.order.getOrNull((s.position + k) % t) ?: return@firstNotNullOfOrNull null
                    val uri = s.images.getOrNull(idx) ?: return@firstNotNullOfOrNull null
                    // «Готовность» будущих кадров сверяем с РЕАЛЬНЫМ наличием в memory
                    // cache Coil: если кадр помечен готовым, но его битмап вытеснен
                    // (LRU), снимаем флаг — иначе таймер перескакивал такие кадры.
                    // ТЕКУЩИЙ кадр (k == 0) уже на экране и его флаг НЕ трогаем:
                    // кратковременное отсутствие в кэше (момент перехода) иначе
                    // снимало бы готовность у показываемого фото → оно «мигало».
                    if (k > 0 && viewModel.isUriReady(uri) && !isCachedInMemory(uri)) {
                        viewModel.onFrameEvicted(uri)
                    }
                    uri.takeUnless { viewModel.isUriReady(uri) || !viewModel.shouldPreload(uri) }
                }
                if (missing == null) {
                    delay(300)
                    continue
                }
                // L-06: отмену корутины пробрасываем, а не глотаем в runCatching.
                val result = try {
                    imageLoader.execute(imageRequest(missing))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                val ok = result?.drawable != null
                if (ok) {
                    viewModel.onFrameLoaded(missing)
                } else {
                    // Сбой загрузки: уводим кадр в backoff, чтобы цикл не долбил
                    // один и тот же битый/недоступный uri каждые 50 мс вечно.
                    viewModel.markFrameUnavailable(missing)
                }
                // Небольшая пауза между загрузками, чтобы не забивать кэш одной
                // пачкой и давать UI успевать отрисовывать текущий кадр.
                delay(50)
            }
        }
    }

    var controlsVisible by remember { mutableStateOf(true) }
    // Инкрементируется при каждом взаимодействии, чтобы перезапускать таймер скрытия контролов.
    var controlsInteraction by remember { mutableIntStateOf(0) }

    LaunchedEffect(controlsVisible, state.playing, controlsInteraction) {
        if (controlsVisible && state.playing) {
            delay(4000)
            controlsVisible = false
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.onStop() }
    // SEC-14: возврат из фона — снимаем авто-паузу только если показ шёл до
    // сворачивания. Ручная пауза остаётся ручной.
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onStart() }

    if (current == null) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.slideshow_no_images), color = Color.White)
                IconButton(onClick = handleBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.slideshow_back), tint = Color.White)
                }
            }
        }
        return
    }

    // AOSP-паттерн «сначала декодируй — потом показывай»: на экране всегда
    // ГОТОВЫЙ кадр. `shown` меняется только когда целевой кадр уже в memory
    // cache Coil, поэтому AnimatedContent переходит между двумя готовыми
    // кадрами — чёрной вспышки нет даже при интервале 1–2 с. Не успел декод —
    // держим предыдущий кадр (как стоковая галерея), а не чёрный экран.
    //
    // ВАЖНО: отдельную переменную `previous` для нижнего слоя-подложки НЕ
    // заводить — см. предупреждение у AnimatedContent ниже (регрессия 22.12.2026).
    var shown by remember { mutableStateOf(current) }
    LaunchedEffect(current, screenW, screenH) {
        val target = current
        if (target == shown) {
            viewModel.onFrameDisplayed(target)
            return@LaunchedEffect
        }
        val deadline = System.currentTimeMillis() + READY_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline && !isCachedInMemory(target)) {
            delay(16)
        }
        shown = target
        // Сообщаем VM, что кадр реально показан: таймер ждёт именно этого и лишь
        // потом переходит к следующему — без «забегания» вперёд (баг Redmi 8:
        // показ замирал, потом перескакивал через много кадров).
        viewModel.onFrameDisplayed(target)
    }
    // Номер кадра — от ФАКТИЧЕСКИ показанного (shown), а не от позиции таймера:
    // при отставании декода счётчик не убегает вперёд картинки.
    val shownNumber = state.images.indexOf(shown).takeIf { it >= 0 }?.plus(1)
        ?: (state.order.getOrNull(state.position) ?: state.position) + 1

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                var dragAccum = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragAccum = 0f },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        dragAccum += dragAmount
                    },
                    onDragEnd = {
                        val threshold = 100f
                        when {
                            dragAccum <= -threshold -> { viewModel.next(); controlsInteraction++ }
                            dragAccum >= threshold -> { viewModel.previous(); controlsInteraction++ }
                        }
                        dragAccum = 0f
                    },
                    onDragCancel = { dragAccum = 0f }
                )
            }
            .pointerInput(Unit) {
                detectTapGestures {
                    val willShow = !controlsVisible
                    controlsVisible = willShow
                    controlsInteraction++
                    controller?.hide(WindowInsetsCompat.Type.systemBars())
                }
            }
    ) {
        // Длительность перехода — АБСОЛЮТНАЯ и НЕ зависит от «Времени показа»:
        // «Медленно» всегда 1.6 с, «Средняя» 1.2 с, «Быстро» 0.8 с — и при 1 с,
        // и при 100 с интервале.
        //
        // ВАЖНО (регрессия 22.12.2026, не повторять): под AnimatedContent НЕЛЬЗЯ
        // держать постоянную подложку с предыдущим кадром (AsyncImage(previous)
        // отдельным слоем под AnimatedContent). Она не удаляется вместе с
        // завершившимся переходом и живёт до следующей смены кадра. Когда у
        // соседних фото разные пропорции (вертикаль 300×400 → горизонталь
        // 400×300), ContentScale.Fit оставляет чёрные поля, и в них просвечивает
        // этот предыдущий кадр — «одна фотка наложилась на другую». Раньше
        // наложение маскировалось сплющиванием HEIC в старом фолбэке (62.10),
        // после фикса пропорции стали реальными и баг стал виден. По той же
        // причине подложка не нужна для SLIDE/ZOOM/FLIP: AnimatedContent сам
        // держит уходящий кадр во время перехода.
        //
        // Для CROSSFADE старый кадр до конца перехода держит сам AnimatedContent
        // через ExitTransition.None (100% альфы), а новый плавно проявляется
        // через fadeIn. Сумма непрозрачности всё время 1 — чёрный фон не
        // проседает (ради чего раньше и вводили подложку), а по завершении
        // enter-анимации AnimatedContent удаляет старый слой. Пара
        // fadeIn + fadeOut здесь не используется: оба кадра полупрозрачны
        // одновременно, и между ними проступает фон.
        val transitionDuration = state.transitionSpeed.durationMs
        AnimatedContent(
            targetState = shown,
            transitionSpec = {
                when (state.transition) {
                    TransitionMode.NONE -> EnterTransition.None togetherWith ExitTransition.None
                    TransitionMode.CROSSFADE -> {
                        val spec = tween<Float>(transitionDuration)
                        fadeIn(spec) togetherWith ExitTransition.None
                    }
                    TransitionMode.SLIDE -> {
                        val spec = tween<IntOffset>(transitionDuration)
                        slideInHorizontally(spec) { it } togetherWith slideOutHorizontally(spec) { -it }
                    }
                    TransitionMode.ZOOM -> {
                        val spec = tween<Float>(transitionDuration)
                        scaleIn(initialScale = 0.7f, animationSpec = spec) togetherWith scaleOut(targetScale = 0.7f, animationSpec = spec)
                    }
                    TransitionMode.FLIP -> {
                        val spec = tween<IntOffset>(transitionDuration)
                        slideInVertically(spec) { -it } togetherWith slideOutVertically(spec) { it }
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
            label = "slideshow_transition"
        ) { uri ->
            // Заглушка обычно нужна только для самого первого кадра (предыдущего
            // ещё нет): показываем встроенную HEIC-миниатюру, чтобы не было
            // чёрного. Предыдущий кадр держит нижний слой под AnimatedContent,
            // поэтому подставлять его сюда больше не нужно.
            val placeholder: @Composable () -> Unit = {
                AsyncImage(
                    model = thumbRequest(uri),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
            SubcomposeAsyncImage(
                model = imageRequest(uri),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
                loading = { placeholder() },
                // Ошибка загрузки: та же мягкая заглушка вместо «битой» иконки.
                error = { placeholder() },
            )
        }

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(Modifier.fillMaxSize()) {
                // Счётчик
                Text(
                    text = stringResource(
                        R.string.slideshow_counter,
                        shownNumber,
                        state.total
                    ),
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(16.dp)
                )

                // Кнопка назад (экран)
                IconButton(
                    onClick = handleBack,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.slideshow_back), tint = Color.White)
                }

                // Управление внизу
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(color = Color.Black.copy(alpha = 0.5f)) {
                        Row {
                            IconButton(onClick = { viewModel.previous(); controlsInteraction++ }) {
                                Icon(Icons.Filled.SkipPrevious, contentDescription = stringResource(R.string.slideshow_previous), tint = Color.White)
                            }
                            IconButton(onClick = { viewModel.togglePlay(); controlsInteraction++ }) {
                                Icon(
                                    if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                    contentDescription = stringResource(
                                        if (state.playing) R.string.slideshow_pause else R.string.slideshow_play
                                    ),
                                    tint = Color.White
                                )
                            }
                            IconButton(onClick = { viewModel.next(); controlsInteraction++ }) {
                                Icon(Icons.Filled.SkipNext, contentDescription = stringResource(R.string.slideshow_next), tint = Color.White)
                            }
                            // В демо музыка заблокирована (замок, «Доступно в Pro»).
                            if (state.demoMode) {
                                IconButton(onClick = {}, enabled = false) {
                                    Icon(
                                        Icons.Filled.Lock,
                                        contentDescription = stringResource(R.string.music_pro_only),
                                        tint = Color.White.copy(alpha = 0.5f)
                                    )
                                }
                            } else if (state.music.hasMusic) {
                                // Кнопка музыки появляется только когда трек выбран.
                                // Один тап — mute/unmute без выхода из слайд-шоу.
                                IconButton(onClick = { viewModel.toggleMusic(); controlsInteraction++ }) {
                                    Icon(
                                        if (state.music.enabled) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                                        contentDescription = stringResource(
                                            if (state.music.enabled) R.string.slideshow_music_off else R.string.slideshow_music_on
                                        ),
                                        tint = Color.White
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    // Демо-показ закончился на последнем фото: без перехода на первое.
    if (state.demoFinished) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDemoFinished,
            title = { Text(stringResource(R.string.demo_finished_title)) },
            text = { Text(stringResource(R.string.demo_finished_message)) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissDemoFinished) {
                    Text(stringResource(R.string.action_ok))
                }
            },
            dismissButton = {
                TextButton(onClick = handleBack) {
                    Text(stringResource(R.string.demo_finished_leave))
                }
            }
        )
    }
}
