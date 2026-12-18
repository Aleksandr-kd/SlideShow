package com.example.slideshow.license

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * 62.1: парсинг и верификация лицензии.
 *
 * Robolectric нужен из-за android.util.Base64/org.json в LicenseToken/LicensePayload.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = com.example.slideshow.TestApplication::class)
class LicenseVerifierTest {

    private val pkg = "com.example.slideshow"
    private val dev = "ABCDEFGHJK"
    private val keyPair: KeyPair = KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec("secp256r1")) }
        .generateKeyPair()
    private val verifier = LicenseVerifier(keyPair.public)

    private fun payloadJson(
        v: Int = LicensePayload.VERSION,
        kid: String = "k1",
        pkg: String = this.pkg,
        dev: String = this.dev,
        plan: String = LicensePayload.PLAN_PRO,
        oid: String = "ABCDEFGHJK",
        iat: Long = 1_700_000_000_000L,
        exp: Long = 0L
    ): String = JSONObject()
        .put("v", v)
        .put("kid", kid)
        .put("pkg", pkg)
        .put("dev", dev)
        .put("plan", plan)
        .put("feat", JSONArray())
        .put("oid", oid)
        .put("iat", iat)
        .apply { if (exp > 0L) put("exp", exp) }
        .toString()

    private fun sign(payload: String, key: PrivateKey = keyPair.private): String {
        val payloadBytes = payload.toByteArray(Charsets.UTF_8)
        val signature = Signature.getInstance("SHA256withECDSA").apply {
            initSign(key)
            update(payloadBytes)
        }.sign()
        val enc = Base64.getUrlEncoder().withoutPadding()
        return enc.encodeToString(payloadBytes) + "." + enc.encodeToString(signature)
    }

    @Test
    fun `валидная лицензия проходит проверку`() {
        val raw = sign(payloadJson())
        val payload = verifier.verify(raw, pkg, dev)
        assertNotNull(payload)
        assertEquals(LicensePayload.VERSION, payload!!.v)
        assertEquals(pkg, payload.pkg)
        assertEquals(dev, payload.dev)
        assertEquals(LicensePayload.PLAN_PRO, payload.plan)
    }

    @Test
    fun `чужой пакет отклоняется`() {
        assertNull(verifier.verify(sign(payloadJson(pkg = "com.other.app")), pkg, dev))
    }

    @Test
    fun `чужое устройство отклоняется`() {
        assertNull(verifier.verify(sign(payloadJson(dev = "ZZZZZZZZZZ")), pkg, dev))
    }

    @Test
    fun `неверный план отклоняется`() {
        assertNull(verifier.verify(sign(payloadJson(plan = "trial")), pkg, dev))
    }

    @Test
    fun `неверная версия формата отклоняется`() {
        assertNull(verifier.verify(sign(payloadJson(v = 2)), pkg, dev))
    }

    @Test
    fun `подделанный payload отклоняется`() {
        val raw = sign(payloadJson(dev = "ZZZZZZZZZZ"))
        // Подменяем payload на «правильный», оставив старую подпись.
        val signaturePart = raw.substringAfter('.')
        val enc = Base64.getUrlEncoder().withoutPadding()
        val forged = enc.encodeToString(payloadJson().toByteArray(Charsets.UTF_8)) + "." + signaturePart
        assertNull(verifier.verify(forged, pkg, dev))
    }

    @Test
    fun `подпись чужим ключом отклоняется`() {
        val other = KeyPairGenerator.getInstance("EC")
            .apply { initialize(ECGenParameterSpec("secp256r1")) }
            .generateKeyPair()
        assertNull(verifier.verify(sign(payloadJson(), other.private), pkg, dev))
    }

    @Test
    fun `parse возвращает null на мусоре`() {
        assertNull(LicenseToken.parse(null))
        assertNull(LicenseToken.parse(""))
        assertNull(LicenseToken.parse("garbage"))
        assertNull(LicenseToken.parse("a.b.c"))
        assertNull(LicenseToken.parse("...."))
    }

    @Test
    fun `parse читает exp и feat`() {
        val raw = sign(payloadJson(exp = 1_800_000_000_000L))
        val token = LicenseToken.parse(raw)
        assertNotNull(token)
        assertEquals(1_800_000_000_000L, token!!.payload.exp)
        assertEquals(0, token.payload.feat.size)
    }
}
