import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// SEC-01: параметры подписи приходят ТОЛЬКО из окружения (CI secrets или
// внешний signing.env, который build-release.sh загружает вне репозитория).
// В проекте больше нет файла keystore.properties с паролями в открытом виде.
fun secretFrom(envName: String): String? =
    System.getenv(envName)?.takeIf { it.isNotBlank() }

val releaseStoreFile = secretFrom("SLIDESHOW_KEYSTORE_FILE")
val releaseStorePassword = secretFrom("SLIDESHOW_KEYSTORE_PASSWORD")
val releaseKeyAlias = secretFrom("SLIDESHOW_KEY_ALIAS")
val releaseKeyPassword = secretFrom("SLIDESHOW_KEY_PASSWORD")

val hasReleaseKeystore = !releaseStoreFile.isNullOrBlank() &&
    !releaseStorePassword.isNullOrBlank() &&
    !releaseKeyAlias.isNullOrBlank() &&
    !releaseKeyPassword.isNullOrBlank()

// --- Монетизация: адрес сервера лицензий (блок 56.3) ---
// По умолчанию — задеплоенный API Gateway (см. server/README.md). Переопределяется
// SLIDESHOW_API_BASE_URL (например, для локального стенда). Только HTTPS:
// network_security_config запрещает cleartext, а гейт/сверка часов должны
// идти к настоящему серверу.
val apiBaseUrl: String = (secretFrom("SLIDESHOW_API_BASE_URL")
    ?: "https://d5dd8drp73goaok22o6t.k1mxzkh0.apigw.yandexcloud.net").trimEnd('/')
require(apiBaseUrl.startsWith("https://")) { "SLIDESHOW_API_BASE_URL must start with https://" }
require(!apiBaseUrl.contains('"')) { "SLIDESHOW_API_BASE_URL must not contain quotes" }

// SEC-13: ключ трекера — только цифры. Значение не может вырваться из строкового
// литерала сгенерированного BuildConfig.java (кавычки/слэши/переводы строк).
val myTrackerPropertiesFile = rootProject.file("local.properties")
val rawTrackerKey: String = Properties().apply {
    if (myTrackerPropertiesFile.exists()) myTrackerPropertiesFile.inputStream().use { load(it) }
}.getProperty("MYTRACKER_SDK_KEY", "").orEmpty().trim()

val myTrackerKey: String = rawTrackerKey.also {
    require(it.isEmpty() || it.matches(Regex("\\d{6,32}"))) {
        "MYTRACKER_SDK_KEY must contain 6..32 digits only"
    }
}

android {
    namespace = "com.example.slideshow"
    compileSdk = 35
    ndkVersion = "28.2.13676358"

    // Нативная прослойка к C API libheif для извлечения встроенной HEIC-миниатюры
    // (app/src/main/cpp/heifthumb.c). Даёт быстрый первый декод плитки сетки.
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    defaultConfig {
        applicationId = "com.example.slideshow"
        minSdk = 24
        targetSdk = 35
        versionCode = 17
        versionName = "3.2.1"
        buildConfigField("String", "MYTRACKER_SDK_KEY", "\"$myTrackerKey\"")
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword!!
                keyAlias = releaseKeyAlias!!
                keyPassword = releaseKeyPassword!!
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            } else {
                // Тихо выпустить неподписанный APK хуже, чем громко предупредить.
                println("WARNING: Release signing is not configured. APK will be UNSIGNED. " +
                    "Provide SLIDESHOW_KEYSTORE_* env vars (see build-release.sh).")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            // Robolectric: тестам нужны ресурсы (res/raw/license_pub.pem) и Android-API.
            isIncludeAndroidResources = true
        }
    }
    packaging {
        jniLibs {
            // 62.6: наши пересобранные .so (16 KB) имеют приоритет над версиями из AAR.
            pickFirsts += setOf(
                "lib/**/libheif_jni.so",
                "lib/**/libc++_shared.so"
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material3.window.size)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.coil.svg)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.documentfile)
    implementation(libs.rustore.appupdate)
    implementation(libs.mytracker.sdk)
    // libheif: Java-обвязка com.aliyun.libheif лежит в app/src/main/java/com/aliyun/libheif
    // (синхронно с пересобранными .so из jniLibs), AAR 1.0.1 не используется.
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.browser)
    debugImplementation(libs.androidx.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
}
