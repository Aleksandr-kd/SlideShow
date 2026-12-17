package com.example.slideshow

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.example.slideshow.boot.BootReceiver

class MainActivity : ComponentActivity() {

    // Живое состояние, а не одноразовое чтение intent: если Activity уже
    // запущена и приходит новый intent (например, тестовый am start или
    // повторный автозапуск), onNewIntent обновит значение.
    private val autostart = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // L-05: не принимаем касания, если поверх окна есть другой видимый слой
        // (tapjacking). Иначе overlay мог нажать «Удалить всё» за пользователя.
        window.decorView.filterTouchesWhenObscured = true
        autostart.value = intent?.getBooleanExtra(BootReceiver.EXTRA_AUTOSTART, false) == true
        setContent {
            SlideShowApp(autostart = autostart.value)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        autostart.value = intent.getBooleanExtra(BootReceiver.EXTRA_AUTOSTART, false)
    }
}
