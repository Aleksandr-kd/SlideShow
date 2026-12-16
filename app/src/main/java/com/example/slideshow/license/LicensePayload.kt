package com.example.slideshow.license

import org.json.JSONArray
import org.json.JSONObject

/**
 * Полезная нагрузка лицензии v1.
 *
 * Формат: `{v, kid, pkg, dev, plan, feat[], oid, iat, exp?}`.
 * `exp` (epoch ms) — срок действия Pro; отсутствует/0 — бессрочная лицензия
 * (совместимость с выдачами до годовой модели).
 * Сериализация — org.json (без внешних зависимостей).
 * Разбор устойчив к неизвестным полям: новая лицензия не должна ронять
 * старый APK, поэтому неизвестные ключи просто игнорируются.
 */
data class LicensePayload(
    val v: Int,
    val kid: String,
    val pkg: String,
    val dev: String,
    val plan: String,
    val feat: List<String>,
    val oid: String,
    val iat: Long,
    // 0 — бессрочная лицензия.
    val exp: Long
) {
    fun toJson(): String = JSONObject()
        .put("v", v)
        .put("kid", kid)
        .put("pkg", pkg)
        .put("dev", dev)
        .put("plan", plan)
        .put("feat", JSONArray(feat))
        .put("oid", oid)
        .put("iat", iat)
        .apply { if (exp > 0L) put("exp", exp) }
        .toString()

    companion object {
        const val VERSION = 1
        const val PLAN_PRO = "pro"

        /** Возвращает null на любой некорректной структуре — без исключений наружу. */
        fun parse(json: String): LicensePayload? {
            return try {
                val obj = JSONObject(json)
                val v = obj.optInt("v", 0)
                if (v <= 0) return null

                val kid = obj.strictString("kid") ?: return null
                val pkg = obj.strictString("pkg") ?: return null
                val dev = obj.strictString("dev") ?: return null
                val plan = obj.strictString("plan") ?: return null
                val oid = obj.strictString("oid") ?: return null

                val iat = when (val raw = obj.opt("iat")) {
                    is Number -> raw.toLong()
                    else -> return null
                }
                if (iat <= 0L) return null

                val exp = when (val raw = obj.opt("exp")) {
                    null -> 0L
                    is Number -> raw.toLong()
                    else -> return null
                }
                if (exp < 0L) return null

                val feat: List<String> = when (val raw = obj.opt("feat")) {
                    null -> emptyList()
                    is JSONArray -> {
                        val list = ArrayList<String>(raw.length())
                        for (i in 0 until raw.length()) {
                            val item = raw.opt(i)
                            if (item is String && item.isNotEmpty()) list.add(item)
                        }
                        list
                    }
                    else -> return null
                }

                LicensePayload(
                    v = v,
                    kid = kid,
                    pkg = pkg,
                    dev = dev,
                    plan = plan,
                    feat = feat,
                    oid = oid,
                    iat = iat,
                    exp = exp
                )
            } catch (e: Throwable) {
                null
            }
        }

        private fun JSONObject.strictString(key: String): String? {
            val value = opt(key) as? String ?: return null
            return value.takeIf { it.isNotEmpty() }
        }
    }
}
