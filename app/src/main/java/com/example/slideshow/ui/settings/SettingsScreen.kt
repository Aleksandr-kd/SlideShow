package com.example.slideshow.ui.settings

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.FormatAlignRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.BlurLinear
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.FormatAlignCenter
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.SettingsBrightness
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SlowMotionVideo
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.slideshow.R
import com.example.slideshow.data.SettingsRepository
import com.example.slideshow.license.LicenseState
import com.example.slideshow.model.PlayOrder
import com.example.slideshow.model.SpeedPolicy
import com.example.slideshow.model.StartButtonPosition
import com.example.slideshow.model.ThemeMode
import com.example.slideshow.model.TransitionMode
import com.example.slideshow.model.TransitionSpeed
import kotlin.math.roundToInt

// FE-M4/FE-M5: пресеты и границы — из SpeedPolicy, подписи — из resources.
private val speedOptions = SpeedPolicy.PRESETS_MS

// Индекс ближайшего пресета для позиции ползунка.
private fun speedIndex(speedMs: Long): Int = SpeedPolicy.presetIndex(speedMs)

// Иконка перехода: по одной на каждый режим (без перехода / плавно / сдвиг / масштаб / флип).
private fun transitionIcon(mode: TransitionMode): ImageVector = when (mode) {
    TransitionMode.NONE -> Icons.Filled.Image
    TransitionMode.CROSSFADE -> Icons.Filled.BlurLinear
    TransitionMode.SLIDE -> Icons.AutoMirrored.Filled.ArrowForward
    TransitionMode.ZOOM -> Icons.Filled.ZoomIn
    TransitionMode.FLIP -> Icons.Filled.Flip
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val licenseState by viewModel.licenseState.collectAsStateWithLifecycle()
    val autostartAvailable = licenseState is LicenseState.Pro ||
        licenseState is LicenseState.Grandfathered
    // Когда Pro не действует (демо/триал), сбрасываем сохранённый автозапуск:
    // после возврата Pro переключатель не должен оказаться включённым сам собой.
    LaunchedEffect(autostartAvailable, settings.autostartEnabled) {
        if (!autostartAvailable && settings.autostartEnabled) {
            viewModel.setAutostartEnabled(false)
        }
    }
    val context = LocalContext.current
    val notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
    val fullScreenAllowed = if (Build.VERSION.SDK_INT >= 34) {
        context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true
    } else {
        true
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    var overlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    // Разрешение выдают в системных настройках: обновляем признак при возврате.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        overlayGranted = Settings.canDrawOverlays(context)
    }

    val scrollState = rememberScrollState()
    var interfaceExpanded by rememberSaveable { mutableStateOf(false) }
    // Флаг «нужен скролл к раскрытой секции». Включается по тапу и сбрасывается
    // после того, как Android измерит выросший контент и обновит maxValue.
    var scrollToInterface by remember { mutableStateOf(false) }

    LaunchedEffect(scrollToInterface, scrollState.maxValue) {
        if (scrollToInterface && scrollState.maxValue > 0) {
            scrollState.animateScrollTo(scrollState.maxValue)
            scrollToInterface = false
        }
    }

    // FE-M12: ручной ввод «Времени показа». Состояние поднято на уровень экрана,
    // чтобы уход по «Назад» (в т.ч. системный) применял введённое значение,
    // а не молча его терял.
    var editingSpeed by remember { mutableStateOf(false) }
    var speedInput by remember(settings.speedMs) {
        mutableStateOf(((settings.speedMs / 1000L).coerceAtLeast(2)).toString())
    }
    // Баг Redmi 8 (MIUI): при открытии клавиатуры окно кратко теряет фокус,
    // onFocusChanged приходил с isFocused=false и закрывал поле сразу после
    // тапа — «появилось и исчезло». Поэтому по потере фокуса НЕ коммитим:
    // значение применяется по IME Done, слайдеру и при уходе с экрана.
    val speedFocusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val displaySeconds = (settings.speedMs / 1000L).coerceIn(2L, 999L)

    fun commitSpeed() {
        // Минимум 2 с (и в ручном вводе): «1» → 2, «002» → 2. Ведущие нули
        // нормализуются в sec.toString(). Больше максимума — тоже зажимаем.
        val sec = speedInput.toLongOrNull()
            ?.coerceIn(SpeedPolicy.MIN_MS / 1000L, 999L)
            ?: displaySeconds
        viewModel.setSpeed(sec * 1000L)
        speedInput = sec.toString()
        editingSpeed = false
    }

    // Применяем ввод при уходе с экрана: иначе «7» терялось, если не нажать
    // IME Done. Коммит идёт ДО popBackStack (ViewModel ещё жива и запись
    // стартует), onDispose страхует системный BACK. BackHandler не используем:
    // он перехватил бы BACK раньше IME и выкидывал с экрана вместо скрытия
    // клавиатуры.
    val commitAndLeave = {
        if (editingSpeed) commitSpeed()
        onBack()
    }
    val commitOnLeave by rememberUpdatedState {
        if (editingSpeed) commitSpeed()
    }
    DisposableEffect(Unit) {
        onDispose { commitOnLeave() }
    }

    LaunchedEffect(editingSpeed) {
        if (editingSpeed) speedFocusRequester.requestFocus()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = commitAndLeave) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.settings_back))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Pro-фича: автозапуск при включении устройства (блок 61).
            SettingsSection(stringResource(R.string.settings_autostart)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SettingIcon(Icons.Filled.PowerSettingsNew, active = autostartAvailable)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.settings_autostart_title),
                            style = MaterialTheme.typography.bodyLarge
                        )
                        Text(
                            stringResource(R.string.settings_autostart_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        // В демо/триале фича недоступна: не показываем сохранённое
                        // «включено» — переключатель должен выглядеть выключенным.
                        checked = autostartAvailable && settings.autostartEnabled,
                        onCheckedChange = { enabled ->
                            viewModel.setAutostartEnabled(enabled)
                            if (enabled && Build.VERSION.SDK_INT >= 33 &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        enabled = autostartAvailable
                    )
                }
                if (!autostartAvailable) {
                    Text(
                        text = stringResource(R.string.settings_autostart_pro),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Text(
                        text = stringResource(R.string.settings_autostart_miui),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!notificationsEnabled) {
                        Text(
                            text = stringResource(R.string.settings_autostart_notifications),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        TextButton(onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }
                            )
                        }) {
                            Text(stringResource(R.string.settings_autostart_open_settings))
                        }
                    }
                    if (!fullScreenAllowed) {
                        Text(
                            text = stringResource(R.string.settings_autostart_fullscreen),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        TextButton(onClick = {
                            val intent = if (Build.VERSION.SDK_INT >= 34) {
                                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                            } else {
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                            }
                            runCatching { context.startActivity(intent) }
                        }) {
                            Text(stringResource(R.string.settings_autostart_open_settings))
                        }
                    }
                    if (!overlayGranted) {
                        Text(
                            text = stringResource(R.string.settings_autostart_overlay),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        TextButton(onClick = {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                            }
                        }) {
                            Text(stringResource(R.string.settings_autostart_overlay_button))
                        }
                    }
                }
            }

            // Скорость показа — слайдер + ручной ввод (до 3 цифр, сек).
            SettingsCard {
                var sliderIndex by remember(settings.speedMs) {
                    mutableFloatStateOf(speedIndex(settings.speedMs).toFloat())
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SettingIcon(Icons.Filled.Speed, active = true)
                    Text(
                        stringResource(R.string.settings_speed),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    if (editingSpeed) {
                        OutlinedTextField(
                            value = speedInput,
                            onValueChange = { input ->
                                val digits = input.filter { it.isDigit() }.take(3)
                                speedInput = digits
                            },
                            singleLine = true,
                            trailingIcon = {
                                Icon(
                                    Icons.Filled.Edit,
                                    contentDescription = stringResource(R.string.settings_speed_edit)
                                )
                            },
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done
                            ),
                            keyboardActions = KeyboardActions(onDone = {
                                commitSpeed()
                                focusManager.clearFocus()
                            }),
                            suffix = {
                                Text(stringResource(R.string.settings_speed_unit))
                            },
                            modifier = Modifier
                                .width(160.dp)
                                .focusRequester(speedFocusRequester)
                        )
                    } else {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable { editingSpeed = true }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Edit,
                                    contentDescription = stringResource(R.string.settings_speed_edit),
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(
                                        R.string.settings_speed_seconds,
                                        displaySeconds.toInt()
                                    ),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    }
                }
                SpeedSlider(
                    value = sliderIndex,
                    onValueChange = { sliderIndex = it },
                    onValueChangeFinished = {
                        val idx = sliderIndex.roundToInt().coerceIn(0, speedOptions.lastIndex)
                        val ms = speedOptions[idx]
                        viewModel.setSpeed(ms)
                        speedInput = (ms / 1000L).toString()
                        editingSpeed = false
                    },
                    valueCount = speedOptions.size,
                    // Ручное значение вне пресетов — кружок на шкале не рисуем,
                    // иначе он показывал «10» при введённых «11».
                    exactMatch = SpeedPolicy.isPreset(settings.speedMs),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    speedOptions.forEach { ms ->
                        val seconds = (ms / 1000L).toInt()
                        Text(
                            text = stringResource(
                                R.string.settings_speed_seconds,
                                seconds
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            textAlign = TextAlign.Center,
                            // FE-M5: подсвечиваем пресет только если сохранено
                            // ровно пресетное значение, а не «ближайшее» к нему.
                            color = if (settings.speedMs == ms && SpeedPolicy.isPreset(ms))
                                MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Скорость перехода — применяется только к анимации смены кадра,
            // поэтому стоит отдельно от «Времени показа».
            SettingsSection(stringResource(R.string.settings_transition_speed)) {
                TransitionSpeed.entries.forEachIndexed { index, speed ->
                    if (index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                    }
                    SettingsRadioRow(
                        label = when (speed) {
                            TransitionSpeed.SLOW -> stringResource(R.string.settings_transition_speed_slow)
                            TransitionSpeed.MEDIUM -> stringResource(R.string.settings_transition_speed_medium)
                            TransitionSpeed.FAST -> stringResource(R.string.settings_transition_speed_fast)
                        },
                        icon = when (speed) {
                            TransitionSpeed.SLOW -> Icons.Filled.SlowMotionVideo
                            TransitionSpeed.MEDIUM -> Icons.Filled.Speed
                            TransitionSpeed.FAST -> Icons.Filled.Bolt
                        },
                        selected = settings.transitionSpeed == speed
                    ) { viewModel.setTransitionSpeed(speed) }
                }
            }

            // Порядок показа.
            SettingsSection(stringResource(R.string.settings_play_order)) {
                SettingsRadioRow(
                    label = stringResource(R.string.settings_order_sequential),
                    icon = Icons.AutoMirrored.Filled.List,
                    selected = settings.playOrder == PlayOrder.SEQUENTIAL
                ) { viewModel.setPlayOrder(PlayOrder.SEQUENTIAL) }
                HorizontalDivider(
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.outlineVariant
                )
                SettingsRadioRow(
                    label = stringResource(R.string.settings_order_shuffle),
                    icon = Icons.Filled.Shuffle,
                    selected = settings.playOrder == PlayOrder.SHUFFLE
                ) { viewModel.setPlayOrder(PlayOrder.SHUFFLE) }
            }

            // Переходы.
            SettingsSection(stringResource(R.string.settings_transitions)) {
                TransitionMode.entries.forEachIndexed { index, mode ->
                    if (index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                    }
                    SettingsRadioRow(
                        label = when (mode) {
                            TransitionMode.NONE -> stringResource(R.string.settings_transition_none)
                            TransitionMode.CROSSFADE -> stringResource(R.string.settings_transition_crossfade)
                            TransitionMode.SLIDE -> stringResource(R.string.settings_transition_slide)
                            TransitionMode.ZOOM -> stringResource(R.string.settings_transition_zoom)
                            TransitionMode.FLIP -> stringResource(R.string.settings_transition_flip)
                        },
                        icon = transitionIcon(mode),
                        selected = settings.transition == mode
                    ) { viewModel.setTransition(mode) }
                }
            }

            // Настройки интерфейса — свёрнутая секция внизу.
            SettingsCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            interfaceExpanded = !interfaceExpanded
                            if (interfaceExpanded) scrollToInterface = true
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SettingIcon(Icons.Filled.Tune, active = interfaceExpanded)
                    Text(
                        stringResource(R.string.settings_interface),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (interfaceExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                AnimatedVisibility(visible = interfaceExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        // Тема
                        Text(
                            stringResource(R.string.settings_theme),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                        )
                        ThemeMode.entries.forEachIndexed { index, mode ->
                            if (index > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = MaterialTheme.colorScheme.outlineVariant
                                )
                            }
                            SettingsRadioRow(
                                label = when (mode) {
                                    ThemeMode.SYSTEM -> stringResource(R.string.settings_theme_system)
                                    ThemeMode.LIGHT -> stringResource(R.string.settings_theme_light)
                                    ThemeMode.DARK -> stringResource(R.string.settings_theme_dark)
                                },
                                icon = when (mode) {
                                    ThemeMode.SYSTEM -> Icons.Filled.SettingsBrightness
                                    ThemeMode.LIGHT -> Icons.Filled.WbSunny
                                    ThemeMode.DARK -> Icons.Filled.NightsStay
                                },
                                selected = settings.theme == mode
                            ) { viewModel.setTheme(mode) }
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                        // Позиция кнопки «Запустить»
                        Text(
                            stringResource(R.string.settings_start_button),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                        )
                        StartButtonPosition.entries.forEachIndexed { index, pos ->
                            if (index > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = MaterialTheme.colorScheme.outlineVariant
                                )
                            }
                            SettingsRadioRow(
                                label = when (pos) {
                                    StartButtonPosition.LEFT -> stringResource(R.string.settings_start_button_left)
                                    StartButtonPosition.CENTER -> stringResource(R.string.settings_start_button_center)
                                    StartButtonPosition.RIGHT -> stringResource(R.string.settings_start_button_right)
                                },
                                icon = when (pos) {
                                    StartButtonPosition.LEFT -> Icons.AutoMirrored.Filled.FormatAlignLeft
                                    StartButtonPosition.CENTER -> Icons.Filled.FormatAlignCenter
                                    StartButtonPosition.RIGHT -> Icons.AutoMirrored.Filled.FormatAlignRight
                                },
                                selected = settings.startButtonPosition == pos
                            ) { viewModel.setStartButtonPosition(pos) }
                        }
                    }
                }
            }
        }
    }
}

// Карточка-секция: заголовок сверху, контент — в общей карточке.
@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp)
        )
        SettingsCard(content = content)
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            content()
        }
    }
}

// Строка-опция с иконкой в кружке и radio-индикатором справа.
// Выбранная строка подсвечена фиолетовой иконкой (primaryContainer).
@Composable
private fun SettingsRadioRow(
    label: String,
    icon: ImageVector?,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton
            )
            .padding(vertical = 10.dp)
    ) {
        if (icon != null) {
            SettingIcon(icon = icon, active = selected)
            Spacer(Modifier.width(12.dp))
        }
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f)
        )
        RadioButton(selected = selected, onClick = null)
    }
}

// Круглая плашка-иконка: активная — фиолетовая (primaryContainer), иначе нейтральная.
@Composable
private fun SettingIcon(icon: ImageVector, active: Boolean) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (active) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                   else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(8.dp)
                .size(20.dp)
        )
    }
}

// Кастомный слайдер скорости — круглый ползунок, сплошной трек и точки-разделители,
// как в системных настройках Android. value — float-индекс выбранного значения.
// Трек, точки и ползунок позиционируются по долям ширины (2i+1)/(2n), что совпадает
// с центрами подписей значений под слайдером.
private fun speedIndexFromX(x: Float, widthPx: Float, valueCount: Int): Float {
    if (widthPx <= 0f || valueCount <= 1) return 0f
    val step = valueCount - 1
    val f = (x / widthPx).coerceIn(0f, 1f)
    val i = (f * valueCount - 0.5f).roundToInt()
    return i.toFloat().coerceIn(0f, step.toFloat())
}

@Composable
private fun SpeedSlider(
    value: Float,
    valueCount: Int,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
    // Сохранённое значение совпадает с одним из делений шкалы. Если нет (ручной
    // ввод вроде «11 с»), ползунок не рисуем: иначе он «прилипал» к ближайшему
    // пресету (10 с), и на экране было два разных значения — 11 в поле и 10
    // под кружком.
    exactMatch: Boolean = true
) {
    // Пока пользователь тянет/тапает, ползунок ведём за пальцем независимо от
    // exactMatch: иначе он «телепортировался» бы только после отпускания.
    var dragging by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val sliderDescription = stringResource(R.string.settings_speed)
    // FE-H1: тап и драг — два независимых gesture-цикла. detectTapGestures
    // внутри awaitEachGesture никогда не возвращает управление, поэтому второй
    // детектор в том же pointerInput не регистрировался и драг не работал.
    BoxWithConstraints(
        modifier = modifier
            .height(40.dp)
            // FE-M8: слайдер озвучивает значение и диапазон для TalkBack.
            .progressSemantics(
                value = value,
                valueRange = 0f..(valueCount - 1).coerceAtLeast(1).toFloat(),
                steps = (valueCount - 2).coerceAtLeast(0)
            )
            .semantics { contentDescription = sliderDescription }
            .pointerInput(valueCount) {
                detectTapGestures { offset ->
                    dragging = true
                    onValueChange(speedIndexFromX(offset.x, size.width.toFloat(), valueCount))
                    onValueChangeFinished()
                    dragging = false
                }
            }
            .pointerInput(valueCount) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        onValueChange(speedIndexFromX(offset.x, size.width.toFloat(), valueCount))
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        onValueChange(speedIndexFromX(change.position.x, size.width.toFloat(), valueCount))
                    },
                    onDragEnd = {
                        dragging = false
                        onValueChangeFinished()
                    },
                    onDragCancel = {
                        dragging = false
                        onValueChangeFinished()
                    }
                )
            }
    ) {
        val thumbRadius = 12.dp
        val density = LocalDensity.current
        val thumbPx = with(density) { thumbRadius.toPx() }
        val trackHeightPx = with(density) { 4.dp.toPx() }
        val tickRadiusPx = with(density) { 3.dp.toPx() }
        val step = valueCount - 1
        val index = value.roundToInt().coerceIn(0, step)

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
        ) {
            val y = size.height / 2f
            val n = valueCount.toFloat()
            val startX = size.width * (0.5f / n)
            val endX = size.width * (1f - 0.5f / n)
            val positions = (0..step).map { i ->
                size.width * ((i + 0.5f) / n)
            }
            val thumbX = positions[index]
            // Ручное значение вне пресетов: ползунок скрыт, чтобы не показывать
            // два разных числа одновременно. Во время жеста ведём его за пальцем.
            val showThumb = exactMatch || dragging

            // Неактивная часть трека.
            drawRoundRect(
                color = colors.surfaceContainerHighest,
                topLeft = Offset(startX, y - trackHeightPx / 2f),
                size = Size(endX - startX, trackHeightPx),
                cornerRadius = CornerRadius(trackHeightPx / 2f)
            )
            // Активная часть трека — тянется до ползунка (или до начала, если
            // ползунок скрыт).
            if (showThumb) {
                drawRoundRect(
                    color = colors.primary,
                    topLeft = Offset(startX, y - trackHeightPx / 2f),
                    size = Size((thumbX - startX).coerceAtLeast(trackHeightPx), trackHeightPx),
                    cornerRadius = CornerRadius(trackHeightPx / 2f)
                )
            }
            // Точки-разделители: на них становится кружок.
            positions.forEachIndexed { i, x ->
                drawCircle(
                    color = if (showThumb && i == index) colors.primary else colors.outlineVariant,
                    radius = tickRadiusPx,
                    center = Offset(x, y)
                )
            }
            // Круглый ползунок.
            if (showThumb) {
                drawCircle(
                    color = colors.primary,
                    radius = thumbPx,
                    center = Offset(thumbX, y)
                )
            }
        }
    }
}