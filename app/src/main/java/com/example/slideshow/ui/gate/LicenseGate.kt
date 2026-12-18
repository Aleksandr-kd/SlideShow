package com.example.slideshow.ui.gate

import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.slideshow.R
import com.example.slideshow.data.SettingsRepository
import com.example.slideshow.license.ClockGuard
import com.example.slideshow.license.Grandfathering
import com.example.slideshow.license.InstallInfo
import com.example.slideshow.license.LicenseApi
import com.example.slideshow.license.LicenseRepository
import com.example.slideshow.license.LicenseState
import com.example.slideshow.license.NetworkGate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface GateBlock {
    data object NoInternet : GateBlock
    data object ClockMismatch : GateBlock
    data object TrialFailed : GateBlock
    data class TrialWelcome(val untilMs: Long) : GateBlock
}

/**
 * Гейт первого запуска, защита от отката часов и старт триала
 * (блоки 56.3–56.5, 58.1).
 *
 * - Grandfathered-пользователи проходят сразу: ни гейта, ни сверки часов,
 *   ни триала.
 * - Pro-пользователи не запускают триал заново.
 * - Остальные при первом запуске должны получить реальный ответ `/ping`
 *   (флаг в DataStore, один раз); без сети показываем экран «Нужен интернет»
 *   с кнопкой «Повторить», приложение дальше не пускаем.
 * - Перед допуском и при каждом возврате в foreground проверяются часы
 *   (допуск 10 минут, блок 62.8); при расхождении нужна сверка `/time`,
 *   без сети — экран «Проверьте дату».
 * - Затем один раз вызывается `POST /trial/start`; при успехе показываем
 *   экран «У вас версия Pro на 14 дней» с датой окончания (58.1).
 * - Первая проверка показывается иконкой приложения без текста про сеть;
 *   после «Повторить» на экране ошибки — «Проверяю подключение…» (56.3).
 */
@Composable
fun LicenseGate(
    installInfo: InstallInfo,
    settingsRepository: SettingsRepository,
    licenseRepository: LicenseRepository,
    licenseApi: LicenseApi,
    content: @Composable () -> Unit
) {
    val grandfathered = remember(installInfo) { Grandfathering.isGrandfathered(installInfo) }
    if (grandfathered) {
        content()
        return
    }

    val scope = rememberCoroutineScope()
    // allowed=true, пока проверка не провалилась; при повторной проверке по
    // ON_RESUME контент не мигает экраном загрузки, если всё в порядке.
    // На повторных запусках (сетевой гейт уже пройден) контент показываем
    // сразу, без экрана проверки. Проверка часов/лицензии идёт параллельно и
    // при проблеме заменит контент экраном ошибки.
    var allowed by remember { mutableStateOf(settingsRepository.isNetworkGatePassedFast()) }
    var block by remember { mutableStateOf<GateBlock?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var resumeTick by remember { mutableIntStateOf(0) }
    // «Продолжить в демо» с экрана сбитых часов: работаем в демо до перезапуска
    // процесса. При возврате в приложение всё равно проверяем часы — если их
    // исправили, возвращаем обычный режим (Pro/триал).
    var demoBypass by remember { mutableStateOf(false) }
    // Первый показ — только иконка приложения. После «Повторить» на экране
    // ошибки показываем «Проверяю подключение…», чтобы было понятно, что идёт
    // повторная попытка.
    var showCheckingText by remember { mutableStateOf(false) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumeTick += 1 }

    LaunchedEffect(resumeTick, retry) {
        if (demoBypass) {
            // В демо следим только за часами: исправили дату — снимаем демо и
            // запускаем полную проверку лицензии.
            val clock = withContext(Dispatchers.IO) {
                ClockGuard.ensureClockIsTrusted(settingsRepository, licenseApi)
            }
            if (clock.status == ClockGuard.Status.OK) {
                licenseRepository.setTrustedNow(clock.nowMs)
                licenseRepository.setForceDemo(false)
                demoBypass = false
                retry += 1
            }
            return@LaunchedEffect
        }
        val nextBlock = withContext(Dispatchers.IO) {
            evaluateGate(settingsRepository, licenseRepository, licenseApi)
        }
        if (nextBlock == null) {
            allowed = true
            block = null
        } else {
            block = nextBlock
        }
    }

    if (allowed && block == null) {
        content()
    } else {
        when (val current = block) {
            null -> if (showCheckingText) {
                GateStatusScreen(
                    title = stringResource(R.string.gate_checking),
                    message = null,
                    progress = true
                )
            } else {
                GateSplash()
            }
            GateBlock.NoInternet -> GateStatusScreen(
                title = stringResource(R.string.gate_no_internet_title),
                message = stringResource(R.string.gate_no_internet_message),
                progress = false,
                onRetry = {
                    showCheckingText = true
                    block = null
                    retry += 1
                }
            )
            GateBlock.ClockMismatch -> GateStatusScreen(
                title = stringResource(R.string.gate_clock_title),
                message = stringResource(R.string.gate_clock_message),
                progress = false,
                onRetry = {
                    showCheckingText = true
                    block = null
                    retry += 1
                },
                secondaryText = stringResource(R.string.gate_clock_demo),
                onSecondary = {
                    licenseRepository.setForceDemo(true, byClock = true)
                    demoBypass = true
                    allowed = true
                    block = null
                }
            )
            GateBlock.TrialFailed -> GateStatusScreen(
                title = stringResource(R.string.trial_failed_title),
                message = stringResource(R.string.trial_failed_message),
                progress = false,
                onRetry = {
                    showCheckingText = true
                    block = null
                    retry += 1
                }
            )
            is GateBlock.TrialWelcome -> GateStatusScreen(
                title = stringResource(R.string.trial_welcome_title),
                message = stringResource(
                    R.string.trial_welcome_message,
                    formatDate(current.untilMs)
                ),
                progress = false,
                buttonText = stringResource(R.string.trial_welcome_continue),
                onRetry = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            settingsRepository.setTrialWelcomeShown()
                        }
                        allowed = true
                        block = null
                    }
                }
            )
        }
    }
}

private suspend fun evaluateGate(
    settingsRepository: SettingsRepository,
    licenseRepository: LicenseRepository,
    licenseApi: LicenseApi
): GateBlock? {
    // Grandfathered не проходят сверку часов (56.5).
    val preClock = licenseRepository.currentState()
    if (preClock is LicenseState.Grandfathered) return null

    // Первый запуск после установки: сеть нужна для /ping, /entitlement и
    // /trial/start. Дальше запуск локальный, кроме сверки часов через /time.
    val firstRun = !settingsRepository.isNetworkGatePassed()
    // /ping делаем до сверки часов: иначе при отсутствии сети первый запуск
    // ждал бы два таймаута подряд (/time и /ping). Сохранённый локально Pro
    // сеть не требует.
    val needNetwork = firstRun && preClock !is LicenseState.Pro
    if (needNetwork && !NetworkGate.isReachable(licenseApi)) return GateBlock.NoInternet

    // Доверенное время: серверное время + монотонные часы (62.8).
    val clock = ClockGuard.ensureClockIsTrusted(settingsRepository, licenseApi)
    licenseRepository.setTrustedNow(clock.nowMs)
    if (clock.status == ClockGuard.Status.CLOCK_MISMATCH) return GateBlock.ClockMismatch

    val current = licenseRepository.currentState()
    if (current is LicenseState.Pro) {
        // Полноценный отзыв (57.8): раз в сутки проверяем, не отозван ли заказ
        // (возврат средств). При недоступности сети Pro сохраняется.
        licenseRepository.checkRevocationIfStale(clock.nowMs)
        if (licenseRepository.currentState() is LicenseState.Pro) return null
    }

    if (needNetwork) settingsRepository.setNetworkGatePassed()

    // Авто-восстановление после переустановки: если на этот dev уже была
    // активация оплаченного заказа, Pro включится без ввода номера заказа.
    // Заодно импортируем «Мои покупки» (сервер знает заказы по dev).
    if (firstRun && licenseRepository.restoreFromServer()) return null

    if (!licenseRepository.startTrialIfNeeded()) return GateBlock.TrialFailed
    licenseRepository.refresh()
    val trial = settingsRepository.getTrialInfo() ?: return null
    val now = clock.nowMs
    if (now < trial.until && !settingsRepository.isTrialWelcomeShown()) {
        return GateBlock.TrialWelcome(trial.until)
    }
    return null
}

private fun formatDate(epochMs: Long): String =
    SimpleDateFormat("dd.MM.yyyy", Locale("ru")).format(Date(epochMs))

/**
 * Экран первой проверки: иконка приложения и индикатор, без упоминания сети.
 * Пользователь не должен видеть технические детали, если всё идёт нормально.
 */
@Composable
private fun GateSplash() {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // R.drawable.ic_launcher_light — растровый PNG с белым фоном,
            // как иконка на рабочем столе. painterResource не умеет adaptive
            // icon XML (R.mipmap.ic_launcher) и падал с IllegalArgumentException.
            Image(
                painter = painterResource(R.drawable.ic_launcher_light),
                contentDescription = null,
                modifier = Modifier
                    .size(96.dp)
                    .clip(RoundedCornerShape(22.dp))
            )
            Spacer(Modifier.height(24.dp))
            CircularProgressIndicator(modifier = Modifier.size(36.dp))
        }
    }
}

@Composable
private fun GateStatusScreen(
    title: String,
    message: String?,
    progress: Boolean = false,
    buttonText: String? = null,
    onRetry: (() -> Unit)? = null,
    secondaryText: String? = null,
    onSecondary: (() -> Unit)? = null
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (progress) {
                CircularProgressIndicator(modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(20.dp))
            }
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center
            )
            if (!message.isNullOrEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            if (onRetry != null) {
                Spacer(Modifier.height(28.dp))
                Button(
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(buttonText ?: stringResource(R.string.gate_retry))
                }
            }
            if (secondaryText != null && onSecondary != null) {
                Spacer(Modifier.height(4.dp))
                TextButton(onClick = onSecondary) {
                    Text(secondaryText)
                }
            }
        }
    }
}
