package com.example.slideshow.license

import com.example.slideshow.BuildConfig
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Ответ `POST /trial/start`: даты старта и окончания триала. */
data class TrialStartResult(val startedAt: Long, val until: Long)

/**
 * Клиент служебных эндпоинтов сервера лицензий: `GET /ping` и `POST /trial/start`.
 *
 * Требования блоков 56.3, 58.1:
 * - реальный HTTPS-запрос (никаких проверок только по NetworkCapabilities —
 *   captive portal не должен давать ложное «сеть есть»);
 * - таймаут 5 с, 2 попытки на запрос;
 * - ошибки не пробрасываются наружу и не логируются: недоступность сети —
 *   штатная ситуация, которую UI показывает экраном гейта.
 */
class LicenseApi(
    baseUrl: String = BuildConfig.API_BASE_URL,
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS
) {
    private val baseUrl: String = baseUrl.trimEnd('/')

    /** `GET /ping` → true только при HTTP 200 и `{"ok":true}`. */
    fun ping(): Boolean {
        repeat(ATTEMPTS) { attempt ->
            val body = request("/ping")
            if (body != null && body.optBoolean("ok", false)) return true
            if (attempt + 1 < ATTEMPTS) sleepBetweenAttempts()
        }
        return false
    }

    /** `GET /time` → серверное время (epoch ms) или null, если сервер недоступен. */
    fun serverTime(): Long? {
        repeat(ATTEMPTS) { attempt ->
            val body = request("/time")
            val now = body?.optLong("now", 0L) ?: 0L
            if (now > 0L) return now
            if (attempt + 1 < ATTEMPTS) sleepBetweenAttempts()
        }
        return null
    }

    /**
     * `POST /trial/start` → даты триала. Запрос идемпотентен на сервере,
     * поэтому безопасно повторяется при таймауте/обрыве.
     */
    fun startTrial(dev: String): TrialStartResult? {
        val body = JSONObject().put("dev", dev).toString()
        repeat(ATTEMPTS) { attempt ->
            val response = request("/trial/start", method = "POST", body = body)
            if (response != null && response.optBoolean("ok", false)) {
                val startedAt = response.optLong("started_at", 0L)
                val until = response.optLong("until", 0L)
                if (startedAt > 0L && until > startedAt) {
                    return TrialStartResult(startedAt, until)
                }
            }
            if (attempt + 1 < ATTEMPTS) sleepBetweenAttempts()
        }
        return null
    }

    private fun request(path: String, method: String = "GET", body: String? = null): JSONObject? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                useCaches = false
                setRequestProperty("Accept", "application/json")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
            }
            if (body != null) {
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                return null
            }
            val raw = connection.inputStream.use { readLimited(it) }
            if (raw.isEmpty()) return null
            JSONObject(raw)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private fun readLimited(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (out.size() + read > MAX_RESPONSE_BYTES) return ""
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun sleepBetweenAttempts() {
        runCatching { Thread.sleep(RETRY_DELAY_MS) }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 5_000
        const val ATTEMPTS = 2
        private const val RETRY_DELAY_MS = 300L
        private const val MAX_RESPONSE_BYTES = 8 * 1024
    }
}
