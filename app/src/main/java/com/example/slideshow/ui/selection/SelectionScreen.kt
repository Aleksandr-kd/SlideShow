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
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Usb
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
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3WindowSizeClassApi::class
)
@Composable
fun SelectionScreen(
    viewModel: SelectionViewModel,
    onStartSlideshow: (resume: Boolean, music: Boolean, continueMusic: Boolean) -> Unit,
    onOpenSettings: () -> Unit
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
            dialogMusicEnabled = uiState.music.enabled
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
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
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
                                    onPickMusic = { showMusicSheet = true },
                                    onClearMusic = { viewModel.clearMusic() }
                                )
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
                    else onStartSlideshow(false, uiState.music.enabled, false)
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
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Вопрос 1 — про продолжение показа (как и раньше).
                    Text(stringResource(R.string.resume_message))
                    // Вопрос 2 — про музыку. Показываем только если трек выбран,
                    // иначе не дёргаем пользователя лишним переключателем.
                    val track = uiState.music.tracks.firstOrNull()
                    val musicLabel = when {
                        uiState.music.kind == MusicSourceKind.FOLDER && track != null ->
                            pluralStringResource(
                                R.plurals.resume_music_folder,
                                uiState.music.tracks.size,
                                uiState.music.tracks.size
                            )
                        track != null -> stringResource(R.string.resume_music_label, track.name)
                        else -> null
                    }
                    if (musicLabel != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            text = musicLabel,
                            style = MaterialTheme.typography.bodyMedium
                        )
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
                MusicOptionRow(
                    icon = { Icon(Icons.Filled.MusicNote, contentDescription = null) },
                    title = stringResource(R.string.music_pick_track),
                    subtitle = stringResource(R.string.music_pick_track_hint)
                ) {
                    showMusicSheet = false
                    musicPicker.launch(arrayOf("audio/*"))
                }
                MusicOptionRow(
                    icon = { Icon(Icons.Filled.LibraryMusic, contentDescription = null) },
                    title = stringResource(R.string.music_pick_folder),
                    subtitle = stringResource(R.string.music_pick_folder_hint)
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
    val count: Int?,
    // Есть ли у плитки второстепенное действие у иконки («Убрать музыку»).
    // В Row-раскладке оно отнимает ширину у текста, это надо учитывать в
    // замерах, иначе подпись обрежется.
    val hasBadge: Boolean = false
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
private val PICKER_COUNT_OFFSET = 36.dp

// Мягкая тень плиток: лёгкий отрыв от фона без «пластикового» вида.
private val PICKER_TILE_SHAPE = RoundedCornerShape(24.dp)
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
    onPickMusic: () -> Unit,
    onClearMusic: () -> Unit
) {
    val galleryLabel = stringResource(R.string.selection_gallery)
    val galleryHint = stringResource(R.string.selection_gallery_hint)
    val usbLabel = stringResource(R.string.selection_usb)
    val usbHint = stringResource(R.string.selection_usb_hint)
    val musicLabel = stringResource(R.string.selection_music)
    val musicHint = musicTileHint(musicConfig, musicBusy)
    // Число под иконкой — количество файлов именно этого источника.
    // Ноль означает «ничего не выбрано»: подпись/иконка остаются без числа.
    // Пока музыка читается, старый плейлист не показываем как новый результат.
    val galleryTileCount = galleryCount.takeIf { it > 0 }
    val usbTileCount = usbCount.takeIf { it > 0 }
    val musicTileCount = musicConfig.tracks.size
        .takeIf { it > 0 && !musicBusy }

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
        val rowBadgeWidth = 40.dp
        val rowTextWidth =
            (tileWidth - contentPadding * 2 - rowIconSize - rowGap).coerceAtLeast(0.dp)
        // Ширина текста с учётом второстепенного действия у иконки.
        fun rowTextWidthFor(tile: PickerTileSpec): Dp =
            (rowTextWidth - if (tile.hasBadge) rowBadgeWidth else 0.dp).coerceAtLeast(0.dp)
        val columnTextWidth = (tileWidth - contentPadding * 2).coerceAtLeast(0.dp)
        val columnCountStyle = typography.titleLarge.copy(fontWeight = FontWeight.Bold)
        val rowCountStyle = typography.titleMedium.copy(fontWeight = FontWeight.Bold)

        fun measure(text: String, style: TextStyle, maxLines: Int, width: Dp) =
            textMeasurer.measure(
                text = AnnotatedString(text),
                style = style,
                maxLines = maxLines,
                overflow = TextOverflow.Clip,
                constraints = Constraints(maxWidth = with(density) { width.roundToPx() })
            )

        // Высота содержимого строки при заданном наборе элементов: подпись
        // обязательна, подсказка и число — по флагу/наличию.
        fun rowContentFits(tile: PickerTileSpec, showHint: Boolean): Boolean {
            val textWidth = rowTextWidthFor(tile)
            if (textWidth <= 0.dp) return false
            val labelLayout = measure(tile.label, rowLabelStyle, 1, textWidth)
            if (labelLayout.hasVisualOverflow) return false
            var parts = 1
            var textHeight = labelLayout.size.height
            if (showHint) {
                val hintLayout = measure(tile.hint, typography.bodySmall, 2, textWidth)
                if (hintLayout.hasVisualOverflow) return false
                textHeight += hintLayout.size.height
                parts++
            }
            if (tile.count != null) {
                val countLayout = measure(tile.count.toString(), rowCountStyle, 1, textWidth)
                if (countLayout.hasVisualOverflow) return false
                textHeight += countLayout.size.height
                parts++
            }
            textHeight += with(density) { (2.dp * (parts - 1)).roundToPx() }
            val contentHeight = maxOf(with(density) { rowIconSize.roundToPx() }, textHeight)
            return contentHeight <= with(density) { (rowHeight - contentPadding * 2).roundToPx() }
        }

        // В горизонтальном режиме подсказку («Выбрать фото» и т.п.) оставляем,
        // только если подпись + подсказка + число целиком помещаются. Иначе
        // убираем подсказку, но сохраняем подпись и число.
        fun rowHintFits(tile: PickerTileSpec): Boolean = rowContentFits(tile, showHint = true)

        fun fitsColumn(tile: PickerTileSpec): Boolean {
            if (columnTextWidth <= 0.dp) return false
            val labelLayout = measure(tile.label, typography.titleLarge, 2, columnTextWidth)
            // В колонке вместо подсказки показываем счётчик, если он есть.
            val bodyLayout = if (tile.count != null) {
                measure(tile.count.toString(), columnCountStyle, 1, columnTextWidth)
            } else {
                measure(tile.hint, typography.bodySmall, 3, columnTextWidth)
            }
            if (labelLayout.hasVisualOverflow || bodyLayout.hasVisualOverflow) return false
            // Действие у иконки (40 dp) выше самой иконки (30 dp), поэтому
            // при наличии бейджа в замере берём его высоту.
            val iconBlock = if (tile.hasBadge) 40.dp else 30.dp
            val contentHeight = with(density) { iconBlock.roundToPx() } +
                with(density) { 8.dp.roundToPx() } +
                labelLayout.size.height +
                with(density) { 2.dp.roundToPx() } +
                bodyLayout.size.height
            return contentHeight <= with(density) { (columnHeight - contentPadding * 2).roundToPx() }
        }

        // Если подписи не влезают, иконки остаются, а число выбранных файлов
        // показывается под иконкой (IconOnly). В горизонтальной раскладке число
        // добавляется к подписи, а подсказка убирается при нехватке места.
        val hasClearMusic = musicConfig.hasMusic && !musicBusy
        val tiles = listOf(
            PickerTileSpec(galleryLabel, galleryHint, galleryTileCount),
            PickerTileSpec(usbLabel, usbHint, usbTileCount),
            PickerTileSpec(musicLabel, musicHint, musicTileCount, hasBadge = hasClearMusic)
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
                OutlinedButton(
                    onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    contentPadding = buttonPadding,
                    modifier = Modifier
                        .fillMaxSize()
                        .shadow(
                            elevation = PICKER_TILE_ELEVATION,
                            shape = PICKER_TILE_SHAPE,
                            clip = false
                        ),
                    shape = PICKER_TILE_SHAPE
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
                OutlinedButton(
                    onClick = { usbPicker.launch(null) },
                    contentPadding = buttonPadding,
                    modifier = Modifier
                        .fillMaxSize()
                        .shadow(
                            elevation = PICKER_TILE_ELEVATION,
                            shape = PICKER_TILE_SHAPE,
                            clip = false
                        ),
                    shape = PICKER_TILE_SHAPE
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
            // Третья плитка. Крестик привязан к иконке, а не к углу плитки:
            // в углу он перекрывал подпись «Фоновая музыка» на узких экранах.
            val clearMusicBadge: (@Composable () -> Unit)? =
                if (hasClearMusic) {
                    {
                        IconButton(
                            onClick = onClearMusic,
                            // Touch target 40 dp: минимум для второстепенного
                            // действия у иконки; 48 dp не помещается в плитку.
                            modifier = Modifier.size(40.dp)
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = stringResource(R.string.selection_music_clear),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                } else {
                    null
                }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                OutlinedButton(
                    onClick = onPickMusic,
                    enabled = !musicBusy,
                    contentPadding = buttonPadding,
                    modifier = Modifier
                        .fillMaxSize()
                        .shadow(
                            elevation = PICKER_TILE_ELEVATION,
                            shape = PICKER_TILE_SHAPE,
                            clip = false
                        ),
                    shape = PICKER_TILE_SHAPE
                ) {
                    MusicPickerContent(
                        label = musicLabel,
                        hint = musicHint,
                        count = musicTileCount,
                        showRowHint = rowHintsVisible.getOrElse(2) { true },
                        mode = mode,
                        wideStyle = wideRow,
                        badge = clearMusicBadge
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
    cornerRadius: Dp = 24.dp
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
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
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
    badge: (@Composable () -> Unit)? = null
) {
    PickerButtonContent(
        icon = { size ->
            Icon(
                Icons.Filled.MusicNote,
                contentDescription = if (mode == PickerTileMode.IconOnly) label else null,
                modifier = Modifier.size(size)
            )
        },
        label = label,
        hint = hint,
        count = count,
        showRowHint = showRowHint,
        mode = mode,
        wideStyle = wideStyle,
        badge = badge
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
    wideStyle: Boolean,
    // Второстепенное действие (например, «Убрать музыку»). Стоит в потоке
    // раскладки рядом с иконкой, а не поверх плитки: раньше крестик в углу
    // перекрывал подпись «Фоновая музыка» на узких экранах, а вариант с
    // абсолютным смещением выносил область касания за границы кнопки.
    badge: (@Composable () -> Unit)? = null
) {
    when (mode) {
        // Самый узкий вариант: подписи не помещаются. Иконка зафиксирована
        // по центру плитки, число лежит отдельным слоем внизу и поэтому не
        // сдвигает её при появлении/изменении.
        PickerTileMode.IconOnly -> Box(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically
            ) {
                icon(30.dp)
                if (badge != null) badge()
            }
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
        // Широкая плитка: иконка слева, подпись/подсказка справа, действие
        // у правого края. Число всегда видно; подсказка остаётся, только если
        // весь текст влезает.
        PickerTileMode.Row -> Row(verticalAlignment = Alignment.CenterVertically) {
            icon(if (wideStyle) 38.dp else 30.dp)
            Spacer(Modifier.width(if (wideStyle) 12.dp else 8.dp))
            Column(modifier = Modifier.weight(1f)) {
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
                if (count != null) {
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip
                    )
                }
            }
            if (badge != null) badge()
        }
        // Телефон/узкий экран: подпись сверху, иконка с действием по центру,
        // счётчик (или подсказка) внизу. Действие стоит рядом с иконкой в
        // строке, поэтому подпись сверху его не задевает.
        PickerTileMode.Column -> Box(Modifier.fillMaxSize()) {
            Text(
                label,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 2.dp),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Clip
            )
            Row(
                modifier = Modifier.align(Alignment.Center),
                verticalAlignment = Alignment.CenterVertically
            ) {
                icon(30.dp)
                if (badge != null) badge()
            }
            if (count != null) {
                Text(
                    text = count.toString(),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .offset(y = PICKER_COUNT_OFFSET),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            } else {
                Text(
                    hint,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 2.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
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
    // Даунскейл превью к размеру ячейки: Coil декодирует маленький bitmap
    // (сотни пикселей) вместо полного разрешения оригинала (миллионы).
    val request = remember(uri, previewSizePx) {
        ImageRequest.Builder(context)
            .data(uri)
            // SEC-05 + фикс коллизии: ключ памяти превью отделён от полноразмерного
            // кадра слайд-шоу («#preview» / «#full»). Раньше оба использовали
            // uri.toString(), и слайд-шоу могло получить из memory cache плитку
            // 110dp вместо кадра. Диск-кэш хранит закодированный оригинал, ему
            // общий ключ не мешает.
            .memoryCacheKey("$uri#preview@$previewSizePx")
            .diskCacheKey(uri.toString())
            .size(previewSizePx)
            .build()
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
            contentScale = ContentScale.Crop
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
