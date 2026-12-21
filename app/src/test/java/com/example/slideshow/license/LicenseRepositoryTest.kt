package com.example.slideshow.license

import com.example.slideshow.data.SettingsRepository
import com.example.slideshow.model.TrialInfo
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * 62.1: идемпотентность состояний лицензии.
 *
 * Проверяем, что повторные вызовы не дёргают сеть, что отзыв снимает Pro,
 * а любой не-Pro пользователь (в том числе после обновления со старой версии,
 * без отдельного grandfathering) получает обычный 14-дневный триал.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = com.example.slideshow.TestApplication::class)
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LicenseRepositoryTest {

    private val pkg = "com.example.slideshow"
    private val dev = "ABCDEFGHJK"
    private val keyPair: KeyPair = KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec("secp256r1")) }
        .generateKeyPair()

    private fun license(exp: Long = 0L): String {
        val payload = org.json.JSONObject()
            .put("v", LicensePayload.VERSION)
            .put("kid", "k1")
            .put("pkg", pkg)
            .put("dev", dev)
            .put("plan", LicensePayload.PLAN_PRO)
            .put("feat", org.json.JSONArray())
            .put("oid", "ABCDEFGHJK")
            .put("iat", 1_700_000_000_000L)
            .apply { if (exp > 0L) put("exp", exp) }
            .toString()
        val bytes = payload.toByteArray(Charsets.UTF_8)
        val sig = Signature.getInstance("SHA256withECDSA").apply {
            initSign(keyPair.private)
            update(bytes)
        }.sign()
        val enc = Base64.getUrlEncoder().withoutPadding()
        return enc.encodeToString(bytes) + "." + enc.encodeToString(sig)
    }

    private fun repo(
        settings: SettingsRepository,
        api: LicenseApi,
        scope: CoroutineScope
    ): LicenseRepository = LicenseRepository(
        settingsRepository = settings,
        verifier = LicenseVerifier(keyPair.public),
        expectedPackage = pkg,
        expectedDev = dev,
        licenseApi = api,
        scope = scope,
        nowProvider = { 1_000L }
    )

    private fun stubFlows(settings: SettingsRepository, raw: String?, trial: TrialInfo?) {
        every { settings.proLicense } returns flowOf(raw)
        every { settings.trialInfo } returns flowOf(trial)
    }

    @Test
    fun `startTrialIfNeeded при Pro не дёргает сеть`() = runTest {
        val settings = mockk<SettingsRepository>(relaxed = true)
        val api = mockk<LicenseApi>(relaxed = true)
        val raw = license()
        stubFlows(settings, raw, null)
        coEvery { settings.getProLicense() } returns raw
        coEvery { settings.getTrialInfo() } returns null

        val repository = repo(settings, api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        assertTrue(repository.startTrialIfNeeded())
        coVerify(exactly = 0) { api.startTrial(any()) }
    }

    @Test
    fun `startTrialIfNeeded при существующем триале не дёргает сеть`() = runTest {
        val settings = mockk<SettingsRepository>(relaxed = true)
        val api = mockk<LicenseApi>(relaxed = true)
        val trial = TrialInfo(startedAt = 1L, until = 9_999_999_999_999L)
        stubFlows(settings, null, trial)
        coEvery { settings.getProLicense() } returns null
        coEvery { settings.getTrialInfo() } returns trial

        val repository = repo(settings, api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        assertTrue(repository.startTrialIfNeeded())
        coVerify(exactly = 0) { api.startTrial(any()) }
    }

    @Test
    fun `не-Pro пользователь без триала получает триал через trial start`() = runTest {
        val settings = mockk<SettingsRepository>(relaxed = true)
        val api = mockk<LicenseApi>(relaxed = true)
        stubFlows(settings, null, null)
        coEvery { settings.getProLicense() } returns null
        coEvery { settings.getTrialInfo() } returns null
        val started = TrialStartResult(startedAt = 1_000L, until = 1_000L + 14L * 24 * 60 * 60 * 1000)
        coEvery { api.startTrial(dev) } returns started

        val repository = repo(settings, api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        assertTrue(repository.startTrialIfNeeded())
        coVerify(exactly = 1) { api.startTrial(dev) }
        coVerify(exactly = 1) { settings.saveTrial(TrialInfo(started.startedAt, started.until)) }
    }

    @Test
    fun `ошибка trial start не сохраняет триал`() = runTest {
        val settings = mockk<SettingsRepository>(relaxed = true)
        val api = mockk<LicenseApi>(relaxed = true)
        stubFlows(settings, null, null)
        coEvery { settings.getProLicense() } returns null
        coEvery { settings.getTrialInfo() } returns null
        coEvery { api.startTrial(dev) } returns null

        val repository = repo(settings, api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        assertFalse(repository.startTrialIfNeeded())
        coVerify(exactly = 0) { settings.saveTrial(any()) }
    }

    @Test
    fun `после старта триала состояние Trial, а не бесплатный Pro`() = runTest {
        val settings = mockk<SettingsRepository>(relaxed = true)
        val api = mockk<LicenseApi>(relaxed = true)
        val trial = TrialInfo(startedAt = 1_000L, until = 10_000L)
        stubFlows(settings, null, trial)
        coEvery { settings.getProLicense() } returns null
        coEvery { settings.getTrialInfo() } returns trial

        val repository = repo(settings, api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        assertTrue(repository.currentState(nowMs = 5_000L) is LicenseState.Trial)
    }

    @Test
    fun `без лицензии и триала состояние Demo`() = runTest {
        val settings = mockk<SettingsRepository>(relaxed = true)
        val api = mockk<LicenseApi>(relaxed = true)
        stubFlows(settings, null, null)
        coEvery { settings.getProLicense() } returns null
        coEvery { settings.getTrialInfo() } returns null

        val repository = repo(settings, api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        assertFalse(repository.currentState(nowMs = 5_000L) is LicenseState.Pro)
        assertFalse(repository.currentState(nowMs = 5_000L) is LicenseState.Trial)
    }

    @Test
    fun `restoreFromServer идемпотентен - сеть один раз`() = runTest {
        val settings = mockk<SettingsRepository>(relaxed = true)
        val api = mockk<LicenseApi>(relaxed = true)
        stubFlows(settings, null, null)
        coEvery { settings.getProLicense() } returns null
        coEvery { settings.getTrialInfo() } returns null
        coEvery { api.entitlement(any()) } returns ApiResult.Ok(
            EntitlementResult(pro = false, oid = null, license = null, orders = emptyList(), revoked = false)
        )

        val repository = repo(settings, api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        assertFalse(repository.restoreFromServer())
        assertFalse(repository.restoreFromServer())
        coVerify(exactly = 1) { api.entitlement(any()) }
    }

    @Test
    fun `checkRevocationIfStale снимает Pro при revoked`() = runTest {
        val settings = mockk<SettingsRepository>(relaxed = true)
        val api = mockk<LicenseApi>(relaxed = true)
        val raw = license()
        stubFlows(settings, raw, null)
        coEvery { settings.getProLicense() } returns raw
        coEvery { settings.getTrialInfo() } returns null
        coEvery { settings.getEntitlementCheckedAt() } returns 0L
        coEvery { api.entitlement(any()) } returns ApiResult.Ok(
            EntitlementResult(pro = false, oid = null, license = null, orders = emptyList(), revoked = true)
        )

        val repository = repo(settings, api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        assertTrue(repository.checkRevocationIfStale(nowMs = 1_000L))
        coVerify { settings.clearProLicense() }
    }

    @Test
    fun `checkRevocationIfStale не снимает Pro без revoked`() = runTest {
        val settings = mockk<SettingsRepository>(relaxed = true)
        val api = mockk<LicenseApi>(relaxed = true)
        val raw = license()
        stubFlows(settings, raw, null)
        coEvery { settings.getProLicense() } returns raw
        coEvery { settings.getTrialInfo() } returns null
        coEvery { settings.getEntitlementCheckedAt() } returns 0L
        coEvery { api.entitlement(any()) } returns ApiResult.Ok(
            EntitlementResult(pro = true, oid = "ABCDEFGHJK", license = raw, orders = emptyList(), revoked = false)
        )

        val repository = repo(settings, api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))
        assertFalse(repository.checkRevocationIfStale(nowMs = 1_000L))
        coVerify(exactly = 0) { settings.clearProLicense() }
    }
}
