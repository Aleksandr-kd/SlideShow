package com.example.slideshow.license

import com.example.slideshow.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Результат запроса к API лицензий: значение либо код ошибки (null — сеть недоступна). */
sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>
    data class Failure(val code: String?) : ApiResult<Nothing>
}

/** Ответ `POST /trial/start`: даты старта и окончания триала. */
data class TrialStartResult(val startedAt: Long, val until: Long)

/** Ответ `POST /order`: номер заказа и ссылка на оплату. */
data class OrderCreated(
    val oid: String,
    val payUrl: String,
    val amountRub: String,
    val currency: String
)

/** Заказ, активированный на это устройство (для «Моих покупок» после переустановки). */
data class ServerOrder(
    val oid: String,
    val status: String,
    val createdAt: Long,
    val paidAt: Long,
    val amountRub: String
)

/** Ответ `GET /entitlement`: действующий Pro и история заказов этого `dev`. */
data class EntitlementResult(
    val pro: Boolean,
    val oid: String?,
    val license: String?,
    val orders: List<ServerOrder>,
    /** Заказ отозван (возврат средств): локальный Pro нужно снять. */
    val revoked: Boolean = false
)

/** Ответ `POST /license/reissue` и `POST /promo`: подписанная лицензия. */
data class LicenseGrant(
    val oid: String,
    val license: String,
    val restored: Boolean
)

/** Ответ `GET /status`: статус платежа и (при успехе) подписанная лицензия. */
data class OrderStatusResult(
    val oid: String,
    val status: String,
    val license: String?,
    val issuedAt: Long
)

/**
 * Клиент API сервера лицензий: `GET /ping`, `GET /time`, `POST /trial/start`,
 * `POST /order` и далее статус/восстановление/промокод.
 *
 * Требования блоков 56.3, 56.4, 58.1, 59.2:
 * - реальный HTTPS-запрос (никаких проверок только по NetworkCapabilities —
 *   captive portal не должен давать ложное «сеть есть»);
 * - таймаут 5 с, 2 попытки на запрос;
 * - ошибки не пробрасываются наружу и не логируются: недоступность сети —
 *   штатная ситуация, которую UI показывает экраном/сообщением.
 */
class LicenseApi(
    baseUrl: String = BuildConfig.API_BASE_URL,
    private val timeoutMs: Int = DEFAULT_TIMEOUT_MS
) {
    private val baseUrl: String = baseUrl.trimEnd('/')

    private data class HttpResult(val code: Int, val body: JSONObject?)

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

    /**
     * `POST /order` → заказ и ссылка на оплату. Сервер сам переиспользует
     * неоплаченный заказ этого `dev` в течение 30 минут, поэтому повторный
     * вызов безопасен (двойной тап не создаёт второй заказ).
     */
    fun createOrder(dev: String, plan: String = "pro"): ApiResult<OrderCreated> {
        val body = JSONObject().put("dev", dev).put("plan", plan).toString()
        return requestApi("/order", method = "POST", body = body) { json ->
            val oid = json.optString("oid", "")
            val payUrl = json.optString("pay_url", "")
            if (oid.isEmpty() || payUrl.isEmpty()) {
                null
            } else {
                OrderCreated(
                    oid = oid,
                    payUrl = payUrl,
                    amountRub = json.optString("amount_rub", "499.00"),
                    currency = json.optString("currency", "RUB")
                )
            }
        }
    }

    /**
     * `GET /status?oid=` — ленивая проверка платежа. Сервер сам ходит в ЮKassa
     * и при `succeeded` возвращает подписанную лицензию.
     */
    fun orderStatus(oid: String): ApiResult<OrderStatusResult> {
        return requestApi("/status?oid=" + encodeQuery(oid)) { json ->
            val status = json.optString("status", "")
            if (status.isEmpty()) {
                null
            } else {
                OrderStatusResult(
                    oid = json.optString("oid", oid),
                    status = status,
                    license = json.optString("license", "").takeIf { it.isNotEmpty() },
                    issuedAt = json.optLong("issued_at", 0L)
                )
            }
        }
    }

    /**
     * `POST /license/reissue` — восстановление оплаченного заказа на этот `dev`.
     * Сервер ограничивает число активаций и кулдаун между новыми устройствами.
     */
    fun reissueLicense(dev: String, oid: String): ApiResult<LicenseGrant> {
        val body = JSONObject().put("dev", dev).put("oid", oid).toString()
        return requestApi("/license/reissue", method = "POST", body = body) { json ->
            val license = json.optString("license", "")
            val orderId = json.optString("oid", oid)
            if (license.isEmpty() || orderId.isEmpty()) {
                null
            } else {
                LicenseGrant(
                    oid = orderId,
                    license = license,
                    restored = json.optBoolean("restored", false)
                )
            }
        }
    }

    /**
     * `POST /promo` — активация промокода (модерация RuStore, обзоры).
     * Повторный ввод на этом же `dev` возвращает `restored=true` без списания лимита.
     */
    fun redeemPromo(dev: String, code: String): ApiResult<LicenseGrant> {
        val body = JSONObject().put("dev", dev).put("code", code).toString()
        return requestApi("/promo", method = "POST", body = body) { json ->
            val license = json.optString("license", "")
            val orderId = json.optString("oid", "")
            if (license.isEmpty() || orderId.isEmpty()) {
                null
            } else {
                LicenseGrant(
                    oid = orderId,
                    license = license,
                    restored = json.optBoolean("restored", false)
                )
            }
        }
    }

    /**
     * `GET /entitlement?dev=` — авто-восстановление Pro после переустановки.
     * Сервер выдаёт лицензию только если на этот `dev` уже была активация
     * оплаченного заказа; слот активации при этом не тратится.
     */
    fun entitlement(dev: String): ApiResult<EntitlementResult> {
        return requestApi("/entitlement?dev=" + encodeQuery(dev)) { json ->
            val pro = json.optBoolean("pro", false)
            val license = json.optString("license", "").takeIf { it.isNotEmpty() }
            if (pro && license == null) {
                null
            } else {
                EntitlementResult(
                    pro = pro,
                    oid = json.optString("oid", "").takeIf { it.isNotEmpty() },
                    license = license,
                    orders = parseServerOrders(json),
                    revoked = json.optBoolean("revoked", false)
                )
            }
        }
    }

    private fun parseServerOrders(json: JSONObject): List<ServerOrder> {
        val array = json.optJSONArray("orders") ?: JSONArray()
        val result = ArrayList<ServerOrder>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val oid = item.optString("oid", "")
            if (oid.isEmpty()) continue
            result.add(
                ServerOrder(
                    oid = oid,
                    status = item.optString("status", ""),
                    createdAt = item.optLong("created_at", 0L),
                    paidAt = item.optLong("paid_at", 0L),
                    amountRub = item.optString("amount_rub", "499.00")
                )
            )
        }
        return result
    }

    private fun encodeQuery(value: String): String = runCatching {
        java.net.URLEncoder.encode(value, "UTF-8")
    }.getOrDefault(value)

    private fun request(path: String, method: String = "GET", body: String? = null): JSONObject? {
        val result = execute(path, method, body) ?: return null
        return if (result.code == HttpURLConnection.HTTP_OK) result.body else null
    }

    /**
     * Запрос с разбором JSON-ответа и кодом ошибки. Повтор только для сетевых
     * сбоев и 5xx; 4xx (валидация, лимиты, кулдаун) не повторяем.
     */
    private fun <T> requestApi(
        path: String,
        method: String = "GET",
        body: String? = null,
        parse: (JSONObject) -> T?
    ): ApiResult<T> {
        var lastError: String? = null
        repeat(ATTEMPTS) { attempt ->
            val result = execute(path, method, body)
            if (result == null) {
                lastError = null
            } else if (result.code == HttpURLConnection.HTTP_OK) {
                val parsed = result.body?.takeIf { it.optBoolean("ok", false) }?.let(parse)
                if (parsed != null) return ApiResult.Ok(parsed)
                return ApiResult.Failure("bad_response")
            } else {
                lastError = result.body?.optString("error")?.takeIf { it.isNotEmpty() }
                    ?: "http_${result.code}"
                if (result.code < 500) return ApiResult.Failure(lastError)
            }
            if (attempt + 1 < ATTEMPTS) sleepBetweenAttempts()
        }
        return ApiResult.Failure(lastError)
    }

    private fun execute(path: String, method: String = "GET", body: String? = null): HttpResult? {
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
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.use { readLimited(it) }.orEmpty()
            val json = if (raw.isEmpty()) null else runCatching { JSONObject(raw) }.getOrNull()
            HttpResult(code, json)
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
