package com.example.slideshow.license

import android.util.Base64

/**
 * Подписанный токен лицензии: `base64url(payload) + "." + base64url(sign)`.
 *
 * - payload — UTF-8 JSON [LicensePayload];
 * - signature — ECDSA P-256 (SHA-256), DER-кодировка (как выдаёт openssl).
 *
 * Разбор не бросает исключений и не доверяет содержимому: подпись проверяется
 * отдельно ([LicenseVerifier]), а поля — при использовании.
 */
class LicenseToken private constructor(
    val payload: LicensePayload,
    val payloadBytes: ByteArray,
    val signature: ByteArray,
    val raw: String
) {
    companion object {
        private const val SEPARATOR = '.'
        private const val FLAGS = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING

        /**
         * Декодирует токен без проверки подписи.
         * Возвращает null, если строка не является корректным токеном v1.
         */
        fun parse(raw: String?): LicenseToken? {
            if (raw.isNullOrEmpty()) return null
            return try {
                val separator = raw.indexOf(SEPARATOR)
                if (separator <= 0 || separator != raw.lastIndexOf(SEPARATOR)) return null

                val payloadPart = raw.substring(0, separator)
                val signaturePart = raw.substring(separator + 1)
                if (signaturePart.isEmpty()) return null

                val payloadBytes = decodeBase64Url(payloadPart) ?: return null
                val signature = decodeBase64Url(signaturePart) ?: return null
                if (signature.isEmpty()) return null

                val payload = LicensePayload.parse(payloadBytes.toString(Charsets.UTF_8)) ?: return null

                LicenseToken(
                    payload = payload,
                    payloadBytes = payloadBytes,
                    signature = signature,
                    raw = raw
                )
            } catch (e: Throwable) {
                null
            }
        }

        private fun decodeBase64Url(value: String): ByteArray? {
            if (value.isEmpty()) return null
            // Допускаем как канонический base64url без паддинга, так и с '='.
            val unpadded = value.trimEnd('=')
            if (unpadded.isEmpty()) return null
            if (unpadded.any { !(it.isLetterOrDigit() || it == '-' || it == '_') }) return null
            val padCount = (4 - unpadded.length % 4) % 4
            val padded = unpadded + "=".repeat(padCount)
            return try {
                Base64.decode(padded, FLAGS)
            } catch (e: IllegalArgumentException) {
                null
            }
        }
    }
}
