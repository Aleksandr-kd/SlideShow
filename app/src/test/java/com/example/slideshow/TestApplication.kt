package com.example.slideshow

import android.app.Application

/**
 * Тестовый Application: Robolectric по умолчанию поднимает реальный
 * [SlideShowApplication], который инициализирует MyTracker (нужен Huawei SDK).
 * В юнит-тестах это не нужно — используем пустой Application.
 */
class TestApplication : Application()
