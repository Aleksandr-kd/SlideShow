package com.example.slideshow.ui.gate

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.example.slideshow.license.NetworkGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class GateOutcome { PASSED, NO_INTERNET, CLOCK_ROLLBACK }

private enum class GateBlock { NO_INTERNET, CLOCK_ROLLBACK }

/**
 * Гейт первого запуска и защита от отката часов (блоки 56.3–56.5).
 *
 * - Grandfathered-пользователи проходят сразу: ни гейта, ни сверки часов.
 * - Остальные при первом запуске должны получить реальный ответ `/ping`
 *   (флаг в DataStore, один раз); без сети показываем экран «Нужен интернет»
 *   с кнопкой «Повторить», приложение дальше не пускаем.
 * - Перед допуском и при каждом возврате в foreground проверяется откат часов;
 *   при откате > суток нужна сверка `/time`, без сети — экран «Проверьте дату».
 */
@Composable
fun LicenseGate(
    installInfo: InstallInfo,
    settingsRepository: SettingsRepository,
    licenseApi: LicenseApi,
    content: @Composable () -> Unit
) {
    val grandfathered = remember(installInfo) { Grandfathering.isGrandfathered(installInfo) }
    if (grandfathered) {
        content()
        return
    }

    // allowed=true, пока проверка не провалилась; при повторной проверке по
    // ON_RESUME контент не мигает экраном загрузки, если всё в порядке.
    var allowed by remember { mutableStateOf(false) }
    var block by remember { mutableStateOf<GateBlock?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var resumeTick by remember { mutableIntStateOf(0) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumeTick += 1 }

    LaunchedEffect(resumeTick, retry) {
        val outcome = withContext(Dispatchers.IO) {
            evaluateGate(settingsRepository, licenseApi)
        }
        when (outcome) {
            GateOutcome.PASSED -> {
                allowed = true
                block = null
            }
            GateOutcome.NO_INTERNET -> {
                block = GateBlock.NO_INTERNET
            }
            GateOutcome.CLOCK_ROLLBACK -> {
                block = GateBlock.CLOCK_ROLLBACK
            }
        }
    }

    if (allowed && block == null) {
        content()
    } else {
        when (block) {
            null -> GateStatusScreen(
                title = stringResource(R.string.gate_checking),
                message = null,
                progress = true
            )
            GateBlock.NO_INTERNET -> GateStatusScreen(
                title = stringResource(R.string.gate_no_internet_title),
                message = stringResource(R.string.gate_no_internet_message),
                progress = false,
                onRetry = { block = null; retry += 1 }
            )
            GateBlock.CLOCK_ROLLBACK -> GateStatusScreen(
                title = stringResource(R.string.gate_clock_title),
                message = stringResource(R.string.gate_clock_message),
                progress = false,
                onRetry = { block = null; retry += 1 }
            )
        }
    }
}

private suspend fun evaluateGate(
    settingsRepository: SettingsRepository,
    licenseApi: LicenseApi
): GateOutcome {
    val clock = ClockGuard.ensureClockIsTrusted(settingsRepository, licenseApi)
    if (clock == ClockGuard.Result.CLOCK_ROLLBACK) return GateOutcome.CLOCK_ROLLBACK
    if (!settingsRepository.isNetworkGatePassed()) {
        if (!NetworkGate.isReachable(licenseApi)) return GateOutcome.NO_INTERNET
        settingsRepository.setNetworkGatePassed()
    }
    return GateOutcome.PASSED
}

@Composable
private fun GateStatusScreen(
    title: String,
    message: String?,
    progress: Boolean = false,
    onRetry: (() -> Unit)? = null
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
                    Text(stringResource(R.string.gate_retry))
                }
            }
        }
    }
}
