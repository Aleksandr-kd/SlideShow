package com.example.slideshow.ui.pro

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.slideshow.R
import com.example.slideshow.license.LicenseState
import com.example.slideshow.model.PendingOrder
import com.example.slideshow.model.PurchaseRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Экран Pro (блок 59.1): статус лицензии, цена «499 ₽ за 12 месяцев»,
 * состав Pro и условия возврата — до перехода к оплате.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ProScreen(
    viewModel: ProViewModel,
    onBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    // Покупка, для которой открыт диалог «Отправить на email» (блок 59.4).
    var emailRecord by remember { mutableStateOf<PurchaseRecord?>(null) }
    // Экран политики обработки ПД, открывается по ссылке в диалоге email.
    var showPrivacy by remember { mutableStateOf(false) }

    // Возврат из Custom Tabs: опрашиваем /status и активируем Pro без перезапуска.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onResume() }

    LaunchedEffect(uiState.openPayUrl) {
        val url = uiState.openPayUrl ?: return@LaunchedEffect
        val opened = openPaymentUrl(context, url)
        viewModel.onPayUrlHandled(opened)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.pro_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.pro_back)
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            ProStatusCard(uiState.licenseState, uiState.demoByClock)

            val proActive = uiState.licenseState is LicenseState.Pro
            val isGrandfathered = uiState.licenseState is LicenseState.Grandfathered
            val isPro = proActive || isGrandfathered
            // Оффер виден и активному Pro: продление вручную, вторая оплата
            // добавляет период к дате окончания. Grandfathered не продлевает.
            if (!isGrandfathered && uiState.pendingOrder == null) {
                ProOfferCard(
                    isPro = proActive,
                    buying = uiState.buying,
                    onBuy = viewModel::startCheckout
                )
            }

            uiState.pendingOrder?.let { order ->
                PendingOrderCard(
                    order = order,
                    polling = uiState.polling,
                    onOpen = viewModel::openPendingPayment,
                    onCheckAgain = viewModel::retryStatus
                )
            }

            // «Восстановить покупку» видно всегда: это инструкция, как вернуть
            // Pro на новом устройстве, в том числе когда Pro уже активен.
            RestoreCard(
                value = uiState.restoreInput,
                busy = uiState.restoring,
                onValueChange = viewModel::setRestoreInput,
                onRestore = viewModel::restorePurchase
            )

            if (!isPro) {
                PromoCard(
                    value = uiState.promoInput,
                    busy = uiState.redeemingPromo,
                    onValueChange = viewModel::setPromoInput,
                    onRedeem = viewModel::redeemPromo
                )
            }

            if (uiState.purchases.isNotEmpty()) {
                PurchasesCard(
                    purchases = uiState.purchases,
                    onSendEmail = { emailRecord = it }
                )
            }

            val copyDevCode: () -> Unit = {
                clipboard.setText(AnnotatedString(uiState.devCode))
                Toast.makeText(context, R.string.pro_dev_code_copied, Toast.LENGTH_SHORT).show()
            }
            Text(
                text = stringResource(R.string.pro_dev_code, uiState.devCode),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.combinedClickable(
                    onClick = {},
                    onLongClick = copyDevCode,
                    onDoubleClick = copyDevCode
                )
            )
        }
    }

    uiState.error?.let { error ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text(stringResource(R.string.pro_title)) },
            text = { Text(error.message()) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissError) {
                    Text(stringResource(R.string.action_ok))
                }
            }
        )
    }

    emailRecord?.let { record ->
        EmailDialog(
            record = record,
            onDismiss = { emailRecord = null },
            onOpenPrivacy = { showPrivacy = true },
            onSend = { email ->
                val sent = sendPurchaseEmail(context, record, uiState.devCode, email)
                if (!sent) {
                    Toast.makeText(context, R.string.pro_email_no_app, Toast.LENGTH_SHORT).show()
                }
                emailRecord = null
            }
        )
    }

    if (showPrivacy) {
        PrivacyDialog(onDismiss = { showPrivacy = false })
    }

    uiState.notice?.let { notice ->
        AlertDialog(
            onDismissRequest = viewModel::dismissNotice,
            title = {
                Text(
                    stringResource(
                        when (notice) {
                            ProNotice.PAYMENT_CANCELED -> R.string.pro_payment_canceled_title
                            ProNotice.RESTORED -> R.string.pro_restore_success_title
                            ProNotice.PROMO_ACTIVATED -> R.string.pro_promo_success_title
                            ProNotice.PROMO_ALREADY -> R.string.pro_promo_already_title
                        }
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        when (notice) {
                            ProNotice.PAYMENT_CANCELED -> R.string.pro_payment_canceled_message
                            ProNotice.RESTORED -> R.string.pro_restore_success_message
                            ProNotice.PROMO_ACTIVATED -> R.string.pro_promo_success_message
                            ProNotice.PROMO_ALREADY -> R.string.pro_promo_already_message
                        }
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissNotice) {
                    Text(stringResource(R.string.action_ok))
                }
            }
        )
    }
}

@Composable
private fun ProStatusCard(state: LicenseState, demoByClock: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (state) {
                is LicenseState.Pro -> Icon(
                    Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp)
                )
                is LicenseState.Grandfathered -> Icon(
                    Icons.Filled.Star,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp)
                )
                is LicenseState.Trial -> Icon(
                    Icons.Filled.Schedule,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(32.dp)
                )
                is LicenseState.Demo -> Icon(
                    Icons.Filled.Star,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(32.dp)
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val title = when (state) {
                    is LicenseState.Pro -> R.string.pro_status_pro_title
                    is LicenseState.Grandfathered -> R.string.pro_status_grandfathered_title
                    is LicenseState.Trial -> R.string.pro_status_trial_title
                    is LicenseState.Demo -> R.string.pro_status_demo_title
                }
                val message = when (state) {
                    is LicenseState.Pro -> if (state.untilEpochMs > 0L) {
                        stringResource(R.string.pro_status_pro_message, formatDate(state.untilEpochMs))
                    } else {
                        stringResource(R.string.pro_status_pro_message_forever)
                    }
                    is LicenseState.Grandfathered -> stringResource(R.string.pro_status_grandfathered_message)
                    is LicenseState.Trial -> stringResource(
                        R.string.pro_status_trial_message,
                        formatDate(state.untilEpochMs)
                    )
                    is LicenseState.Demo -> if (demoByClock) {
                        stringResource(R.string.demo_clock_reason)
                    } else {
                        stringResource(R.string.pro_status_demo_message)
                    }
                }
                Text(
                    text = stringResource(title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state is LicenseState.Demo && demoByClock) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
    }
}

@Composable
private fun ProOfferCard(
    isPro: Boolean,
    buying: Boolean,
    onBuy: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.pro_price_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = stringResource(R.string.pro_price_value),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.pro_price_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }

            FeatureRow(stringResource(R.string.pro_feature_unlimited))
            FeatureRow(stringResource(R.string.pro_feature_music))
            FeatureRow(stringResource(R.string.pro_feature_autostart))

            HorizontalDivider()

            Text(
                text = stringResource(R.string.pro_refund_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.pro_refund_text),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = onBuy,
                enabled = !buying,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                if (buying) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.pro_buying))
                } else {
                    Text(
                        stringResource(
                            if (isPro) R.string.pro_extend else R.string.pro_buy
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun FeatureRow(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.Filled.Check,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PendingOrderCard(
    order: PendingOrder,
    polling: Boolean,
    onOpen: () -> Unit,
    onCheckAgain: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val copyOrder: () -> Unit = {
        clipboard.setText(AnnotatedString(order.oid))
        Toast.makeText(context, R.string.pro_order_copied, Toast.LENGTH_SHORT).show()
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.pro_payment_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.pro_order_number, order.oid),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.combinedClickable(
                    onClick = {},
                    onLongClick = copyOrder,
                    onDoubleClick = copyOrder
                )
            )
            Text(
                text = stringResource(R.string.pro_payment_message),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (polling) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.pro_checking),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            Button(
                onClick = onCheckAgain,
                enabled = !polling,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.pro_check_again))
            }
            OutlinedButton(
                onClick = onOpen,
                enabled = !polling,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.pro_open_payment))
            }
        }
    }
}

@Composable
private fun RestoreCard(
    value: String,
    busy: Boolean,
    onValueChange: (String) -> Unit,
    onRestore: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.pro_restore_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.pro_restore_message),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                label = { Text(stringResource(R.string.pro_restore_hint)) },
                singleLine = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = onRestore,
                enabled = !busy && value.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.pro_restore_restoring))
                } else {
                    Text(stringResource(R.string.pro_restore_button))
                }
            }
        }
    }
}

@Composable
private fun PromoCard(
    value: String,
    busy: Boolean,
    onValueChange: (String) -> Unit,
    onRedeem: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.pro_promo_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.pro_promo_message),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                label = { Text(stringResource(R.string.pro_promo_hint)) },
                singleLine = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = onRedeem,
                enabled = !busy && value.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.pro_promo_redeeming))
                } else {
                    Text(stringResource(R.string.pro_promo_button))
                }
            }
        }
    }
}

@Composable
private fun PurchasesCard(
    purchases: List<PurchaseRecord>,
    onSendEmail: (PurchaseRecord) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.pro_purchases_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = stringResource(R.string.pro_purchases_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            purchases.forEach { record ->
                PurchaseRow(record = record, onSendEmail = onSendEmail)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PurchaseRow(
    record: PurchaseRecord,
    onSendEmail: (PurchaseRecord) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val copyOrder: () -> Unit = {
        clipboard.setText(AnnotatedString(record.oid))
        Toast.makeText(context, R.string.pro_order_copied, Toast.LENGTH_SHORT).show()
    }
    val date = formatDate(record.paidAt.takeIf { it > 0L } ?: record.createdAt)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .combinedClickable(
                    onClick = {},
                    onLongClick = copyOrder,
                    onDoubleClick = copyOrder
                )
        ) {
            Text(
                text = stringResource(R.string.pro_order_number, record.oid),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = date + " · " + stringResource(purchaseStatusLabel(record.status)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (record.status == ProViewModel.STATUS_SUCCEEDED ||
            record.status == ProViewModel.STATUS_RESTORED ||
            record.status == ProViewModel.STATUS_PROMO
        ) {
            TextButton(onClick = { onSendEmail(record) }) {
                Text(stringResource(R.string.pro_send_email))
            }
        }
    }
}

@Composable
private fun EmailDialog(
    record: PurchaseRecord,
    onDismiss: () -> Unit,
    onOpenPrivacy: () -> Unit,
    onSend: (String) -> Unit
) {
    var email by remember(record.oid) { mutableStateOf("") }
    var consent by remember(record.oid) { mutableStateOf(false) }
    // Ошибку показываем только когда пользователь что-то ввёл.
    val emailValid = isValidEmail(email)
    val showError = email.isNotEmpty() && !emailValid
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pro_email_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.pro_email_dialog_message, record.oid),
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text(stringResource(R.string.pro_email_hint)) },
                    singleLine = true,
                    isError = showError,
                    supportingText = if (showError) {
                        { Text(stringResource(R.string.pro_email_invalid)) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = consent, onCheckedChange = { consent = it })
                    // Один кликабельный текст согласия: открывает политику.
                    Text(
                        text = stringResource(R.string.pro_email_consent),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { onOpenPrivacy() }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSend(email.trim()) },
                enabled = emailValid && consent
            ) {
                Text(stringResource(R.string.pro_email_send))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

/** Полноэкранный экран политики обработки ПД (текст из res/raw/privacy.md). */
@Composable
private fun PrivacyDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val raw = remember {
        runCatching {
            context.resources.openRawResource(R.raw.privacy)
                .bufferedReader()
                .use { it.readText() }
        }.getOrDefault("")
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.privacy_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = stringResource(R.string.privacy_close)
                        )
                    }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LegalText(raw)
                }
            }
        }
    }
}

/** Минимальный рендер Markdown-документа: заголовки, пункты, абзацы. */
@Composable
private fun LegalText(raw: String) {
    val lines = remember(raw) { raw.split('\n') }
    lines.forEach { line ->
        when {
            line.startsWith("## ") -> Text(
                text = line.removePrefix("## "),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 8.dp)
            )
            line.startsWith("# ") -> Text(
                text = line.removePrefix("# "),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            line.startsWith("- ") -> Row {
                Text("•  ", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = line.removePrefix("- "),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
            }
            line.isBlank() -> Spacer(Modifier.height(4.dp))
            else -> Text(text = line, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Тот же паттерн, что и на сервере (server/src/http.js, EMAIL_RE). */
private fun isValidEmail(value: String): Boolean =
    value.trim().matches(Regex("^[^\\s@]{1,64}@[^\\s@]{1,190}\\.[^\\s@]{2,}$"))

private fun purchaseStatusLabel(status: String): Int = when (status) {
    ProViewModel.STATUS_SUCCEEDED -> R.string.pro_purchase_status_succeeded
    ProViewModel.STATUS_CANCELED -> R.string.pro_purchase_status_canceled
    "restored" -> R.string.pro_purchase_status_restored
    "promo" -> R.string.pro_purchase_status_promo
    else -> R.string.pro_purchase_status_pending
}

/**
 * Открывает системный почтовый клиент с готовым письмом (блок 59.4).
 * Приложение не отправляет и не хранит email — письмо уходит из почтового
 * клиента пользователя; SMTP-доставка сервером — блок 60.
 */
private fun sendPurchaseEmail(
    context: Context,
    record: PurchaseRecord,
    devCode: String,
    email: String
): Boolean {
    val date = formatDate(record.paidAt.takeIf { it > 0L } ?: record.createdAt)
    val subject = context.getString(R.string.pro_email_subject, record.oid)
    val bodyRes = if (record.status == ProViewModel.STATUS_PROMO) {
        R.string.pro_email_body_promo
    } else {
        R.string.pro_email_body
    }
    val body = context.getString(bodyRes, record.oid, date, devCode)
    val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Uri.encode(email))).apply {
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, body)
    }
    return runCatching { context.startActivity(intent) }.isSuccess
}

@Composable
private fun ProError.message(): String = stringResource(
    when (this) {
        ProError.NETWORK -> R.string.pro_error_network
        ProError.ORDER_CREATE -> R.string.pro_error_order
        ProError.RATE_LIMITED -> R.string.pro_error_rate
        ProError.PAYMENT -> R.string.pro_error_payment
        ProError.LICENSE -> R.string.pro_error_license
        ProError.RESTORE_NOT_FOUND -> R.string.pro_restore_error_not_found
        ProError.RESTORE_NOT_PAID -> R.string.pro_restore_error_not_paid
        ProError.RESTORE_REVOKED -> R.string.pro_restore_error_revoked
        ProError.RESTORE_LIMIT -> R.string.pro_restore_error_limit
        ProError.RESTORE_COOLDOWN -> R.string.pro_restore_error_cooldown
        ProError.RESTORE_INVALID -> R.string.pro_restore_error_invalid
        ProError.RESTORE_EXPIRED -> R.string.pro_restore_error_expired
        ProError.PROMO_NOT_FOUND -> R.string.pro_promo_error_not_found
        ProError.PROMO_EXPIRED -> R.string.pro_promo_error_expired
        ProError.PROMO_LIMIT -> R.string.pro_promo_error_limit
        ProError.PROMO_INVALID -> R.string.pro_promo_error_invalid
        ProError.GENERIC -> R.string.pro_error_generic
    }
)

private fun formatDate(epochMs: Long): String =
    SimpleDateFormat("dd.MM.yyyy", Locale("ru")).format(Date(epochMs))

/**
 * Открывает страницу оплаты в Chrome Custom Tabs (`androidx.browser`).
 * Если браузер с Custom Tabs недоступен — пробуем обычный ACTION_VIEW.
 */
private fun openPaymentUrl(context: Context, url: String): Boolean {
    val uri = Uri.parse(url)
    return try {
        CustomTabsIntent.Builder()
            .setShowTitle(true)
            .build()
            .launchUrl(context, uri)
        true
    } catch (e: Exception) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
    }
}
