package com.example.slideshow.ui.selection

import android.net.Uri
import android.app.Activity
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.slideshow.R
import com.example.slideshow.model.MusicConfig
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalDensity
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlin.math.roundToInt

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3WindowSizeClassApi::class
)
@Composable
fun SelectionScreen(
    viewModel: SelectionViewModel,
    onStartSlideshow: (resume: Boolean, music: Boolean) -> Unit,
    onOpenSettings: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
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
        viewModel.addImages(uris)
    }

    val usbPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            // Persistable-грант и фильтрацию картинок берёт на себя ImageRepository
            // (addSource → makePersistent), здесь дублировать не нужно.
            viewModel.addImages(listOf(treeUri))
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

    // Выбранные для удаления фото (Set из строковых URI, сохраняется при повороте).
    var selectedUris by rememberSaveable { mutableStateOf(setOf<String>()) }

    // Диалог «Продолжить с того места / Начать заново» при повторном запуске
    // слайд-шоу с тем же набором фотографий.
    var showResumeDialog by remember { mutableStateOf(false) }
    // Второй вопрос диалога: решение про музыку для конкретного запуска.
    var dialogMusicEnabled by remember { mutableStateOf(true) }
    LaunchedEffect(showResumeDialog) {
        if (showResumeDialog) dialogMusicEnabled = uiState.music.enabled
    }

    // Bottom sheet «Просмотреть выбранное» — сетка выделенных фото, где можно
    // быстро снять выделение или удалить отдельные кадры.
    var showSelectedSheet by remember { mutableStateOf(false) }

    // Тап по плитке музыки открывает выбор источника: один трек или папка.
    var showMusicSheet by remember { mutableStateOf(false) }

    // При каждом возврате на этот экран (в т.ч. после выхода из слайд-шоу)
    // перечитываем сохранённую сессию — иначе canResume остаётся устаревшим
    // и диалог «Продолжить/Заново» не появляется.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshResumeState() }

    val deleteSelected: () -> Unit = {
        selectedUris.mapNotNull { savedKey ->
            uiState.images.firstOrNull { it.toString() == savedKey }
        }.let { viewModel.removeImages(it) }
        selectedUris = emptySet()
    }

    val gridState = rememberLazyGridState()

    // Системная кнопка «назад» на главном экране должна закрывать приложение.
    // Без этого NavHost перехватывает Back и Activity остаётся на белом экране.
    BackHandler {
        activity?.finish()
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
                                    isWide = isWide,
                                    musicConfig = uiState.music,
                                    musicBusy = uiState.musicBusy,
                                    onPickMusic = { showMusicSheet = true },
                                    onClearMusic = { viewModel.clearMusic() }
                                )
                                if (uiState.images.isNotEmpty()) {
                                    ManagePanel(
                                        selectedCount = selectedUris.size,
                                        totalCount = uiState.images.size,
                                        deleteSelected = deleteSelected,
                                        clearSelection = { selectedUris = emptySet() },
                                        deleteAll = {
                                            viewModel.clearAll()
                                            selectedUris = emptySet()
                                        },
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
                            onTap = {
                                selectedUris = if (selected) selectedUris - uri.toString()
                                else selectedUris + uri.toString()
                            },
                            onRemove = {
                                viewModel.removeImage(uri)
                                selectedUris = selectedUris - uri.toString()
                            }
                        )
                    }
                }
            }

            // Кнопка «Запустить» — компактная пилюля, позиция настраивается.
            val startAlignment = when (uiState.startButtonPosition) {
                StartButtonPosition.LEFT -> Alignment.BottomStart
                StartButtonPosition.CENTER -> Alignment.BottomCenter
                StartButtonPosition.RIGHT -> Alignment.BottomEnd
            }
            Button(
                onClick = {
                    if (uiState.canResume) showResumeDialog = true
                    else onStartSlideshow(false, uiState.music.enabled)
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
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showResumeDialog = false
                    onStartSlideshow(true, dialogMusicEnabled)
                }) { Text(stringResource(R.string.resume_continue)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showResumeDialog = false
                    onStartSlideshow(false, dialogMusicEnabled)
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
            }
        }
    }

    // Ошибка выбора музыки: неподдерживаемый формат, пустая папка, нет места.
    uiState.musicError?.let { message ->
        AlertDialog(
            onDismissRequest = { viewModel.clearMusicError() },
            title = { Text(stringResource(R.string.music_error_title)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { viewModel.clearMusicError() }) {
                    Text(stringResource(R.string.action_ok))
                }
            }
        )
    }

    // Bottom sheet «Просмотреть выбранное»: сетка выделенных фото. Тап по фото
    // снимает с него выделение (не удаляет), крестик — удаляет из набора.
    // Закрывается сам, когда выделенных не осталось.
    val selectedImages = uiState.images.filter { it.toString() in selectedUris }
    if (showSelectedSheet) {
        if (selectedImages.isEmpty()) {
            showSelectedSheet = false
        } else {
            ModalBottomSheet(
                onDismissRequest = { showSelectedSheet = false },
                // На широких экранах (планшет) Material3 по умолчанию ограничивает
                // sheet 640.dp — окно «Просмотреть выбранное» выходит узкой полосой.
                // Растягиваем на всю ширину окна.
                sheetMaxWidth = if (isWide) Dp.Infinity else Dp.Unspecified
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
                                    onTap = {
                                        selectedUris = selectedUris - uri.toString()
                                    },
                                    onRemove = {
                                        viewModel.removeImage(uri)
                                        selectedUris = selectedUris - uri.toString()
                                    }
                                )
                            }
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

@Composable
private fun PickerRow(
    photoPicker: androidx.activity.result.ActivityResultLauncher<PickVisualMediaRequest>,
    usbPicker: androidx.activity.result.ActivityResultLauncher<android.net.Uri?>,
    isWide: Boolean,
    musicConfig: MusicConfig,
    musicBusy: Boolean,
    onPickMusic: () -> Unit,
    onClearMusic: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isWide) 176.dp else 164.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedButton(
            onClick = {
                photoPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            shape = RoundedCornerShape(24.dp)
        ) {
            PickerButtonContent(
                icon = { Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(38.dp)) },
                label = stringResource(R.string.selection_gallery),
                hint = stringResource(R.string.selection_gallery_hint),
                vertical = !isWide
            )
        }
        OutlinedButton(
            onClick = { usbPicker.launch(null) },
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            shape = RoundedCornerShape(24.dp)
        ) {
            PickerButtonContent(
                icon = { Icon(Icons.Filled.Usb, contentDescription = null, modifier = Modifier.size(38.dp)) },
                label = stringResource(R.string.selection_usb),
                hint = stringResource(R.string.selection_usb_hint),
                vertical = !isWide
            )
        }
        // Третья плитка. Крестик поверх кнопки убирает трек, не открывая SAF.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            OutlinedButton(
                onClick = onPickMusic,
                enabled = !musicBusy,
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(24.dp)
            ) {
                MusicPickerContent(config = musicConfig, isWide = isWide, busy = musicBusy)
            }
            if (musicConfig.hasMusic && !musicBusy) {
                IconButton(
                    onClick = onClearMusic,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(32.dp)
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = stringResource(R.string.selection_music_clear),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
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
private fun MusicPickerContent(config: MusicConfig, isWide: Boolean, busy: Boolean = false) {
    val label = stringResource(R.string.selection_music)
    val hint = when {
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
    if (isWide) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.MusicNote,
                contentDescription = null,
                modifier = Modifier.size(32.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(
                    hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    } else {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                Icons.Filled.MusicNote,
                contentDescription = null,
                modifier = Modifier.size(30.dp)
            )
            Spacer(Modifier.height(8.dp))
            Text(
                label,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(2.dp))
            Text(
                hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.heightIn(min = 20.dp)
            )
        }
    }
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
    icon: @Composable () -> Unit,
    label: String,
    hint: String,
    vertical: Boolean
) {
    if (vertical) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            icon()
            Spacer(Modifier.height(8.dp))
            Text(label, style = MaterialTheme.typography.titleLarge, maxLines = 1)
            Spacer(Modifier.height(2.dp))
            // Фиксированная зона подсказки (одна строка) — иконка и заголовок в обеих
            // кнопках встают на одинаковую высоту, контент симметричен.
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Visible,
                modifier = Modifier.heightIn(min = 20.dp)
            )
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            icon()
            Spacer(Modifier.width(12.dp))
            Column {
                Text(label, style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Visible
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
            .memoryCacheKey("$uri#preview")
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
            .clickable { onTap() }
    ) {
        AsyncImage(
            model = request,
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .clip(shape),
            contentScale = ContentScale.Crop,
            // ДИАГНОСТИКА (временно, убрать перед публикацией): почему плитка
            // не отрисовалась. URI/имя файла не логируем.
            onError = {
                val err = it.result.throwable
                Log.w("Selection", "Preview decode failed: ${err.javaClass.simpleName}: ${err.message}")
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
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(32.dp)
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
