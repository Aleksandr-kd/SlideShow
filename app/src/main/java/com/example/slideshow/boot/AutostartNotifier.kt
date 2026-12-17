package com.example.slideshow.boot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.slideshow.MainActivity
import com.example.slideshow.R

/**
 * Уведомление автозапуска (блок 61.2).
 *
 * Android 10+ блокирует прямой запуск Activity из BOOT_COMPLETED
 * (`Background activity launch blocked`). Штатный путь — high-priority
 * уведомление с full-screen intent: система сама открывает Activity, если
 * разрешение на полноэкранные уведомления выдано; иначе пользователь видит
 * уведомление и запускает показ одним нажатием.
 */
object AutostartNotifier {
    private const val CHANNEL_ID = "autostart"
    private const val NOTIFICATION_ID = 61

    fun show(context: Context) {
        ensureChannel(context)
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(BootReceiver.EXTRA_AUTOSTART, true)
        }
        val pending = PendingIntent.getActivity(
            context,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_autostart)
            .setContentTitle(context.getString(R.string.autostart_notification_title))
            .setContentText(context.getString(R.string.autostart_notification_text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setFullScreenIntent(pending, true)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.autostart_channel),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.autostart_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }
}