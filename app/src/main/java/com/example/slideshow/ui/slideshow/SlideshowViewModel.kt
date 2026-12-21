package com.example.slideshow.ui.slideshow

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.slideshow.audio.MusicController
import com.example.slideshow.data.ImageRepository
import com.example.slideshow.data.SettingsRepository
import com.example.slideshow.license.DemoLimits
import com.example.slideshow.license.LicenseRepository
import com.example.slideshow.license.LicenseState
import com.example.slideshow.model.MusicConfig
import com.example.slideshow.model.PlayOrder
import com.example.slideshow.model.TransitionMode
import com.example.slideshow.model.TransitionSpeed
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

data class SlideshowUiState(
    val images: List<Uri> = emptyList(),
    val order: List<Int> = listOf(),
    val position: Int = 0,
    val speedMs: Long = 5000L,
    val playOrder: PlayOrder = PlayOrder.SEQUENTIAL,
    val transition: TransitionMode = TransitionMode.CROSSFADE,
    val transitionSpeed: TransitionSpeed = TransitionSpeed.SLOW,
    val playing: Boolean = true,
    val music: MusicConfig = MusicConfig(),
    // Снимок демо-режима на сессию показа (блок 58.3/58.5): ограничивает показ
    // первыми 10 фото; во время показа не пересчитывается.
    val demoMode: Boolean = false,
    // Демо-показ дошёл до последнего фото и остановлен (без перехода на первое).
    val demoFinished: Boolean = false
) {
    val current: Uri? get() = images.getOrNull(order.getOrNull(position) ?: 0)
    val next: Uri?
        get() {
            if (total <= 0) return null
            // В демо после последнего кадра следующего нет: без круга.
            if (demoMode && position >= total - 1) return null
            val index = order.getOrNull((position + 1) % total) ?: return null
            return images.getOrNull(index)
        }
    val total: Int get() = images.size
}

// Инкремент с рамками безопасности: total 0 → остаёмся на месте.
private fun advanceTotal(total: Int, position: Int, delta: Int): Int {
    if (total <= 0) return 0
    return ((position + delta) % total + total) % total
}

// Аварийный потолок ожидания, пока UI подтвердит показ текущего кадра. В норме
// не срабатывает: таймер ждёт фактического показа, а не готовности «в уме».
private const val FRAME_SHOW_TIMEOUT_MS = 12_000L

class SlideshowViewModel(
    private val imageRepository: ImageRepository,
    private val settingsRepository: SettingsRepository,
    private val musicController: MusicController,
    private val licenseRepository: LicenseRepository
) : ViewModel() {

    // Сериализует доступ к playJob, чтобы исключить гонку между коллектором
    // настроек (restartTimer) и прямыми вызовами (next/previous/toggle).
    private val timerMutex = Mutex()
    private var playJob: Job? = null

    // Собственный scope для записи снимка сессии: срабатывает в onCleared,
    // когда viewModelScope уже сворачивается, и в onStop/onDispose.
    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Множество кадров, которые уже успели отрисоваться (Coil loaded). Таймер,
    // встречая кадр, которого в этом наборе нет, перепрыгивает к ближайшему
    // отрисованному кадру вместо того чтобы показывать «чёрный экран».
    // Потокобезопасный (ConcurrentHashMap.newKeySet): onFrameLoaded вызывается
    // и с main (onSuccess у SubcomposeAsyncImage), и с Dispatchers.IO (prefetch).
    private val readyUris = ConcurrentHashMap.newKeySet<Uri>()

    // Последний кадр, который UI подтвердил как показанный (`onFrameDisplayed`).
    // Таймер держится за него, чтобы не уйти вперёд ещё не отрисованного кадра:
    // иначе позиция «убегает», окно префетча гонится за ней, показ надолго
    // замирает и кадры перескакивают (наблюдалось на Redmi 8 при медленном декоде).
    private val displayedUri = AtomicReference<Uri?>(null)

    // Сколько неудачных попыток предзагрузки подряд уже было для кадра.
    private val retryAttempts = ConcurrentHashMap<Uri, Int>()

    // До какого момента времени (мс epoch) кадр НЕ трогаем предзагрузкой.
    // После серии сбоев (битый файл, отвалившаяся флешка) попытки разнесены
    // с растущим backoff, чтобы prefetch-цикл не долбил один и тот же uri
    // каждые 50 мс бесконечно и не блокировал дозаливку остального буфера.
    private val retryCooldownUntil = ConcurrentHashMap<Uri, Long>()

    // FE-M1: стартовый список читаем в IO после создания VM, а не синхронно в
    // конструкторе на main thread (SharedPreferences + binder + JSON до 5000 URI).
    private val _uiState = MutableStateFlow(SlideshowUiState())
    val uiState: StateFlow<SlideshowUiState> = _uiState.asStateFlow()

    // Режим показа определяется один раз в начале сессии (блок 58.5).
    // Музыкальные коллбэки из LaunchedEffect ждут этот результат, чтобы в демо
    // не записать выбор музыки в DataStore до окончания чтения DataStore.
    private val demoModeResolved = CompletableDeferred<Boolean>()

    init {
        // Новая сессия показа: MusicController снова принимает configure/play.
        // Без этого после stop() предыдущего показа поздняя эмиссия DataStore
        // пересоздавала плеер с нулевой позицией.
        musicController.beginSession()
        // Снимок режима нужен синхронно ещё до первого LaunchedEffect экрана
        // (setMusicEnabledForSession), иначе демо успело бы записать выбор музыки.
        _uiState.update { it.copy(demoMode = licenseRepository.state.value is LicenseState.Demo) }

        // FE-M1: начальный список грузим в IO. observeUris() ниже может прислать
        // его первым — тогда второй раз не перезаписываем уже показанный набор.
        viewModelScope.launch {
            // Снимок режима на старте показа: переход TRIAL → DEMO не должен
            // обрывать уже идущее слайд-шоу (блок 58.5). refresh() обновляет
            // общее состояние лицензии для остального UI.
            val demo = licenseRepository.currentState() is LicenseState.Demo
            licenseRepository.refresh()
            demoModeResolved.complete(demo)
            _uiState.update { it.copy(demoMode = demo) }
            syncMusic()
            val allUris = withContext(Dispatchers.IO) { imageRepository.getUris() }
            val uris = if (demo) allUris.take(DemoLimits.PHOTO_LIMIT) else allUris
            if (uris.isNotEmpty()) {
                _uiState.update { state ->
                    if (state.images.isEmpty()) {
                        state.copy(
                            images = uris,
                            order = buildOrder(uris, state.playOrder)
                        )
                    } else {
                        state
                    }
                }
                restartTimer()
            }
        }

        // Актуальный список картинок: если картинки добавили/удалили, пока слайдшоу
        // открыто — подхватываем без пересоздания VM (фикс расимметрии кэша).
        imageRepository.observeUris()
            .onEach { allUris ->
                // В демо показываем только первые 10 фото; сам список в
                // хранилище не трогаем (ранее выбранные фото сохранены).
                val uris = if (_uiState.value.demoMode) {
                    allUris.take(DemoLimits.PHOTO_LIMIT)
                } else {
                    allUris
                }
                _uiState.update { state ->
                    // Список не менялся (типично для replay-эмиссии при входе на экран) —
                    // порядок и позицию не пересоздаём, чтобы shuffle не перетасовывался
                    // повторно прямо на старте слайд-шоу.
                    if (state.images == uris) return@update state
                    val wasShuffling = state.playOrder == PlayOrder.SHUFFLE
                    // Порядок пересчитываем по НОВОМУ списку (добавление/удаление),
                    // чтобы индексы не «уезжали» в shuffle-перестановке.
                    val newOrder = if (wasShuffling) buildOrder(uris, state.playOrder) else defaultOrder(uris)
                    // Сохраняем именно текущую картинку, а не позицию: при удалении
                    // или перетасовке индексы в новом order смещаются, и простой
                    // coerceAtMost перепрыгнул бы на соседнее фото.
                    val currentUri = state.current
                    val indexInNewOrder = currentUri?.let { uri ->
                        newOrder.indexOfFirst { uris.getOrNull(it) == uri }
                    }
                    val position = indexInNewOrder?.takeIf { it >= 0 }
                        ?: state.position.coerceIn(0, (uris.size - 1).coerceAtLeast(0))
                    state.copy(
                        images = uris,
                        order = newOrder,
                        position = position
                    )
                }
                // L-03: удалённые URI больше не должны занимать readyUris и
                // карты retry/backoff. retainAll, а не clear(): у оставшихся
                // битых кадров backoff обязан сохраниться, иначе prefetch снова
                // начнёт долбить их каждые 50 мс (регресс 17.1).
                val currentUris = uris.toSet()
                readyUris.retainAll(currentUris)
                retryAttempts.keys.retainAll(currentUris)
                retryCooldownUntil.keys.retainAll(currentUris)
                restartTimer()
            }
            .launchIn(viewModelScope)

        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _uiState.update { state ->
                    val needsShuffle = settings.playOrder != state.playOrder
                    val nextOrder = if (needsShuffle) buildOrder(state.images, settings.playOrder) else state.order
                    // При смене порядка показа (в т.ч. по гонке с resumeFromLastSession)
                    // сохраняем текущий кадр: позиция пересчитывается по currentUri
                    // в НОВОМ порядке, а не остаётся слепым индексом.
                    val currentUri = state.current
                    val posInNewOrder = if (needsShuffle) {
                        currentUri?.let { uri ->
                            nextOrder.indexOfFirst { state.images.getOrNull(it) == uri }
                        }
                    } else null
                    state.copy(
                        speedMs = settings.speedMs,
                        playOrder = settings.playOrder,
                        transition = settings.transition,
                        transitionSpeed = settings.transitionSpeed,
                        order = nextOrder,
                        position = posInNewOrder?.takeIf { it >= 0 } ?: state.position
                    )
                }
                restartTimer()
            }
        }

        // Музыка подчинена состоянию показа: конфиг из DataStore применяем к плееру,
        // но само желание играть определяется флагом playing (see setPlaying).
        settingsRepository.musicConfig
            .onEach { config ->
                musicController.configure(config)
                _uiState.update { it.copy(music = config) }
                syncMusic()
            }
            .launchIn(viewModelScope)

        syncTimer()
    }

    fun togglePlay() {
        val state = _uiState.value
        // После завершения демо кнопка play запускает показ заново с первого
        // кадра — это ручное действие пользователя, а не автоматический круг.
        if (state.demoMode && state.demoFinished) {
            _uiState.update { it.copy(position = 0, demoFinished = false) }
            setPlaying(true)
            return
        }
        setPlaying(!state.playing)
    }

    // Единая точка смены флага воспроизведения: состояние и таймер меняются
    // атомарно под мьютексом (без окна «старый job жив, новый уже создан»).
    private fun setPlaying(playing: Boolean) {
        _uiState.update { it.copy(playing = playing) }
        syncMusic()
        syncTimer()
    }

    // Единственное место, где решается «играть или нет»: музыка звучит только
    // когда идёт показ (playing) и пользователь не выключил её в этом сеансе.
    private fun syncMusic() {
        val state = _uiState.value
        if (!state.demoMode && state.playing && state.music.enabled) {
            musicController.play()
        } else {
            musicController.pause()
        }
    }

    // Второй вопрос диалога запуска: пользователь явно решает, играть ли музыка
    // в этом показе. Значение сразу уходит в плеер и сохраняется в DataStore.
    fun setMusicEnabledForSession(enabled: Boolean) {
        viewModelScope.launch {
            // В демо музыка заблокирована и выбор не сохраняется в DataStore:
            // состояние, выставленное в Pro/триале, должно пережить демо-режим.
            if (demoModeResolved.await()) {
                musicController.setEnabled(false)
                _uiState.update { it.copy(music = it.music.copy(enabled = false)) }
                syncMusic()
                return@launch
            }
            musicController.setEnabled(enabled)
            _uiState.update { it.copy(music = it.music.copy(enabled = enabled)) }
            syncMusic()
            settingsRepository.setMusicEnabled(enabled)
        }
    }

    // Кнопка динамика в контролах слайд-шоу — быстрый mute/unmute без выхода.
    fun toggleMusic() {
        if (_uiState.value.demoMode) return
        setMusicEnabledForSession(!_uiState.value.music.enabled)
    }

    // Выход из слайд-шоу: звук обязан stopped, даже если экран закрыли свайпом/назад.
    fun onExit() {
        musicController.stop()
        persistSession()
    }

    // Старт музыки для нового показа: «Продолжить музыку» встаёт на позицию,
    // сохранённую при прошлом выходе, «Музыка с начала» — на первый трек.
    fun startMusicSession(continueMusic: Boolean) {
        viewModelScope.launch {
            if (demoModeResolved.await()) {
                musicController.stop()
                return@launch
            }
            val saved = if (continueMusic) {
                settingsRepository.loadMusicPosition()?.let { (index, positionMs) ->
                    MusicController.MusicPosition(index, positionMs)
                }
            } else {
                null
            }
            if (saved != null) musicController.resumeFrom(saved)
            else musicController.restartFromBeginning()
            syncMusic()
        }
    }

    // SEC-14: при сворачивании приложения показ встаёт на паузу, а не листает
    // фото в фоне (иначе экран/батарея/трафик тратятся на невидимый показ).
    // Запоминаем, шло ли воспроизведение, чтобы восстановить его при возврате.
    private var resumeOnStart = false

    fun onStop() {
        resumeOnStart = _uiState.value.playing
        if (resumeOnStart) setPlaying(false)
        persistSession()
    }

    // Возврат в приложение: продолжаем только если до сворачивания показ шёл.
    // Ручную паузу не снимаем.
    fun onStart() {
        if (resumeOnStart) {
            resumeOnStart = false
            setPlaying(true)
        }
    }

    // Вызывается из UI, когда кадр успешно отрисовался (Coil loaded) или был
    // предзагружен в кэш. Такие кадры таймер показывает, а не пропускает.
    fun onFrameLoaded(uri: Uri) {
        readyUris.add(uri)
        // Кадр снова доступен — сбрасываем счётчики былых сбоев предзагрузки.
        retryAttempts.remove(uri)
        retryCooldownUntil.remove(uri)
    }

    // UI сообщает, что кадр реально отрисован на экране. Таймер использует это,
    // чтобы не двигать позицию, пока текущий кадр ещё не показан.
    fun onFrameDisplayed(uri: Uri) {
        displayedUri.set(uri)
    }

    // Кадр больше не считается «готовым»: вызывается из prefetch-цикла, когда
    // обнаруживает, что битмап кадра вытеснен из memory cache Coil (LRU). Без
    // этого readyUris «застревал» на true и таймер перескакивал реально пустые
    // в памяти кадры (фото «мелькали» через несколько минут прокрутки).
    fun onFrameEvicted(uri: Uri) {
        readyUris.remove(uri)
    }

    // Проверка готовности кадра для фонового слота предзагрузки
    // (загружено и помечено готовым — можно не загружать повторно).
    fun isUriReady(uri: Uri): Boolean = uri in readyUris

    // Кадр можно пробовать предзагрузить, если он ещё не готов и у него не
    // истёк период «не трогать» после серии неудачных попыток.
    fun shouldPreload(uri: Uri): Boolean {
        if (uri in readyUris) return false
        val until = retryCooldownUntil[uri] ?: return true
        return System.currentTimeMillis() >= until
    }

    // Очередная неудача предзагрузки кадра: откладываем следующую попытку
    // с растущим backoff (10с, 20с, … максимум 60с), чтобы битый либо временно
    // недоступный uri не зацикливал prefetch (execute→null каждые 50 мс) и не
    // блокировал предзагрузку следующих кадров буфера.
    fun markFrameUnavailable(uri: Uri) {
        val n = (retryAttempts[uri] ?: 0) + 1
        retryAttempts[uri] = n
        retryCooldownUntil[uri] = System.currentTimeMillis() + (n * 10_000L).coerceAtMost(60_000L)
    }

    fun next() {
        val snapshot = _uiState.value
        // В демо последний кадр — конец показа: останавливаемся, без круга.
        if (snapshot.demoMode && snapshot.total > 0 &&
            snapshot.position >= snapshot.total - 1
        ) {
            _uiState.update { it.copy(playing = false, demoFinished = true) }
            restartTimer()
            return
        }
        _uiState.update { state ->
            if (state.total <= 0) return@update state
            // Ручной переход вперёд: сразу встаём на ближайший ОТРИСОВАННЫЙ кадр,
            // чтобы таймер не успел увести позицию обратно (гонка с prerender).
            val target = advanceTotal(state.total, state.position, +1)
            val jump = nextReadyPosition(state.images, state.order, target, state.total)
            state.copy(position = jump ?: state.position, demoFinished = false)
        }
        restartTimer()
    }

    fun previous() {
        val snapshot = _uiState.value
        // В демо нет перехода с первого кадра на последний.
        if (snapshot.demoMode && snapshot.total > 0 && snapshot.position <= 0) return
        _uiState.update { state ->
            if (state.total <= 0) return@update state
            // Ручной переход назад: симметрично next — перескакиваем неготовые кадры
            // НАЗАД к ближайшему отрисованному. Раньше прыжок искался только вперёд,
            // из-за чего «prev» на неготовый кадр откатывался обратно и казался мёртвым.
            val target = advanceTotal(state.total, state.position, -1)
            val jump = previousReadyPosition(state.images, state.order, target, state.total)
            state.copy(position = jump ?: state.position, demoFinished = false)
        }
        restartTimer()
    }

    fun dismissDemoFinished() {
        _uiState.update { it.copy(demoFinished = false) }
    }

    private fun restartTimer() {
        viewModelScope.launch { timerMutex.withLock { syncTimerLocked() } }
    }

    // «Продолжить с того места»: восстанавливает позицию из сохранённой сессии.
    // Вызывается один раз при входе на экран слайд-шоу, когда юзер выбрал
    // в диалоге «Продолжить». Если сессии нет (удалена, набор фото поменялся) —
    // просто стартуем с начала.
    fun resumeFromLastSession() {
        viewModelScope.launch {
            val session = settingsRepository.loadSlideshowState() ?: return@launch
            _uiState.update { state ->
                if (state.images.isEmpty()) return@update state
                val pos = positionOfFrame(
                    images = state.images,
                    order = state.order,
                    targetUri = session.currentUri,
                    fallback = session.position
                )
                state.copy(position = pos)
            }
            restartTimer()
        }
    }

    // Ищет позицию конкретного кадра В ПОРЯДКЕ ПОКАЗА (order), а не по индексу
    // в списке images: при SHUFFLE порядок не совпадает со списком, и простое
    // indexOfFirst вернуло бы «середину, но не тот кадр». Если кадр не найден
    // или URI пуст — откатываемся к сохранённой позиции.
    private fun positionOfFrame(
        images: List<Uri>,
        order: List<Int>,
        targetUri: String?,
        fallback: Int
    ): Int {
        val total = images.size
        if (total <= 0) return 0
        if (!targetUri.isNullOrEmpty()) {
            val found = order.indexOfFirst { pos -> images.getOrNull(pos)?.toString() == targetUri }
            if (found >= 0) return found
        }
        return fallback.coerceIn(0, total - 1)
    }

    // Фиксирует снимок текущего состояния слайд-шоу в хранилище. Нужно для
    // диалога «Продолжить/Заново» при повторном запуске. Вызов идемпотентен:
    // onStop, onDispose экрана и onCleared пишут одно и то же.
    fun persistSession() {
        val state = _uiState.value
        if (state.images.isEmpty()) return
        // Позицию плеера читаем на вызывающем (main) потоке: ExoPlayer нельзя
        // дёргать из Dispatchers.IO. Дальше в фоне только запись в DataStore.
        val musicPosition = musicController.capturePosition()
        persistScope.launch {
            // onCleared вызывает persistSession() и сразу cancel(): без
            // NonCancellable последняя запись позиции не успевала выполниться,
            // и «Продолжить» откатывался к предыдущему кадру.
            withContext(NonCancellable) {
                settingsRepository.saveSlideshowState(
                    uris = state.images.map { it.toString() },
                    position = state.position,
                    currentUri = state.current?.toString(),
                    total = state.total
                )
                if (musicPosition != null) {
                    settingsRepository.saveMusicPosition(
                        musicPosition.index,
                        musicPosition.positionMs
                    )
                } else {
                    settingsRepository.clearMusicPosition()
                }
            }
        }
    }

    override fun onCleared() {
        musicController.stop()
        persistSession()
        // bugfix: cancel() сразу после launch() убивал корутину ДО входа в
        // NonCancellable, если она ещё не успела стартовать на Dispatchers.IO.
        // Тогда последняя позиция не сохранялась. Даём записи завершиться;
        // scope без задач после onCleared не потребляет ресурсы.
        super.onCleared()
    }

    private fun syncTimer() {
        viewModelScope.launch { timerMutex.withLock { syncTimerLocked() } }
    }

    // Единственная точка приведения таймера в соответствие текущему состоянию.
    // Вызывается только под timerMutex, поэтому каждая мутация (пауза/старт/сброс)
    // — атомарна: сначала гасим старый job, затем, если нужно, создаём новый.
    private fun syncTimerLocked() {
        stopTimerLocked()
        if (!_uiState.value.playing || _uiState.value.images.isEmpty()) return
        playJob = viewModelScope.launch {
            // Скорость читаем из актуального состояния каждый тик: settings-коллектор
            // может поменять speedMs между кадрами без пересоздания джоба.
            while (isActive) {
                val speedMs = _uiState.value.speedMs.coerceAtLeast(250)
                val snapshot = _uiState.value
                val total = snapshot.total
                if (total <= 0) break

                // 1) Ждём, пока UI реально покажет ТЕКУЩИЙ кадр. Пока он не
                // отрисован — позицию вперёд НЕ двигаем: иначе она «убегает»,
                // окно префетча гонится за ней, показ надолго замирает и потом
                // перескакивает через много кадров (Redmi 8, медленный декод HEIC).
                // Потолок — аварийный, чтобы зависший UI не остановил показ навсегда.
                val currentUri = snapshot.current
                if (currentUri != null) {
                    val shownDeadline = System.currentTimeMillis() + FRAME_SHOW_TIMEOUT_MS
                    while (isActive && displayedUri.get() != currentUri &&
                        System.currentTimeMillis() < shownDeadline) {
                        delay(30)
                    }
                }

                // 2) Держим кадр положенное «Время показа».
                delay(speedMs)

                // 3) В демо последний кадр завершает показ. В Pro — прежний
                // переход +1 по кругу.
                val latest = _uiState.value
                if (latest.demoMode && latest.total > 0 &&
                    latest.position >= latest.total - 1
                ) {
                    _uiState.update { it.copy(playing = false, demoFinished = true) }
                    break
                }
                _uiState.update { state ->
                    if (state.total <= 0) return@update state
                    state.copy(position = (state.position + 1) % state.total)
                }
            }
        }
    }

    // Позиция ближайшего ОТРИСОВАННОГО кадра в порядке показа, начиная с from
    // (по кругу). null, если готового кадра среди total вообще нет.
    private fun nextReadyPosition(images: List<Uri>, order: List<Int>, from: Int, total: Int): Int? {
        if (total <= 0) return null
        for (step in 0 until total) {
            val pos = (from + step) % total
            val idx = order.getOrNull(pos) ?: continue
            val uri = images.getOrNull(idx) ?: continue
            if (readyUris.contains(uri)) return pos
        }
        return null
    }

    // То же, но поиск идёт НАЗАД по кругу (для ручного previous): пользователь,
    // листая назад, попадает на ближайший отрисованный кадр, не «застревая»
    // на ещё не прогруженных (иначе кнопка prev выглядит неработающей).
    private fun previousReadyPosition(images: List<Uri>, order: List<Int>, from: Int, total: Int): Int? {
        if (total <= 0) return null
        for (step in 0 until total) {
            val pos = ((from - step) % total + total) % total
            val idx = order.getOrNull(pos) ?: continue
            val uri = images.getOrNull(idx) ?: continue
            if (readyUris.contains(uri)) return pos
        }
        return null
    }

    private fun stopTimerLocked() {
        playJob?.cancel()
        playJob = null
    }

    private fun defaultOrder(images: List<Uri>): List<Int> = images.indices.toList()

    private fun buildOrder(images: List<Uri>, order: PlayOrder): List<Int> {
        val base = images.indices.toList()
        return if (order == PlayOrder.SHUFFLE) base.shuffled() else base
    }
}
