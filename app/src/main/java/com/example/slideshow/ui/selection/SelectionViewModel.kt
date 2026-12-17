package com.example.slideshow.ui.selection

import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.slideshow.data.ImageRepository
import com.example.slideshow.data.MusicRepository
import com.example.slideshow.data.SettingsRepository
import com.example.slideshow.license.DemoLimits
import com.example.slideshow.license.LicenseRepository
import com.example.slideshow.license.LicenseState
import com.example.slideshow.model.MusicConfig
import com.example.slideshow.model.MusicException
import com.example.slideshow.model.MusicFailure
import com.example.slideshow.model.SlideshowSession
import com.example.slideshow.model.StartButtonPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class PhotoPickSource { GALLERY, USB }

data class SelectionUiState(
    val images: List<Uri> = emptyList(),
    // Раздельные счётчики плиток: галерея и флэшка не делят один общий total.
    // Ноль означает «из этого источника ничего не выбрано» — плитка не
    // показывает число.
    val galleryCount: Int = 0,
    val usbCount: Int = 0,
    // True, пока происходит обход выбранной папки/флешки. Список в это время
    // наполняется порциями, а UI показывает индикатор загрузки.
    val loading: Boolean = false,
    // Какая именно плитка запустила чтение фото. Нужна, чтобы анимировать
    // контур только у выбранного источника, а не у всех трёх плиток сразу.
    val loadingSource: PhotoPickSource? = null,
    // True, если есть сохранённая сессия слайд-шоу с ТЕМ ЖЕ набором фото —
    // при запуске показать диалог «Продолжить с того места / Начать заново».
    val canResume: Boolean = false,
    val startButtonPosition: StartButtonPosition = StartButtonPosition.CENTER,
    // Третья плитка и второй вопрос диалога запуска читают одно и то же состояние.
    val music: MusicConfig = MusicConfig(),
    // Копирование трека/обход папки идут в IO — пока идёт, плитка показывает прогресс.
    val musicBusy: Boolean = false,
    // Причина отказа в терминах UI, а не сырой e.message (пути/детали провайдера).
    val musicError: MusicFailure? = null,
    // Ошибка добавления фото: отозванный грант/сбой провайдера не должен
    // оставлять вечный loading или ронять приложение.
    val addError: Boolean = false,
    // Напоминание об окончании триала (блок 58.2): показывается один раз на
    // 10-й день (stage=1) и один раз на 14-й (stage=2).
    val trialReminder: TrialReminder? = null,
    // Текущее состояние лицензии (блок 58.3): в демо действует лимит фото.
    val licenseState: LicenseState = LicenseState.Demo,
    // Демо включено с экрана «Проверьте дату»: показываем причину.
    val demoByClock: Boolean = false,
    // Пользователь пытался добавить фото сверх демо-лимита (показать диалог).
    val demoLimitReached: Boolean = false
) {
    val isDemo: Boolean get() = licenseState is LicenseState.Demo
    /** Сколько фото из списка доступно в демо (для счётчика «N из 10»). */
    val demoPhotoCount: Int get() = minOf(images.size, DemoLimits.PHOTO_LIMIT)
}

/** [daysLeft] — сколько дней (включая текущий) осталось до конца триала. */
data class TrialReminder(val stage: Int, val daysLeft: Int)

class SelectionViewModel(
    private val imageRepository: ImageRepository,
    private val settingsRepository: SettingsRepository,
    private val musicRepository: MusicRepository,
    private val licenseRepository: LicenseRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SelectionUiState(loading = true))
    val uiState: StateFlow<SelectionUiState> = _uiState.asStateFlow()

    // FE-H2: выделение — эфемерное UI-состояние, а не Bundle. Раньше Set<String>
    // из тысяч content-URI сохранялся в onSaveInstanceState и рисковал
    // TransactionTooLargeException при уходе в фон.
    private val _selected = MutableStateFlow<Set<String>>(emptySet())
    val selected: StateFlow<Set<String>> = _selected.asStateFlow()

    fun toggleSelected(key: String) {
        _selected.update { if (key in it) it - key else it + key }
    }

    fun removeFromSelection(key: String) {
        _selected.update { it - key }
    }

    fun clearSelection() {
        _selected.value = emptySet()
    }

    // L-16: после внешнего удаления/чистки в выделении не должно оставаться
    // ключей, которых нет в текущем списке, иначе счётчик «N/M» врёт.
    fun retainSelection(keys: Set<String>) {
        _selected.update { it intersect keys }
    }

    // Сериализуем все мутации репозитория, чтобы фоновые задачи (init/addImages)
    // не перетирали свежие изменения пользователя (гонка).
    private val mutationMutex = Mutex()

// Загруженный снимок сессии; свежесть (те же ли фото) пересчитываем при
    // каждом изменении списка.
    private var savedSession: SlideshowSession? = null

    init {
        // Подписка на изменения репозитория: любые добавления/удаления/чистки
        // обновляют экран автоматически.
        imageRepository.observeUris()
            .onEach { uris ->
                val distinct = uris.distinct()
                val usb = distinct.count { imageRepository.isFolderImage(it) }
                _uiState.update {
                    it.copy(
                        images = distinct,
                        galleryCount = distinct.size - usb,
                        usbCount = usb
                    )
                }
                // FE-M6: набор изменился — «Продолжить» должно соответствовать
                // текущему списку, а не тому, что был при входе на экран.
                refreshCanResume()
            }
            .launchIn(viewModelScope)

        settingsRepository.settings
            .onEach { settings ->
                _uiState.update { it.copy(startButtonPosition = settings.startButtonPosition) }
            }
            .launchIn(viewModelScope)

        settingsRepository.musicConfig
            .onEach { config -> _uiState.update { it.copy(music = config) } }
            .launchIn(viewModelScope)

        refreshResumeState()
        viewModelScope.launch { refreshTrialReminder() }
        licenseRepository.state
            .onEach { state -> _uiState.update { it.copy(licenseState = state) } }
            .launchIn(viewModelScope)
        licenseRepository.forcedDemoByClock
            .onEach { byClock -> _uiState.update { it.copy(demoByClock = byClock) } }
            .launchIn(viewModelScope)

        viewModelScope.launch {
            mutationMutex.withLock {
                // M-06: чтение prefs + persistedUriPermissions — binder/диск,
                // поэтому начальный список грузим в IO, а не в конструкторе
                // на главном потоке. loading=true скрывает «пустой» экран.
                try {
                    val valid = withContext(Dispatchers.IO) { imageRepository.retainReadableUris() }
                    _uiState.update {
                        val images = if (it.images.isEmpty()) valid else it.images
                        val usb = images.count { uri -> imageRepository.isFolderImage(uri) }
                        it.copy(
                            images = images,
                            galleryCount = images.size - usb,
                            usbCount = usb
                        )
                    }
                } catch (e: Exception) {
                    // Даже если валидация упала, не оставляем вечный спиннер:
                    // показываем пустой экран, как было до выноса в IO.
                    // SEC-A7: без stack trace/сообщения провайдера — в них могут
                    // быть URI и пути пользователя.
                    Log.w("Selection", "Не удалось загрузить список изображений: ${e.javaClass.simpleName}")
                } finally {
                    _uiState.update { it.copy(loading = false) }
                }
            }
            refreshCanResume()
        }
    }

    // Публично: перечитывает сохранённую сессию и пересчитывает canResume.
    // Вызывается при каждом возврате на экран выбора (ON_RESUME), чтобы диалог
    // «Продолжить/Заново» появлялся сразу после выхода из слайд-шоу.
    fun refreshResumeState() {
        viewModelScope.launch {
            savedSession = settingsRepository.loadSlideshowState()
            refreshCanResume()
            refreshTrialReminder()
        }
    }

    // Напоминания на 10-й и 14-й день триала (блок 58.2): по одному разу,
    // без пушей — диалог при запуске/возврате на экран выбора. stage хранится
    // в DataStore, чтобы не повторять напоминание после каждого сворачивания.
    private suspend fun refreshTrialReminder() {
        val state = licenseRepository.currentState()
        // Пересчёт TRIAL → DEMO применяется при возврате на экран выбора /
        // следующем запуске, а не таймером во время показа (блок 58.5).
        licenseRepository.refresh()
        _uiState.update { it.copy(licenseState = state) }
        if (state !is LicenseState.Trial) {
            _uiState.update { it.copy(trialReminder = null) }
            return
        }
        val leftMs = state.untilEpochMs - System.currentTimeMillis()
        if (leftMs <= 0L) {
            _uiState.update { it.copy(trialReminder = null) }
            return
        }
        val daysLeft = ((leftMs + DAY_MS - 1L) / DAY_MS).toInt().coerceAtLeast(0)
        val shownStage = withContext(Dispatchers.IO) { settingsRepository.getTrialReminderStage() }
        val stage = when {
            daysLeft <= 1 && shownStage < STAGE_LAST_DAY -> STAGE_LAST_DAY
            daysLeft <= 5 && shownStage < STAGE_TEN_DAY -> STAGE_TEN_DAY
            else -> 0
        }
        _uiState.update {
            it.copy(trialReminder = if (stage > 0) TrialReminder(stage, daysLeft) else null)
        }
    }

    fun dismissTrialReminder() {
        val reminder = _uiState.value.trialReminder ?: return
        _uiState.update { it.copy(trialReminder = null) }
        viewModelScope.launch(Dispatchers.IO) {
            settingsRepository.setTrialReminderStage(reminder.stage)
        }
    }

    private fun refreshCanResume() {
        val session = savedSession ?: return
        _uiState.update { state ->
            state.copy(canResume = session.sameImages(state.images))
        }
    }

    fun addImages(uris: List<Uri>, source: PhotoPickSource) {
        // Обход дерева (флешка) может быть долгим — выполняем в фоне, чтобы не
        // блокировать UI. Пока идёт обход, выставляем loading: репозиторий
        // стримит список порциями, и экран наполняется постепенно.
        viewModelScope.launch {
            mutationMutex.withLock {
                _uiState.update {
                    it.copy(loading = true, loadingSource = source, addError = false)
                }
                try {
                    val demo = licenseRepository.currentState() is LicenseState.Demo
                    var remaining = if (demo) {
                        (DemoLimits.PHOTO_LIMIT - _uiState.value.images.size).coerceAtLeast(0)
                    } else {
                        Int.MAX_VALUE
                    }
                    var limitReached = false
                    if (demo && remaining == 0) {
                        limitReached = true
                    } else {
                        withContext(Dispatchers.IO) {
                            uris.forEach { uri ->
                                if (demo && remaining <= 0) {
                                    limitReached = true
                                    return@forEach
                                }
                                val result = imageRepository.addSourceLimited(uri, remaining)
                                if (demo) {
                                    remaining -= result.added
                                    if (result.truncated) limitReached = true
                                }
                            }
                        }
                    }
                    if (limitReached) {
                        _uiState.update { it.copy(demoLimitReached = true) }
                    }
                } catch (e: Exception) {
                    // Грант могли отозвать между выбором и чтением, провайдер —
                    // вернуть ошибку. Показываем диалог, а не роняем процесс.
                    Log.w("Selection", "Не удалось добавить изображения: ${e.javaClass.simpleName}")
                    _uiState.update { it.copy(addError = true) }
                } finally {
                    _uiState.update { it.copy(loading = false, loadingSource = null) }
                }
            }
        }
    }

    fun clearAddError() {
        _uiState.update { it.copy(addError = false) }
    }

    fun clearDemoLimit() {
        _uiState.update { it.copy(demoLimitReached = false) }
    }

    fun removeImage(uri: Uri) {
        viewModelScope.launch {
            mutationMutex.withLock {
                withContext(Dispatchers.IO) { imageRepository.removeUri(uri) }
            }
        }
    }

    fun removeImages(uris: List<Uri>) {
        viewModelScope.launch {
            mutationMutex.withLock {
                withContext(Dispatchers.IO) { uris.forEach { imageRepository.removeUri(it) } }
            }
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            mutationMutex.withLock {
                withContext(Dispatchers.IO) { imageRepository.clear() }
            }
        }
    }

    // Музыка не имеет отношения к мьютексу фотографий: она меняет отдельный
    // DataStore-ключ и не может перетирать список изображений.
    // L-06: runCatching глотает CancellationException и ломает отмену корутины.
    private suspend fun <T> runMusic(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    fun setMusicFile(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(musicBusy = true, musicError = null) }
            runMusic { withContext(Dispatchers.IO) { musicRepository.setSingleTrack(uri) } }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(musicError = (e as? MusicException)?.failure ?: MusicFailure.UNKNOWN)
                    }
                }
            _uiState.update { it.copy(musicBusy = false) }
        }
    }

    fun setMusicFolder(treeUri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(musicBusy = true, musicError = null) }
            runMusic { withContext(Dispatchers.IO) { musicRepository.setFolder(treeUri) } }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(musicError = (e as? MusicException)?.failure ?: MusicFailure.UNKNOWN)
                    }
                }
            _uiState.update { it.copy(musicBusy = false) }
        }
    }

    fun clearMusic() {
        viewModelScope.launch {
            runMusic { withContext(Dispatchers.IO) { musicRepository.clear() } }
        }
    }

    // FE-M7: запись в DataStore не должна ронять процесс при IOException.
    private fun write(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Selection", "Не удалось сохранить настройку: ${e.javaClass.simpleName}")
            }
        }
    }

    fun setMusicEnabled(enabled: Boolean) {
        // В демо музыка недоступна; сохранённое пользователем состояние не трогаем
        // (переключатель заблокирован, блок 58.4).
        if (_uiState.value.isDemo) return
        write { settingsRepository.setMusicEnabled(enabled) }
    }

    fun setMusicShuffle(shuffle: Boolean) = write { musicRepository.setShuffle(shuffle) }

    fun clearMusicError() {
        _uiState.update { it.copy(musicError = null) }
    }

    private companion object {
        const val DAY_MS = 24L * 60L * 60L * 1000L

        // 10-й день 14-дневного триала: осталось 5 дней (включая текущий).
        const val STAGE_TEN_DAY = 1

        // 14-й день: осталось не больше суток.
        const val STAGE_LAST_DAY = 2
    }
}
