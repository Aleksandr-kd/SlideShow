package com.example.slideshow

import android.app.Activity
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import ru.rustore.sdk.appupdate.listener.InstallStateUpdateListener
import ru.rustore.sdk.appupdate.manager.factory.RuStoreAppUpdateManagerFactory
import ru.rustore.sdk.appupdate.model.AppUpdateOptions
import ru.rustore.sdk.appupdate.model.AppUpdateType
import ru.rustore.sdk.appupdate.model.InstallStatus
import ru.rustore.sdk.appupdate.model.UpdateAvailability

private const val TAG = "AppUpdate"

// SEC-11: обновления принимаем только для копии, установленной из RuStore.
// APK, поставленный вручную/сайдлоадом, не должен тянуть обновления из стора.
private const val RUSTORE_PACKAGE = "ru.vk.store"

private fun isInstalledFromRuStore(context: Context): Boolean {
    val pm = context.packageManager
    val installer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        runCatching {
            pm.getInstallSourceInfo(context.packageName).installingPackageName
        }.getOrNull()
    } else {
        @Suppress("DEPRECATION")
        pm.getInstallerPackageName(context.packageName)
    }
    return installer == RUSTORE_PACKAGE
}

@Composable
fun AppUpdateHelper() {
    val context = LocalContext.current
    val activity = context as? Activity ?: return

    val updateManager = remember { RuStoreAppUpdateManagerFactory.create(context) }

    // FE-M10: flow запускаем один раз за сохранённое состояние экрана, а не на
    // каждую рекомпозицию/пересоздание Activity.
    var updateFlowStarted by rememberSaveable { mutableStateOf(false) }
    // FE-M10: установку не начинаем без явного согласия пользователя.
    var showInstallDialog by remember { mutableStateOf(false) }

    DisposableEffect(updateManager) {
        val listener = InstallStateUpdateListener { installState ->
            when (installState.installStatus) {
                InstallStatus.DOWNLOADING -> {}
                InstallStatus.DOWNLOADED -> showInstallDialog = true
                InstallStatus.FAILED -> {
                    Log.e(TAG, "Download failed: code=${installState.installErrorCode}")
                }
                else -> {}
            }
        }
        updateManager.registerListener(listener)
        onDispose { updateManager.unregisterListener(listener) }
    }

    if (showInstallDialog) {
        AlertDialog(
            onDismissRequest = { showInstallDialog = false },
            title = { Text(stringResource(R.string.update_ready_title)) },
            text = { Text(stringResource(R.string.update_ready_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showInstallDialog = false
                    updateManager.completeUpdate(
                        AppUpdateOptions.Builder()
                            .appUpdateType(AppUpdateType.FLEXIBLE)
                            .build()
                    ).addOnFailureListener { e ->
                        Log.e(TAG, "completeUpdate error", e)
                    }
                }) { Text(stringResource(R.string.update_restart)) }
            },
            dismissButton = {
                TextButton(onClick = { showInstallDialog = false }) {
                    Text(stringResource(R.string.update_later))
                }
            }
        )
    }

    LaunchedEffect(Unit) {
        if (updateFlowStarted) return@LaunchedEffect
        if (!isInstalledFromRuStore(context)) {
            Log.i(TAG, "Not a RuStore installation, in-app update disabled")
            return@LaunchedEffect
        }
        updateFlowStarted = true
        updateManager.getAppUpdateInfo()
            .addOnSuccessListener { info ->
                if (info.updateAvailability == UpdateAvailability.UPDATE_AVAILABLE) {
                    updateManager.startUpdateFlow(
                        info,
                        AppUpdateOptions.Builder().build()
                    ).addOnFailureListener { e ->
                        Log.e(TAG, "startUpdateFlow error", e)
                    }
                }
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "getAppUpdateInfo error", e)
            }
    }
}
