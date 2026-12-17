package com.example.slideshow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.slideshow.boot.BootReceiver

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // L-05: не принимаем касания, если поверх окна есть другой видимый слой
        // (tapjacking). Иначе overlay мог нажать «Удалить всё» за пользователя.
        window.decorView.filterTouchesWhenObscured = true
        setContent {
            val autostart = intent?.getBooleanExtra(BootReceiver.EXTRA_AUTOSTART, false) == true
            SlideShowApp(autostart = autostart)
        }
    }
}
