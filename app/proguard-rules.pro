# Add project specific ProGuard rules here.

# Compose: правила R8 поставляют сами библиотеки (consumer rules), полный
# -keep бессмысленен и только мешает shrink/optimize.

# Coil
-keep class coil.** { *; }
-dontwarn coil.**

# DataStore / Proto
-dontwarn androidx.datastore.**

# Kotlinx serialization / coroutines (reflection)
-keepattributes Signature
-keepattributes *Annotation*
-dontwarn kotlinx.coroutines.**

# Keep enum entries used by name (ThemeMode, PlayOrder, TransitionMode)
-keepclassmembers enum com.example.slideshow.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# RuStore SDK
-keep class ru.rustore.sdk.** { *; }
-dontwarn ru.rustore.sdk.**

# libheif (Aliyun): нативный JNI, не обфусцировать классы/методы
-keep class com.aliyun.libheif.** { *; }
-dontwarn com.aliyun.**
-dontwarn com.aliyun.imm.**

# Наша JNI-прослойка к libheif (HeifThumbNative): имя класса зашито в имени
# нативной функции (Java_com_example_slideshow_image_HeifThumbNative_...).
# Без keep R8 переименует класс и JNI-символ не найдётся — тихий откат на
# полный декод. Поэтому имя и нативный метод фиксируем.
-keep class com.example.slideshow.image.HeifThumbNative { *; }

# Лицензии: классы проверяются по фиксированным именам/логике, R8 не должен
# их выкидывать или ломать reflective-доступ к ресурсу ключа (R.raw.license_pub).
-keep class com.example.slideshow.license.** { *; }

# MyTracker SDK
-keep class com.my.tracker.** { *; }
-dontwarn com.my.tracker.**

# Релиз: вырезаем вызовы android.util.Log. Тексты логов не содержат
# пользовательских данных, но в проде им нечего делать. R8 по умолчанию их
# не удаляет; assumenosideeffects делает вызовы no-op и убирает строки.
-assumenosideeffects class android.util.Log {
    public static *** d(...);
    public static *** v(...);
    public static *** i(...);
    public static *** w(...);
    public static *** e(...);
}
