package com.example.slideshow.ui.selection

import android.net.Uri
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.slideshow.R
import com.example.slideshow.model.MusicConfig
import com.example.slideshow.model.MusicFailure
import com.example.slideshow.model.MusicSourceKind
import com.example.slideshow.model.StartButtonPosition
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import androidx.core.graphics.drawable.toBitmap
import com.example.slideshow.SlideShowApplication
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3WindowSizeClassApi::class
)
@Composable
fun SelectionScreen(
    viewModel: SelectionViewModel,
    onStartSlideshow: (resume: Boolean, music: Boolean, continueMusic: Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPro: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity
    // Не падаем, если Activity недоступна в composition — в этом случае деградируем
    // к телефонной раскладке (calculateWindowSizeClass требует Activity).
    val windowSizeClass = activity?.let { calculateWindowSizeClass(it) }
    val isWide = windowSizeClass?.widthSizeClass == WindowWidthSizeClass.Expanded

    // Размеры ячеек и превью вычисляем один раз здесь — понадобятся
    // и в основной сетке, и в bottom sheet «Просмотреть выбранное».
    val density = LocalDensity.current
    val cellSize = if (isWide) 180.dp else 110.dp
    val previewSizePx = with(density) { cellSize.toPx() }
        .roundToInt()
        .coerceAtLeast(256)

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris ->
        viewModel.addImages(uris, PhotoPickSource.GALLERY)
    }

    val usbPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            // Persistable-грант и фильтрацию картинок берёт на себя ImageRepository
            // (addSource → makePersistent), здесь дублировать не нужно.
            viewModel.addImages(listOf(treeUri), PhotoPickSource.USB)
        }
    }

    // Третья плитка: SAF-выбор одного аудиофайла. Копирование и валидацию
    // формата делает MusicRepository, Compose здесь только запускает выбор.
    val musicPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) viewModel.setMusicFile(uri) }

    // Второй вариант источника: папка с музыкой (плейлист).
    val musicFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri -> if (treeUri != null) viewModel.setMusicFolder(treeUri) }

    // FE-H2: выделение живёт в ViewModel. Bundle больше не хранит тысячи URI,
    // поэтому поворот переживаем, а process death теряет только временное выделение.
    val selectedUris by viewModel.selected.collectAsStateWithLifecycle()

    // Диалог «Продолжить с того места / Начать заново» при повторном запуске
    // слайд-шоу с тем же набором фотографий.
    var showResumeDialog by rememberSaveable { mutableStateOf(false) }
    // Второй вопрос диалога: решение про музыку для конкретного запуска.
    var dialogMusicEnabled by rememberSaveable { mutableStateOf(true) }
    // Решение «Продолжить музыку» (true) или «Музыка с начала» (false).
    var dialogContinueMusic by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(showResumeDialog) {
        if (showResumeDialog) {
            // В демо музыка недоступна — в диалоге продолжения она выключена.
            dialogMusicEnabled = if (uiState.isDemo) false else uiState.music.enabled
            dialogContinueMusic = true
        }
    }

    // Bottom sheet «Просмотреть выбранное» — сетка выделенных фото, где можно
    // быстро снять выделение или удалить отдельные кадры.
    var showSelectedSheet by rememberSaveable { mutableStateOf(false) }

    // Тап по плитке музыки открывает выбор источника: один трек или папка.
    var showMusicSheet by rememberSaveable { mutableStateOf(false) }


    // При каждом возврате на этот экран (в т.ч. после выхода из слайд-шоу)
    // перечитываем сохранённую сессию — иначе canResume остаётся устаревшим
    // и диалог «Продолжить/Заново» не появляется.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshResumeState() }

    // FE-M11: O(n + m) вместо O(n·m) на main thread при большом выделении.
    val deleteSelected: () -> Unit = {
        val byKey = uiState.images.associateBy { it.toString() }
        selectedUris.mapNotNull(byKey::get).let { viewModel.removeImages(it) }
        viewModel.clearSelection()
    }

    // FE-M11: «Удалить всё» — деструктивное действие, спрашиваем подтверждение.
    var confirmDeleteAll by rememberSaveable { mutableStateOf(false) }

    val gridState = rememberLazyGridState()

    // Системная кнопка «назад» на главном экране должна закрывать приложение.
    // Без этого NavHost перехватывает Back и Activity остаётся на белом экране.
    // L-03: если Activity недоступна, не регистрируем обработчик — пусть Back
    // обрабатывает NavHost, а не проглатывается вхолостую.
    if (activity != null) {
        BackHandler { activity.finish() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.selection_title)) },
                actions = {
                    // Вход на экран Pro (блок 59.1): статус лицензии, цена, покупка.
                    IconButton(onClick = onOpenPro) {
                        Icon(
                            Icons.Filled.WorkspacePremium,
                            contentDescription = stringResource(R.string.selection_pro)
                        )
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = stringResource(R.string.selection_settings))
                    }
                }
            )
        },
        ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Единый скролл: верхняя панель — первый полноширинный item сетки.
            // В ландшафте она больше не перекрывает фото и уезжает вверх при скролле.
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(cellSize),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp, top = 12.dp, bottom = 88.dp
                ),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 0.dp)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                PickerRow(
                                    photoPicker = photoPicker,
                                    usbPicker = usbPicker,
                                    galleryCount = uiState.galleryCount,
                                    usbCount = uiState.usbCount,
                                    galleryLoading = uiState.loadingSource == PhotoPickSource.GALLERY,
                                    usbLoading = uiState.loadingSource == PhotoPickSource.USB,
                                    photoFailed = uiState.addError,
                                    musicConfig = uiState.music,
                                    musicBusy = uiState.musicBusy,
                                    musicFailed = uiState.musicError != null,
                                    musicLocked = uiState.isDemo,
                                    onPickMusic = { showMusicSheet = true }
                                )
                                // Демо-режим (блок 58.3): счётчик «N из 10», чтобы
                                // лимит не был сюрпризом при добавлении фото.
                                if (uiState.isDemo) {
                                    Text(
                                        text = stringResource(
                                            R.string.demo_photo_counter,
                                            uiState.demoPhotoCount
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (uiState.demoByClock) {
                                        Text(
                                            text = stringResource(R.string.demo_clock_reason),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                                if (uiState.images.isNotEmpty()) {
                                    ManagePanel(
                                        selectedCount = selectedUris.size,
                                        totalCount = uiState.images.size,
                                        deleteSelected = deleteSelected,
                                        clearSelection = { viewModel.clearSelection() },
                                        deleteAll = { confirmDeleteAll = true },
                                        onViewSelected = { showSelectedSheet = true }
                                    )
                                }
                            }
                        }
                        if (uiState.loading) {
                            LoadingIndicator(count = uiState.images.size)
                        }
                    }
                }
                if (uiState.images.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(
                            stringResource(R.string.selection_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 48.dp),
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    items(uiState.images, key = { it.toString() }) { uri ->
                        val selected = uri.toString() in selectedUris
                        GridImage(
                            uri = uri,
                            previewSizePx = previewSizePx,
                            selected = selected,
                            onTap = { viewModel.toggleSelected(uri.toString()) },
                            onRemove = {
                                viewModel.removeImage(uri)
                                viewModel.removeFromSelection(uri.toString())
                            }
                        )
                    }
                }
            }

            // Кнопка «Запустить» — компактная пилюля, позиция настраивается.
            // L-10: LEFT/RIGHT — физические стороны; в RTL Start/End меняются
            // местами, поэтому маппим явно, иначе «слева» уезжает вправо.
            val layoutDirection = LocalLayoutDirection.current
            val isRtl = layoutDirection == LayoutDirection.Rtl
            val startAlignment = when (uiState.startButtonPosition) {
                StartButtonPosition.LEFT ->
                    if (isRtl) Alignment.BottomEnd else Alignment.BottomStart
                StartButtonPosition.CENTER -> Alignment.BottomCenter
                StartButtonPosition.RIGHT ->
                    if (isRtl) Alignment.BottomStart else Alignment.BottomEnd
            }
            Button(
                onClick = {
                    if (uiState.canResume) showResumeDialog = true
                    else onStartSlideshow(false, if (uiState.isDemo) false else uiState.music.enabled, false)
                },
                enabled = uiState.images.isNotEmpty(),
                modifier = Modifier
                    .align(startAlignment)
                    .padding(horizontal = 16.dp, vertical = 16.dp)
                    .height(56.dp)
                    .then(
                        if (uiState.images.isNotEmpty()) {
                            Modifier.shadow(
                                elevation = 12.dp,
                                spotColor = MaterialTheme.colorScheme.primary,
                                ambientColor = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(28.dp),
                                clip = false
                            )
                        } else Modifier
                    ),
                shape = RoundedCornerShape(28.dp),
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 0.dp)
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.selection_start_slideshow),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }

    // Диалог при повторном запуске слайд-шоу с теми же фотографиями:
    // «Продолжить с того места» или «Начать заново».
    if (showResumeDialog) {
        AlertDialog(
            onDismissRequest = { showResumeDialog = false },
            title = { Text(stringResource(R.string.resume_title)) },
            text = {
                // В горизонтали диалог низкий: контент прокручивается, а
                // строку «Фоновая музыка: …» убрали — состояние музыки и так
                // видно по переключателю, а место нужно под сами переключатели.
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    // Вопрос 1 — про продолжение показа (как и раньше).
                    Text(stringResource(R.string.resume_message))
                    // Вопрос 2 — про музыку. Показываем только если трек выбран
                    // и музыка доступна (в демо она заблокирована), иначе не
                    // дёргаем пользователя лишним переключателем.
                    if (uiState.music.hasMusic && !uiState.isDemo) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(
                                checked = dialogMusicEnabled,
                                onCheckedChange = { dialogMusicEnabled = it }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                stringResource(
                                    if (dialogMusicEnabled) R.string.resume_music_on else R.string.resume_music_off
                                ),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        // Вопрос 3 — с какого места играть музыку. Показываем
                        // только когда музыка реально включена в этом показе.
                        if (dialogMusicEnabled) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Switch(
                                    checked = dialogContinueMusic,
                                    onCheckedChange = { dialogContinueMusic = it }
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    stringResource(
                                        if (dialogContinueMusic) R.string.resume_music_continue
                                        else R.string.resume_music_from_start
                                    ),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showResumeDialog = false
                    onStartSlideshow(true, dialogMusicEnabled, dialogContinueMusic)
                }) { Text(stringResource(R.string.resume_continue)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showResumeDialog = false
                    // Показ заново — музыка тоже с начала, независимо от переключателя.
                    onStartSlideshow(false, dialogMusicEnabled, false)
                }) { Text(stringResource(R.string.resume_restart)) }
            }
        )
    }

    // Выбор источника музыки: один трек или папка с плейлистом. Оба пути
    // складываются в одну модель MusicConfig, поэтому плееру всё равно, что выбрали.
    if (showMusicSheet) {
        ModalBottomSheet(onDismissRequest = { showMusicSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    stringResource(R.string.music_pick_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    stringResource(R.string.music_pick_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // Переключатель фоновой музыки (блок 58.4): в демо он виден,
                // но заблокирован с замком и подписью «Доступно в Pro»; само
                // сохранённое состояние (music_enabled) не затирается.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = if (uiState.isDemo) Icons.Filled.Lock else Icons.Filled.MusicNote,
                        contentDescription = null,
                        tint = if (uiState.isDemo) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.music_enabled_title),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (uiState.isDemo) {
                            Text(
                                stringResource(R.string.music_pro_only),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = uiState.music.enabled,
                        onCheckedChange = { viewModel.setMusicEnabled(it) },
                        enabled = !uiState.isDemo
                    )
                }
                MusicOptionRow(
                    icon = { Icon(Icons.Filled.MusicNote, contentDescription = null) },
                    title = stringResource(R.string.music_pick_track),
                    subtitle = stringResource(
                        if (uiState.isDemo) R.string.music_pro_only else R.string.music_pick_track_hint
                    ),
                    enabled = !uiState.isDemo
                ) {
                    showMusicSheet = false
                    musicPicker.launch(arrayOf("audio/*"))
                }
                MusicOptionRow(
                    icon = { Icon(Icons.Filled.LibraryMusic, contentDescription = null) },
                    title = stringResource(R.string.music_pick_folder),
                    subtitle = stringResource(
                        if (uiState.isDemo) R.string.music_pro_only else R.string.music_pick_folder_hint
                    ),
                    enabled = !uiState.isDemo
                ) {
                    showMusicSheet = false
                    musicFolderPicker.launch(null)
                }
                // Перемешивание имеет смысл только для плейлиста из папки.
                if (uiState.music.kind == MusicSourceKind.FOLDER && uiState.music.hasMusic) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            stringResource(R.string.music_shuffle),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = uiState.music.shuffle,
                            onCheckedChange = { viewModel.setMusicShuffle(it) }
                        )
                    }
                }
                // Основной путь убрать выбор: не нужно целиться в крестик на
                // узкой плитке.
                if (uiState.music.hasMusic && !uiState.musicBusy) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    MusicOptionRow(
                        icon = { Icon(Icons.Filled.Close, contentDescription = null) },
                        title = stringResource(R.string.selection_music_clear),
                        subtitle = stringResource(R.string.music_pick_clear_hint)
                    ) {
                        showMusicSheet = false
                        viewModel.clearMusic()
                    }
                }
            }
        }
    }

    // Напоминание об окончании триала (блок 58.2): один раз на 10-й день и
    // один раз на 14-й (последний) день, без пушей — при запуске/возврате.
    uiState.trialReminder?.let { reminder ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissTrialReminder() },
            title = { Text(stringResource(R.string.trial_reminder_title)) },
            text = {
                Text(
                    if (reminder.stage >= 2) {
                        stringResource(R.string.trial_reminder_last_day)
                    } else {
                        pluralStringResource(
                            R.plurals.trial_reminder_days,
                            reminder.daysLeft,
                            reminder.daysLeft
                        )
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissTrialReminder() }) {
                    Text(stringResource(R.string.action_ok))
                }
            }
        )
    }

    // Ошибка выбора музыки: неподдерживаемый формат, пустая папка, нет места.
    // Показываем локализованную причину, а не сырой e.message с путями.
    uiState.musicError?.let { failure ->
        val messageRes = when (failure) {
            MusicFailure.UNSUPPORTED -> R.string.music_error_unsupported
            MusicFailure.TOO_LARGE -> R.string.music_error_too_large
            MusicFailure.NO_SPACE -> R.string.music_error_no_space
            MusicFailure.EMPTY_FOLDER -> R.string.music_error_empty_folder
            MusicFailure.UNREADABLE -> R.string.music_error_unreadable
            MusicFailure.UNKNOWN -> R.string.music_error_unknown
        }
        AlertDialog(
            onDismissRequest = { viewModel.clearMusicError() },
            title = { Text(stringResource(R.string.music_error_title)) },
            text = { Text(stringResource(messageRes)) },
            confirmButton = {
                TextButton(onClick = { viewModel.clearMusicError() }) {
                    Text(stringResource(R.string.action_ok))
                }
            }
        )
    }

    // Демо-лимит (блок 58.3): явный текст при отказе добавить фото сверх 10,
    // а не молчаливое игнорирование.
    if (uiState.demoLimitReached) {
        AlertDialog(
            onDismissRequest = { viewModel.clearDemoLimit() },
            title = { Text(stringResource(R.string.demo_limit_title)) },
            text = { Text(stringResource(R.string.demo_limit_message)) },
            confirmButton = {
                TextButton(onClick = { viewModel.clearDemoLimit() }) {
                    Text(stringResource(R.string.action_ok))
                }
            }
        )
    }

    // Ошибка добавления фото: отозванный грант или сбой провайдера.
    if (uiState.addError) {
        AlertDialog(
            onDismissRequest = { viewModel.clearAddError() },
            title = { Text(stringResource(R.string.selection_error_title)) },
            text = { Text(stringResource(R.string.selection_error_message)) },
            confirmButton = {
                TextButton(onClick = { viewModel.clearAddError() }) {
                    Text(stringResource(R.string.action_ok))
                }
            }
        )
    }

    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text(stringResource(R.string.selection_delete_all)) },
            text = { Text(stringResource(R.string.selection_delete_all_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteAll = false
                    viewModel.clearAll()
                    viewModel.clearSelection()
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteAll = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // Bottom sheet «Просмотреть выбранное»: сетка выделенных фото. Тап по фото
    // снимает с него выделение (не удаляет), крестик — удаляет из набора.
    // Закрывается сам, когда выделенных не осталось.
    val selectedImages = uiState.images.filter { it.toString() in selectedUris }
    // FE-M2: закрываем sheet эффектом после композиции, а не записью в
    // MutableState прямо в её фазе (иначе backward-write и лишние рекомпозиции).
    LaunchedEffect(showSelectedSheet, selectedImages.isEmpty()) {
        if (showSelectedSheet && selectedImages.isEmpty()) {
            showSelectedSheet = false
        }
    }
    if (showSelectedSheet && selectedImages.isNotEmpty()) {
            ModalBottomSheet(
                onDismissRequest = { showSelectedSheet = false },
                // На широких экранах (планшет) Material3 по умолчанию ограничивает
                // sheet 640.dp — окно «Просмотреть выбранное» выходит узкой полосой.
                // L-04: конкретная большая ширина вместо Dp.Infinity (риск
                // некорректных constraints).
                sheetMaxWidth = if (isWide) 840.dp else Dp.Unspecified
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            stringResource(R.string.selection_view_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (uiState.images.isNotEmpty()) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(cellSize),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.heightIn(max = 480.dp)
                        ) {
                            items(selectedImages, key = { it.toString() }) { uri ->
                                GridImage(
                                    uri = uri,
                                    previewSizePx = previewSizePx,
                                    selected = true,
                                    showRemoveIcon = false,
                                    onTap = { viewModel.removeFromSelection(uri.toString()) },
                                    onRemove = {
                                        viewModel.removeImage(uri)
                                        viewModel.removeFromSelection(uri.toString())
                                    }
                                )
                            }
                        }
                    }
                }
            }
    }
}

@Composable
private fun LoadingIndicator(count: Int) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            strokeWidth = 2.dp
        )
        Text(
            text = if (count > 0) stringResource(R.string.selection_loading, count)
                   else stringResource(R.string.selection_loading_batch),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private enum class PickerTileMode { Row, Column, IconOnly }

private data class PickerTileSpec(
    val label: String,
    val hint: String,
    // Счётчик конкретной плитки: фото галереи, фото флэшки или число треков.
    val count: Int?
)

// Пропорция «широкой» плитки как в ландшафте: ширина / высота. В портрете
// плитки сохраняют ту же форму, просто уменьшаются вместе с экраном.
private const val PICKER_TILE_ASPECT = 1.5f
// Длина бегущего сегмента контура: 30% периметра.
private const val LOADING_BORDER_SWEEP = 0.3f
// Число ставим на фиксированном расстоянии от центра плитки, а не от её
// нижней границы: тогда иконка остаётся строго по центру, а зазор между
// ней и числом одинаков на любом размере плитки.
private val PICKER_COUNT_OFFSET_COMPACT = 33.dp

// Мягкая тень плиток: лёгкий отрыв от фона без «пластикового» вида.
// Радиус вдвое меньше прежнего (24 -> 12 dp) по просьбе пользователя.
private val PICKER_TILE_SHAPE = RoundedCornerShape(12.dp)
private val PICKER_TILE_ELEVATION = 3.dp

@Composable
private fun PickerRow(
    photoPicker: androidx.activity.result.ActivityResultLauncher<PickVisualMediaRequest>,
    usbPicker: androidx.activity.result.ActivityResultLauncher<android.net.Uri?>,
    galleryCount: Int,
    usbCount: Int,
    galleryLoading: Boolean,
    usbLoading: Boolean,
    photoFailed: Boolean,
    musicConfig: MusicConfig,
    musicBusy: Boolean,
    musicFailed: Boolean,
    musicLocked: Boolean,
    onPickMusic: () -> Unit
) {
    val galleryLabel = stringResource(R.string.selection_gallery)
    val galleryHint = stringResource(R.string.selection_gallery_hint)
    val usbLabel = stringResource(R.string.selection_usb)
    val usbHint = stringResource(R.string.selection_usb_hint)
    val musicLabel = stringResource(R.string.selection_music)
    val musicHint = if (musicLocked) {
        stringResource(R.string.music_pro_only)
    } else {
        musicTileHint(musicConfig, musicBusy)
    }
    // Число под иконкой — количество файлов именно этого источника.
    // Ноль означает «ничего не выбрано»: подпись/иконка остаются без числа.
    // Пока музыка читается, старый плейлист не показываем как новый результат.
    val galleryTileCount = galleryCount.takeIf { it > 0 }
    val usbTileCount = usbCount.takeIf { it > 0 }
    val musicTileCount = if (musicLocked) {
        null
    } else {
        musicConfig.tracks.size.takeIf { it > 0 && !musicBusy }
    }

    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val typography = MaterialTheme.typography

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val spacing = 12.dp
        val tileWidth = ((maxWidth - spacing * 2) / 3f).coerceAtLeast(1.dp)
        // Если плитка достаточно широкая — горизонтальная композиция (иконка
        // слева, текст справа), как в ландшафте. На телефоне/узком экране
        // плитки вертикальные (иконка сверху), если текст в них помещается.
        val rowHeight = (tileWidth / PICKER_TILE_ASPECT).coerceIn(96.dp, 176.dp)
        val columnHeight = 164.dp
        val contentPadding = 8.dp
        val wideRow = tileWidth >= 240.dp
        val rowIconSize = if (wideRow) 38.dp else 30.dp
        val rowGap = if (wideRow) 12.dp else 8.dp
        val rowLabelStyle = if (wideRow) typography.headlineSmall else typography.titleMedium
        val rowTextWidth =
            (tileWidth - contentPadding * 2 - rowIconSize - rowGap).coerceAtLeast(0.dp)
        val columnTextWidth = (tileWidth - contentPadding * 2).coerceAtLeast(0.dp)
        val rowCountStyle = typography.titleMedium.copy(fontWeight = FontWeight.Bold)

        fun measure(text: String, style: TextStyle, maxLines: Int, width: Dp) =
            textMeasurer.measure(
                text = AnnotatedString(text),
                style = style,
                maxLines = maxLines,
                overflow = TextOverflow.Clip,
                constraints = Constraints(maxWidth = with(density) { width.roundToPx() })
            )

        // Высота содержимого строки: подпись обязательна, подсказка — по
        // флагу. Счётчик лежит отдельным слоем внизу, поэтому в высоту блока не
        // входит, но нижняя половина блока и число не должны пересечься.
        fun rowContentFits(tile: PickerTileSpec, showHint: Boolean): Boolean {
            val textWidth = rowTextWidth
            if (textWidth <= 0.dp) return false
            val labelLayout = measure(tile.label, rowLabelStyle, 1, textWidth)
            if (labelLayout.hasVisualOverflow) return false
            var textHeight = labelLayout.size.height
            if (showHint) {
                val hintLayout = measure(tile.hint, typography.bodySmall, 2, textWidth)
                if (hintLayout.hasVisualOverflow) return false
                textHeight += hintLayout.size.height
            }
            val contentHeight = maxOf(with(density) { rowIconSize.roundToPx() }, textHeight)
            val available = with(density) { (rowHeight - contentPadding * 2).roundToPx() }
            if (contentHeight > available) return false
            if (tile.count != null) {
                val countLayout = measure(
                    tile.count.toString(),
                    rowCountStyle,
                    1,
                    rowTextWidth + rowIconSize + rowGap
                )
                if (countLayout.hasVisualOverflow) return false
                val bottomHalf = contentHeight / 2 + countLayout.size.height +
                    with(density) { 2.dp.roundToPx() }
                if (bottomHalf > available / 2) return false
            }
            return true
        }

        // В горизонтальном режиме подсказку («Выбрать фото» и т.п.) оставляем,
        // только если подпись + подсказка + число целиком помещаются. Иначе
        // убираем подсказку, но сохраняем подпись и число.
        fun rowHintFits(tile: PickerTileSpec): Boolean = rowContentFits(tile, showHint = true)

        // Вертикальная раскладка требует текст в одну строку: если название
        // («Галерея» и т.п.) или подсказка не влезают целиком, плитки
        // показываются без текста (IconOnly), а не с переносом на вторую
        // строку.
        fun fitsColumn(tile: PickerTileSpec): Boolean {
            if (columnTextWidth <= 0.dp) return false
            val labelLayout = measure(tile.label, typography.titleLarge, 1, columnTextWidth)
            val hintLayout = measure(tile.hint, typography.bodySmall, 1, columnTextWidth)
            if (labelLayout.hasVisualOverflow || hintLayout.hasVisualOverflow) return false
            // Иконка, название и подсказка стоят блоком по центру плитки.
            val contentHeight = with(density) { 30.dp.roundToPx() } +
                with(density) { 8.dp.roundToPx() } +
                labelLayout.size.height +
                with(density) { 2.dp.roundToPx() } +
                hintLayout.size.height
            val available = with(density) { (columnHeight - contentPadding * 2).roundToPx() }
            if (contentHeight > available) return false
            // Счётчик лежит внизу, под блоком: нижняя половина блока и число
            // не должны пересечься.
            if (tile.count != null) {
                val countLayout = measure(
                    tile.count.toString(),
                    typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    1,
                    columnTextWidth
                )
                if (countLayout.hasVisualOverflow) return false
                val bottomHalf = contentHeight / 2 + countLayout.size.height +
                    with(density) { 2.dp.roundToPx() }
                if (bottomHalf > available / 2) return false
            }
            return true
        }

        // Если подписи не влезают, иконки остаются, а число выбранных файлов
        // показывается под иконкой (IconOnly). В горизонтальной раскладке число
        // добавляется к подписи, а подсказка убирается при нехватке места.
        val tiles = listOf(
            PickerTileSpec(galleryLabel, galleryHint, galleryTileCount),
            PickerTileSpec(usbLabel, usbHint, usbTileCount),
            PickerTileSpec(musicLabel, musicHint, musicTileCount)
        )
        // Строка выбирается, если подпись и число влезают всегда (подсказку
        // можно убрать); затем по каждой плитке решаем, оставить ли подсказку.
        val rowHintsVisible = tiles.map { rowHintFits(it) }
        val mode = when {
            tiles.all { rowContentFits(it, showHint = false) } -> PickerTileMode.Row
            tiles.all { fitsColumn(it) } -> PickerTileMode.Column
            else -> PickerTileMode.IconOnly
        }
        val tileHeight = if (mode == PickerTileMode.Column) columnHeight else rowHeight
        val buttonPadding = PaddingValues(horizontal = contentPadding, vertical = contentPadding)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(tileHeight),
            horizontalArrangement = Arrangement.spacedBy(spacing)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                PickerTile(
                    onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    contentPadding = buttonPadding
                ) {
                    PickerButtonContent(
                        icon = { size ->
                            Icon(
                                Icons.Filled.PhotoLibrary,
                                contentDescription = if (mode == PickerTileMode.IconOnly) galleryLabel else null,
                                modifier = Modifier.size(size)
                            )
                        },
                        label = galleryLabel,
                        hint = galleryHint,
                        count = galleryTileCount,
                        showRowHint = rowHintsVisible.getOrElse(0) { true },
                        mode = mode,
                        wideStyle = wideRow
                    )
                }
                SourceLoadingBorder(
                    loading = galleryLoading,
                    failed = photoFailed,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                PickerTile(
                    onClick = { usbPicker.launch(null) },
                    contentPadding = buttonPadding
                ) {
                    PickerButtonContent(
                        icon = { size ->
                            Icon(
                                Icons.Filled.Usb,
                                contentDescription = if (mode == PickerTileMode.IconOnly) usbLabel else null,
                                modifier = Modifier.size(size)
                            )
                        },
                        label = usbLabel,
                        hint = usbHint,
                        count = usbTileCount,
                        showRowHint = rowHintsVisible.getOrElse(1) { true },
                        mode = mode,
                        wideStyle = wideRow
                    )
                }
                SourceLoadingBorder(
                    loading = usbLoading,
                    failed = photoFailed,
                    modifier = Modifier.fillMaxSize()
                )
            }
            // Третья плитка. Крестик — в правом верхнем углу: текст теперь
            // начинается ниже иконки, поэтому угол свободен и не перекрывает
            // название.
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                PickerTile(
                    onClick = onPickMusic,
                    contentPadding = buttonPadding,
                    enabled = !musicBusy
                ) {
                    MusicPickerContent(
                        label = musicLabel,
                        hint = musicHint,
                        count = musicTileCount,
                        showRowHint = rowHintsVisible.getOrElse(2) { true },
                        mode = mode,
                        wideStyle = wideRow,
                        locked = musicLocked
                    )
                }
                SourceLoadingBorder(
                    loading = musicBusy,
                    failed = musicFailed,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

/**
 * Плитка-источник. Тень рисуется у [Surface] (shadowElevation) по скруглённому
 * контуру, а не через Modifier.shadow на прозрачной кнопке: у той тень
 * отрисовывалась прямоугольным силуэтом и давала «белый квадрат» с острыми
 * углами. Внутри — прозрачная OutlinedButton, чтобы сохранить ripple и семантику.
 */
@Composable
private fun PickerTile(
    onClick: () -> Unit,
    contentPadding: PaddingValues,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    Surface(
        shape = PICKER_TILE_SHAPE,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shadowElevation = PICKER_TILE_ELEVATION,
        modifier = Modifier.fillMaxSize()
    ) {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            contentPadding = contentPadding,
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onSurface
            ),
            shape = PICKER_TILE_SHAPE,
            modifier = Modifier.fillMaxSize()
        ) {
            content()
        }
    }
}

/**
 * Контур загрузки вокруг плитки.
 *
 * Пока источник читается, по периметру бежит фиолетовый сегмент. Когда чтение
 * успешно закончилось, сегмент добегает до старта и разворачивается в полную
 * рамку — визуально «замыкается». При ошибке рамка просто исчезает, чтобы
 * закрытый контур не означал успех там, где файлы прочитать не удалось.
 */
@Composable
private fun SourceLoadingBorder(
    loading: Boolean,
    failed: Boolean,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    strokeWidth: Dp = 3.dp,
    cornerRadius: Dp = 12.dp
) {
    val head = remember { Animatable(0f) }
    val sweep = remember { Animatable(LOADING_BORDER_SWEEP) }
    val alpha = remember { Animatable(0f) }
    var visible by remember { mutableStateOf(false) }

    LaunchedEffect(loading, failed) {
        if (loading) {
            visible = true
            alpha.snapTo(1f)
            sweep.snapTo(LOADING_BORDER_SWEEP)
            head.snapTo(0f)
            while (true) {
                head.animateTo(1f, tween(1200, easing = LinearEasing))
                head.snapTo(0f)
            }
        } else if (visible) {
            if (failed) {
                alpha.snapTo(0f)
                visible = false
            } else {
                // Догоняем голову до точки старта и раскрываем хвост на весь
                // периметр. Полная рамка держится короткую паузу, затем тает.
                head.animateTo(1f, tween(200, easing = FastOutSlowInEasing))
                head.snapTo(0f)
                sweep.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
                delay(500)
                alpha.animateTo(0f, tween(260, easing = LinearEasing))
                visible = false
            }
        }
    }

    if (!visible) return

    Canvas(modifier) {
        val stroke = strokeWidth.toPx()
        val inset = stroke / 2f
        if (size.width <= stroke || size.height <= stroke) return@Canvas

        val radius = cornerRadius.toPx().coerceAtMost(size.minDimension / 2f)
        val outline = Path().apply {
            addRoundRect(
                RoundRect(
                    rect = Rect(inset, inset, size.width - inset, size.height - inset),
                    radiusX = radius,
                    radiusY = radius
                )
            )
        }
        val measure = PathMeasure().apply { setPath(outline, false) }
        val length = measure.length
        if (length <= 0f) return@Canvas

        // Слабый трек по всему периметру: видно, куда бежит сегмент.
        drawPath(
            path = outline,
            color = color.copy(alpha = 0.14f * alpha.value),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )

        val strokeStyle = Stroke(width = stroke, cap = StrokeCap.Round)
        if (sweep.value >= 0.999f) {
            drawPath(
                path = outline,
                color = color.copy(alpha = alpha.value),
                style = strokeStyle
            )
            return@Canvas
        }

        val start = ((head.value % 1f + 1f) % 1f) * length
        val end = start + sweep.value.coerceIn(0f, 1f) * length
        val segment = Path()
        if (end <= length) {
            measure.getSegment(start, end, segment, true)
        } else {
            measure.getSegment(start, length, segment, true)
            val tail = Path()
            measure.getSegment(0f, end - length, tail, true)
            segment.addPath(tail)
        }
        drawPath(
            path = segment,
            color = color.copy(alpha = alpha.value),
            style = strokeStyle
        )
    }
}

@Composable
private fun MusicOptionRow(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            icon()
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun musicTileHint(config: MusicConfig, busy: Boolean): String = when {
    busy -> stringResource(R.string.music_loading)
    config.kind == MusicSourceKind.FOLDER && config.tracks.isNotEmpty() ->
        pluralStringResource(
            R.plurals.selection_music_folder_count,
            config.tracks.size,
            config.tracks.size
        )
    config.tracks.firstOrNull() != null -> config.tracks.first().name
    else -> stringResource(R.string.selection_music_hint)
}

@Composable
private fun MusicPickerContent(
    label: String,
    hint: String,
    count: Int?,
    showRowHint: Boolean,
    mode: PickerTileMode,
    wideStyle: Boolean,
    locked: Boolean
) {
    PickerButtonContent(
        icon = { size ->
            Icon(
                if (locked) Icons.Filled.Lock else Icons.Filled.MusicNote,
                contentDescription = if (mode == PickerTileMode.IconOnly) label else null,
                modifier = Modifier.size(size)
            )
        },
        label = label,
        hint = hint,
        count = count,
        showRowHint = showRowHint,
        mode = mode,
        wideStyle = wideStyle
    )
}

@Composable
private fun ManagePanel(
    selectedCount: Int,
    totalCount: Int,
    deleteSelected: () -> Unit,
    clearSelection: () -> Unit,
    deleteAll: () -> Unit,
    onViewSelected: () -> Unit
) {
    // Без выделения — компактная кнопка «Удалить всё» справа.
    if (selectedCount == 0) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            DeleteAllButton(deleteAll)
        }
        return
    }

    // При выделении панель расширяется: кнопки действий появляются на том же
    // сером фоне верхнего блока (фон задаёт родительский Surface).
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ClearSelectionButton(clearSelection, selectedCount, totalCount, Modifier.weight(1f))
            DeleteSelectedButton(deleteSelected, Modifier.weight(1f))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ViewSelectedButton(onViewSelected, Modifier.weight(1f))
            DeleteAllButton(deleteAll, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ClearSelectionButton(
    onClick: () -> Unit,
    selectedCount: Int,
    totalCount: Int,
    modifier: Modifier = Modifier
) {
    TextButton(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
    ) {
        Icon(
            Icons.Filled.Close,
            contentDescription = null,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(3.dp))
        Text(
            stringResource(R.string.selection_clear_selection),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false
        )
        Spacer(Modifier.weight(1f))
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary) {
            Text(
                text = "$selectedCount/$totalCount",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun ViewSelectedButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
    ) {
        Icon(
            Icons.Filled.PhotoLibrary,
            contentDescription = null,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(3.dp))
        Text(
            stringResource(R.string.selection_view_selected),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false
        )
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun DeleteSelectedButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
    ) {
        Icon(
            Icons.Filled.Delete,
            contentDescription = null,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(3.dp))
        Text(
            stringResource(R.string.selection_delete_selected),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false
        )
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun DeleteAllButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)
    ) {
        Icon(
            Icons.Filled.DeleteSweep,
            contentDescription = null,
            modifier = Modifier.size(14.dp)
        )
        Spacer(Modifier.width(3.dp))
        Text(
            stringResource(R.string.selection_delete_all),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false
        )
        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun PickerButtonContent(
    icon: @Composable (Dp) -> Unit,
    label: String,
    hint: String,
    count: Int?,
    showRowHint: Boolean,
    mode: PickerTileMode,
    wideStyle: Boolean
) {
    when (mode) {
        // Самый узкий вариант: подписи не помещаются. Иконка зафиксирована
        // по центру плитки, число лежит отдельным слоем внизу и поэтому не
        // сдвигает её при появлении/изменении.
        PickerTileMode.IconOnly -> Box(Modifier.fillMaxSize()) {
            Box(Modifier.align(Alignment.Center)) { icon(30.dp) }
            if (count != null) {
                Text(
                    text = count.toString(),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .offset(y = PICKER_COUNT_OFFSET_COMPACT),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
        }
        // Широкая плитка: иконка слева, подпись/подсказка справа — блок по
        // центру плитки и не двигается. Счётчик лежит отдельным слоем внизу
        // (как в вертикальном режиме), поэтому текст не смещается вверх.
        // Подсказка остаётся, только если весь текст влезает.
        PickerTileMode.Row -> Box(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically
            ) {
                icon(if (wideStyle) 38.dp else 30.dp)
                Spacer(Modifier.width(if (wideStyle) 12.dp else 8.dp))
                Column {
                    Text(
                        label,
                        style = if (wideStyle) MaterialTheme.typography.headlineSmall
                                else MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Clip
                    )
                    if (showRowHint || count == null) {
                        Text(
                            hint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Clip
                        )
                    }
                }
            }
            if (count != null) {
                Text(
                    text = count.toString(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 2.dp),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
        }
        // Телефон/узкий экран: иконка сверху, под ней название источника,
        // под названием — подсказка. Блок по центру плитки не двигается, а
        // счётчик файлов лежит отдельным слоем внизу, между подсказкой и
        // границей плитки.
        PickerTileMode.Column -> Box(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                icon(30.dp)
                Spacer(Modifier.height(8.dp))
                Text(
                    label,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                    overflow = TextOverflow.Clip
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
            if (count != null) {
                Text(
                    text = count.toString(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 2.dp),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
        }
    }
}

@Composable
fun GridImage(
    uri: Uri,
    previewSizePx: Int,
    selected: Boolean,
    showRemoveIcon: Boolean = true,
    onTap: () -> Unit,
    onRemove: () -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    val context = LocalContext.current
    // A1: постоянный кэш превью. Если готовый маленький JPEG уже есть —
    // грузим файл (без libheif), иначе грузим оригинал и сохраняем результат.
    val thumbCache = (context.applicationContext as? SlideShowApplication)?.thumbnailCache
    val cachedThumb = remember(uri, previewSizePx) { thumbCache?.peek(uri, previewSizePx) }
    // Даунскейл превью к размеру ячейки: Coil декодирует маленький bitmap
    // (сотни пикселей) вместо полного разрешения оригинала (миллионы).
    val request = remember(uri, previewSizePx, cachedThumb) {
        val builder = ImageRequest.Builder(context)
            .data(cachedThumb ?: uri)
            // SEC-05 + фикс коллизии: ключ памяти превью отделён от полноразмерного
            // кадра слайд-шоу («#preview» / «#full»). Раньше оба использовали
            // uri.toString(), и слайд-шоу могло получить из memory cache плитку
            // 110dp вместо кадра. Диск-кэш хранит закодированный оригинал, ему
            // общий ключ не мешает.
            .memoryCacheKey("$uri#preview@$previewSizePx")
            .size(previewSizePx)
        if (cachedThumb != null) {
            // Данные — наш маленький JPEG: в disk-кэш Coil его писать нельзя,
            // иначе под ключом uri в полноразмерном кэше окажется 256 px и
            // слайд-шоу получит мыльный кадр.
            builder.diskCachePolicy(CachePolicy.DISABLED)
        } else {
            builder.diskCacheKey(uri.toString())
        }
        builder.build()
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(shape)
            .shadow(if (selected) 8.dp else 3.dp, shape, clip = false)
            // FE-M8: роль и действие для TalkBack + объявление выбранного состояния.
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(
                    if (selected) R.string.selection_deselect_photo
                    else R.string.selection_select_photo
                )
            ) { onTap() }
            .semantics { this.selected = selected }
    ) {
        AsyncImage(
            model = request,
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .clip(shape),
            contentScale = ContentScale.Crop,
            onSuccess = { state ->
                // Сохраняем превью, только если его ещё не было и если это
                // результат декодирования оригинала (не чтение нашего файла).
                if (cachedThumb == null && thumbCache != null) {
                    val drawable = state.result.drawable
                    val app = context.applicationContext as? SlideShowApplication
                    app?.appScope?.launch {
                        runCatching {
                            // toBitmap() может вернуть HARDWARE-битмап, а его
                            // нельзя сжать в JPEG — копируем в software.
                            val bmp = drawable.toBitmap()
                            val software = if (bmp.config == android.graphics.Bitmap.Config.HARDWARE) {
                                bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                            } else bmp
                            thumbCache.put(uri, previewSizePx, software)
                        }
                    }
                }
            }
        )
        if (selected) {
            // Фиолетовая рамка выбранного фото (как в галерее)
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(4.dp)
                    .border(3.dp, MaterialTheme.colorScheme.primary, shape)
                    .background(Color.White.copy(alpha = 0.25f), shape)
            )
            // Крестик без фона: белый с тёмной тенью-контуром, виден на любых фото
            if (showRemoveIcon) {
                IconButton(
                    onClick = onRemove,
                    // FE-M8: touch target 48 dp (иконка остаётся 20 dp).
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(48.dp)
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(R.string.action_delete),
                        modifier = Modifier
                            .size(20.dp)
                            .shadow(6.dp, CircleShape, clip = false),
                        tint = Color.White
                    )
                }
            }
        }
    }
}
