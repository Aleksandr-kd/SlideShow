package com.example.slideshow.license

import android.content.Context
import android.util.Base64
import com.example.slideshow.R
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Проверка подписи лицензии: ECDSA P-256 (SHA-256, DER) публичным ключом,
 * зашитым в APK (`res/raw/license_pub.pem`). Приватный ключ в приложении
 * отсутствует.
 *
 * Проверяем не только подпись, но и привязку: пакет, устройство и план.
 * Публичный ключ загружается один раз; ошибки загрузки ключа трактуются как
 * «лицензия недействительна» (fail-closed для Pro), а не как падение.
 */
class LicenseVerifier(private val publicKey: PublicKey) {

    /** Подпись валидна (без проверки привязки к устройству/пакету). */
    fun isSignatureValid(token: LicenseToken): Boolean = runCatching {
        val verifier = Signature.getInstance(ALGORITHM)
        verifier.initVerify(publicKey)
        verifier.update(token.payloadBytes)
        verifier.verify(token.signature)
    }.getOrDefault(false)

    /**
     * Полная проверка: подпись + версия формата + пакет + устройство + план.
     * Возвращает payload только если всё сошлось.
     */
    fun verify(raw: String?, expectedPackage: String, expectedDev: String): LicensePayload? {
        val token = LicenseToken.parse(raw) ?: return null
        return verify(token, expectedPackage, expectedDev)
    }

    fun verify(token: LicenseToken?, expectedPackage: String, expectedDev: String): LicensePayload? {
        if (token == null) return null
        val payload = token.payload
        if (payload.v != LicensePayload.VERSION) return null
        if (payload.pkg != expectedPackage) return null
        if (payload.dev != expectedDev) return null
        if (payload.plan != LicensePayload.PLAN_PRO) return null
        if (!isSignatureValid(token)) return null
        return payload
    }

    companion object {
        private const val ALGORITHM = "SHA256withECDSA"
        private const val PEM_BEGIN = "-----BEGIN PUBLIC KEY-----"
        private const val PEM_END = "-----END PUBLIC KEY-----"

        /** Загружает публичный ключ из ресурса APK; null — если ключ битый. */
        fun fromResources(context: Context): LicenseVerifier? = runCatching {
            val pem = context.resources.openRawResource(R.raw.license_pub)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
            fromPem(pem)
        }.getOrNull()

        /** Создаёт верификатор из PEM (SubjectPublicKeyInfo, base64). */
        fun fromPem(pem: String): LicenseVerifier? = runCatching {
            val base64 = pem
                .replace(PEM_BEGIN, "")
                .replace(PEM_END, "")
                .filterNot { it.isWhitespace() }
            val der = Base64.decode(base64, Base64.DEFAULT)
            val key = KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(der))
            LicenseVerifier(key)
        }.getOrNull()
    }
}
