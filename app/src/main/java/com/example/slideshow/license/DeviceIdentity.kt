package com.example.slideshow.license

import android.content.Context
import android.provider.Settings
import androidx.core.content.pm.PackageInfoCompat
import java.security.MessageDigest

/**
 * Обезличенный идентификатор устройства для привязки лицензии.
 *
 * `dev = base32(SHA-256(ANDROID_ID + packageName + SHA-256(signingCert)))[0..9]`
 *
 * - выдерживает переустановку приложения (ANDROID_ID — настройка ОС, а не APK);
 * - меняется при заводском сбросе (ANDROID_ID новый) и при смене подписи APK
 *   (другой signingCert), поэтому чужой сборкой лицензию не активировать;
 * - сам ANDROID_ID никуда не уходит и в DataStore не сохраняется — только хеш.
 *
 * Если ОС не вернула ANDROID_ID (редко), используется константа-заглушка:
 * такой код устройства всё равно уникален по сертификату и пакету, но
 * стабильность между переустановками на таком устройстве не гарантирована.
 */
object DeviceIdentity {
    const val DEV_LENGTH = 10
    private const val FALLBACK_ANDROID_ID = "no-android-id"
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val SHA_256 = "SHA-256"

    @Volatile
    private var cached: String? = null

    /** Код устройства (10 символов base32, A-Z2-7). Кешируется на процесс. */
    fun get(context: Context): String {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val app = context.applicationContext
            val value = computeDev(
                androidId = readAndroidId(app),
                packageName = app.packageName,
                signingCertBytes = readSigningCertBytes(app)
            )
            cached = value
            return value
        }
    }

    /** Чистая функция без Android-зависимостей — для тестов. */
    internal fun computeDev(
        androidId: String,
        packageName: String,
        signingCertBytes: ByteArray
    ): String {
        val sha = MessageDigest.getInstance(SHA_256)
        val certDigest = sha.digest(signingCertBytes)
        sha.reset()
        sha.update(androidId.toByteArray(Charsets.UTF_8))
        sha.update(packageName.toByteArray(Charsets.UTF_8))
        sha.update(certDigest)
        return base32(sha.digest()).take(DEV_LENGTH)
    }

    internal fun base32(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val out = StringBuilder((data.size * 8 + 4) / 5)
        var buffer = 0
        var bitsLeft = 0
        for (byte in data) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                bitsLeft -= 5
                out.append(BASE32_ALPHABET[(buffer shr bitsLeft) and 0x1F])
            }
        }
        if (bitsLeft > 0) {
            out.append(BASE32_ALPHABET[(buffer shl (5 - bitsLeft)) and 0x1F])
        }
        return out.toString()
    }

    private fun readAndroidId(context: Context): String =
        runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: FALLBACK_ANDROID_ID

    private fun readSigningCertBytes(context: Context): ByteArray {
        val signatures = runCatching {
            PackageInfoCompat.getSignatures(context.packageManager, context.packageName)
        }.getOrNull() ?: return EMPTY_CERT
        return signatures.firstOrNull()?.toByteArray() ?: EMPTY_CERT
    }

    private val EMPTY_CERT = byteArrayOf(0)
}
