package com.example.slideshow.data

import android.content.Context
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.slideshow.model.MusicConfig
import com.example.slideshow.model.MusicSourceKind
import com.example.slideshow.model.MusicTrack
import com.example.slideshow.model.PlayOrder
import com.example.slideshow.model.Settings
import com.example.slideshow.model.SlideshowSession
import com.example.slideshow.model.StartButtonPosition
import com.example.slideshow.model.ThemeMode
import com.example.slideshow.model.PendingOrder
import com.example.slideshow.model.PurchaseRecord
import com.example.slideshow.model.TrialInfo
import com.example.slideshow.model.TransitionMode
import com.example.slideshow.model.SpeedPolicy
import com.example.slideshow.model.TransitionSpeed
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

// SEC-15: битый settings.preferences_pb (сбой питания, восстановление бэкапа,
// локальная подмена) не должен ронять приложение на старте. Пустые настройки
// лучше вечного краша; сами данные пользователя (фото/музыка) лежат отдельно.
private val Context.dataStore by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

class SettingsRepository(private val context: Context) {

    // Синхронный дубль network_gate_passed: позволяет на повторных запусках
    // сразу показать контент без экрана проверки (DataStore читается асинхронно).
    private val gatePrefs = context.getSharedPreferences("license_gate", Context.MODE_PRIVATE)

    private object Keys {
        val SPEED_MS = longPreferencesKey("speed_ms")
        val PLAY_ORDER = stringPreferencesKey("play_order")
        val THEME = stringPreferencesKey("theme")
        val TRANSITION = stringPreferencesKey("transition")
        val TRANSITION_SPEED = stringPreferencesKey("transition_speed")
        val START_BUTTON_POSITION = stringPreferencesKey("start_button_position")

        // Pro-фича «автозапуск при включении устройства».
        val AUTOSTART_ENABLED = booleanPreferencesKey("autostart_enabled")

        // Фоновая музыка: один общий формат для одного трека и для папки.
        val MUSIC_ENABLED = booleanPreferencesKey("music_enabled")
        val MUSIC_KIND = stringPreferencesKey("music_kind")
        val MUSIC_TRACKS = stringPreferencesKey("music_tracks")
        val MUSIC_SHUFFLE = booleanPreferencesKey("music_shuffle")
        val MUSIC_POSITION_INDEX = intPreferencesKey("music_position_index")
        val MUSIC_POSITION_MS = longPreferencesKey("music_position_ms")

        val SLIDESHOW_URIS = stringPreferencesKey("slideshow_uris")
        val SLIDESHOW_POSITION = intPreferencesKey("slideshow_position")
        val SLIDESHOW_CURRENT_URI = stringPreferencesKey("slideshow_current_uri")
        val SLIDESHOW_TOTAL = intPreferencesKey("slideshow_total")

        // Подписанный токен лицензии Pro (см. пакет license). Источник истины —
        // подпись: при каждом старте перепроверяется LicenseRepository.
        val PRO_LICENSE = stringPreferencesKey("pro_license")
        // Время последней успешной проверки /entitlement (полноценный отзыв,
        // 57.8): раз в сутки проверяем, не отозван ли заказ (возврат средств).
        val ENTITLEMENT_CHECKED_AT = longPreferencesKey("entitlement_checked_at")

        // Защита от отката часов (блок 56.4): максимальное виденное «настенное»
        // время устройства. Хранится в DataStore, а не в отдельном SharedPreferences,
        // чтобы сбрасывалось вместе с данными лицензии при переустановке.
        val MAX_SEEN_WALL_CLOCK = longPreferencesKey("max_seen_wall_clock")
        // Монотонная опора (блок 62.8): elapsedRealtime и номер загрузки на
        // момент, когда max_seen_wall_clock был взят с сервера.
        val MAX_SEEN_ELAPSED = longPreferencesKey("max_seen_elapsed")
        val MAX_SEEN_BOOT_COUNT = intPreferencesKey("max_seen_boot_count")
        // Первый запуск 3.2: реальный HTTPS-пинг сервера пройден один раз
        // (блок 56.3). Дальше интернет на старте не требуется.
        val NETWORK_GATE_PASSED = booleanPreferencesKey("network_gate_passed")

        // Триал 14 дней (блок 58.1): даты приходят с сервера и кешируются.
        val TRIAL_STARTED_AT = longPreferencesKey("trial_started_at")
        val TRIAL_UNTIL = longPreferencesKey("trial_until")
        // Экран «14 дней, все функции» показывается один раз.
        val TRIAL_WELCOME_SHOWN = booleanPreferencesKey("trial_welcome_shown")
        // Напоминания на 10-й и 14-й день (блок 58.2): 0 — нет, 1/2 — показано.
        val TRIAL_REMINDER_STAGE = intPreferencesKey("trial_reminder_stage")

        // Неоплаченный заказ (блоки 59.2, 59.3): JSON {oid, pay_url, amount_rub, created_at}.
        // Хранится до подтверждения оплаты; при перезапуске по нему проверяется /status.
        val PENDING_ORDER = stringPreferencesKey("pending_order")

        // «Мои покупки» (блок 59.4): JSON-массив записей, новые сверху.
        val PURCHASES = stringPreferencesKey("purchases")
    }

    val settings: Flow<Settings> = context.dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs ->
            Settings(
                speedMs = SpeedPolicy.coerce(prefs[Keys.SPEED_MS] ?: 5000L),
                playOrder = parsePlayOrder(prefs[Keys.PLAY_ORDER]),
                theme = parseTheme(prefs[Keys.THEME]),
                transition = parseTransition(prefs[Keys.TRANSITION]),
                transitionSpeed = parseTransitionSpeed(prefs[Keys.TRANSITION_SPEED]),
                startButtonPosition = parseStartButtonPosition(prefs[Keys.START_BUTTON_POSITION]),
                autostartEnabled = prefs[Keys.AUTOSTART_ENABLED] ?: false
            )
        }

    // ---- Фоновая музыка ----

    val musicConfig: Flow<MusicConfig> = context.dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs ->
            MusicConfig(
                kind = prefs[Keys.MUSIC_KIND]?.let { value ->
                    MusicSourceKind.entries.firstOrNull { it.name == value }
                },
                tracks = parseMusicTracks(prefs[Keys.MUSIC_TRACKS]),
                enabled = prefs[Keys.MUSIC_ENABLED] ?: true,
                shuffle = prefs[Keys.MUSIC_SHUFFLE] ?: false
            )
        }

    suspend fun getMusicConfig(): MusicConfig = musicConfig.first()

    suspend fun setMusicConfig(config: MusicConfig) {
        context.dataStore.edit { prefs ->
            prefs[Keys.MUSIC_ENABLED] = config.enabled
            prefs[Keys.MUSIC_SHUFFLE] = config.shuffle
            if (config.kind == null || config.tracks.isEmpty()) {
                prefs.remove(Keys.MUSIC_KIND)
                prefs.remove(Keys.MUSIC_TRACKS)
            } else {
                prefs[Keys.MUSIC_KIND] = config.kind.name
                prefs[Keys.MUSIC_TRACKS] = JSONArray().apply {
                    config.tracks.forEach { track ->
                        put(
                            JSONObject()
                                .put("uri", track.uri.toString())
                                .put("name", track.name)
                        )
                    }
                }.toString()
            }
        }
    }

    suspend fun setMusicEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.MUSIC_ENABLED] = enabled }
    }

    suspend fun setMusicShuffle(shuffle: Boolean) {
        context.dataStore.edit { it[Keys.MUSIC_SHUFFLE] = shuffle }
    }

    // Позиция трека на момент выхода из слайд-шоу. Нужна для варианта
    // «Продолжить музыку» и переживает смерть процесса.
    suspend fun saveMusicPosition(index: Int, positionMs: Long) {
        context.dataStore.edit {
            it[Keys.MUSIC_POSITION_INDEX] = index.coerceAtLeast(0)
            it[Keys.MUSIC_POSITION_MS] = positionMs.coerceAtLeast(0L)
        }
    }

    suspend fun loadMusicPosition(): Pair<Int, Long>? {
        val data = try {
            context.dataStore.data.first()
        } catch (e: Exception) {
            return null
        }
        val index = data[Keys.MUSIC_POSITION_INDEX] ?: return null
        val positionMs = data[Keys.MUSIC_POSITION_MS] ?: return null
        return index to positionMs
    }

    suspend fun clearMusicPosition() {
        context.dataStore.edit {
            it.remove(Keys.MUSIC_POSITION_INDEX)
            it.remove(Keys.MUSIC_POSITION_MS)
        }
    }

    private fun parseMusicTracks(raw: String?): List<MusicTrack> {
        if (raw.isNullOrEmpty()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val uri = runCatching { Uri.parse(obj.getString("uri")) }.getOrNull() ?: continue
                    // L-05: в DataStore допустимы только внутренние копии музыки.
                    // Подменённый файл настроек не должен заставить ExoPlayer
                    // открыть file:///... или http(s)://...
                    if (!isAllowedMusicUri(uri)) continue
                    val name = obj.optString("name").ifEmpty { uri.lastPathSegment ?: "Трек" }
                    add(MusicTrack(uri = uri, name = name))
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun isAllowedMusicUri(uri: Uri): Boolean {
        if (uri.scheme != "file") return false
        val path = uri.path ?: return false
        return runCatching {
            val root = File(context.filesDir, "music").canonicalFile
            val file = File(path).canonicalFile
            file.parentFile == root && file.isFile
        }.getOrDefault(false)
    }

    suspend fun setSpeed(speedMs: Long) {
        context.dataStore.edit { it[Keys.SPEED_MS] = SpeedPolicy.coerce(speedMs) }
    }

    suspend fun setPlayOrder(order: PlayOrder) {
        context.dataStore.edit { it[Keys.PLAY_ORDER] = order.name }
    }

    suspend fun setTheme(theme: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME] = theme.name }
    }

    suspend fun setTransition(transition: TransitionMode) {
        context.dataStore.edit { it[Keys.TRANSITION] = transition.name }
    }

    suspend fun setTransitionSpeed(speed: TransitionSpeed) {
        context.dataStore.edit { it[Keys.TRANSITION_SPEED] = speed.name }
    }

    suspend fun setStartButtonPosition(position: StartButtonPosition) {
        context.dataStore.edit { it[Keys.START_BUTTON_POSITION] = position.name }
    }

    // ---- Автозапуск (Pro, блок 61) ----

    suspend fun getAutostartEnabled(): Boolean = try {
        context.dataStore.data.first()[Keys.AUTOSTART_ENABLED] ?: false
    } catch (e: Exception) {
        false
    }

    suspend fun setAutostartEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTOSTART_ENABLED] = enabled }
    }

    private fun parsePlayOrder(value: String?): PlayOrder =
        PlayOrder.entries.firstOrNull { it.name == value } ?: PlayOrder.SEQUENTIAL

    private fun parseTheme(value: String?): ThemeMode =
        ThemeMode.entries.firstOrNull { it.name == value } ?: ThemeMode.SYSTEM

    private fun parseTransition(value: String?): TransitionMode =
        TransitionMode.entries.firstOrNull { it.name == value } ?: TransitionMode.CROSSFADE

    private fun parseTransitionSpeed(value: String?): TransitionSpeed =
        TransitionSpeed.entries.firstOrNull { it.name == value } ?: TransitionSpeed.SLOW

    private fun parseStartButtonPosition(value: String?): StartButtonPosition =
        StartButtonPosition.entries.firstOrNull { it.name == value } ?: StartButtonPosition.CENTER

    companion object {
        // FE-M5: границы живут в SpeedPolicy, здесь оставлены алиасы для совместимости.
        const val MIN_SPEED_MS = SpeedPolicy.MIN_MS
        const val MAX_SPEED_MS = SpeedPolicy.MAX_MS

        // «Мои покупки» (блок 59.4): не даём списку расти бесконечно.
        private const val MAX_PURCHASES = 20
    }

    // ---- Сессия слайд-шоу (для «продолжить с того места») ----

    suspend fun saveSlideshowState(uris: List<String>, position: Int, currentUri: String?, total: Int) {
        context.dataStore.edit {
            it[Keys.SLIDESHOW_URIS] = JSONArray().apply { uris.forEach { u -> put(u) } }.toString()
            it[Keys.SLIDESHOW_POSITION] = position
            it[Keys.SLIDESHOW_CURRENT_URI] = currentUri ?: ""
            it[Keys.SLIDESHOW_TOTAL] = total
        }
    }

    suspend fun loadSlideshowState(): SlideshowSession? {
        // Битый/недоступный DataStore не должен ронять экран выбора: сессии нет.
        val data = try {
            context.dataStore.data.first()
        } catch (e: Exception) {
            return null
        }
        val raw = data[Keys.SLIDESHOW_URIS] ?: return null
        val uris = runCatching {
            val arr = JSONArray(raw)
            buildList { for (i in 0 until arr.length()) add(arr.getString(i)) }
        }.getOrElse { return null }
        return SlideshowSession(
            uris = uris,
            position = data[Keys.SLIDESHOW_POSITION] ?: 0,
            currentUri = data[Keys.SLIDESHOW_CURRENT_URI]?.takeIf { it.isNotEmpty() },
            total = data[Keys.SLIDESHOW_TOTAL] ?: uris.size
        )
    }

    suspend fun clearSlideshowState() {
        context.dataStore.edit {
            it.remove(Keys.SLIDESHOW_URIS)
            it.remove(Keys.SLIDESHOW_POSITION)
            it.remove(Keys.SLIDESHOW_CURRENT_URI)
            it.remove(Keys.SLIDESHOW_TOTAL)
        }
    }

    // ---- Лицензия Pro ----

    /** Сохранённый токен лицензии; null — лицензии нет. */
    val proLicense: Flow<String?> = context.dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it[Keys.PRO_LICENSE] }

    suspend fun saveProLicense(raw: String) {
        context.dataStore.edit { it[Keys.PRO_LICENSE] = raw }
    }

    suspend fun clearProLicense() {
        context.dataStore.edit { it.remove(Keys.PRO_LICENSE) }
    }

    /** Сохранённый токен лицензии (для синхронной проверки состояния). */
    suspend fun getProLicense(): String? = try {
        context.dataStore.data.first()[Keys.PRO_LICENSE]
    } catch (e: Exception) {
        null
    }

    // ---- Периодическая проверка отзыва (57.8) ----

    /** Время последней успешной проверки /entitlement; 0 — не проверялось. */
    suspend fun getEntitlementCheckedAt(): Long = try {
        context.dataStore.data.first()[Keys.ENTITLEMENT_CHECKED_AT] ?: 0L
    } catch (e: Exception) {
        0L
    }

    suspend fun setEntitlementCheckedAt(epochMs: Long) {
        context.dataStore.edit { it[Keys.ENTITLEMENT_CHECKED_AT] = epochMs }
    }

    // ---- Триал 14 дней (блоки 58.1, 58.2) ----

    /** Даты триала из кеша; null — триал ещё не запускался. */
    val trialInfo: Flow<TrialInfo?> = context.dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs -> prefs.readTrial() }

    suspend fun getTrialInfo(): TrialInfo? = try {
        context.dataStore.data.first().readTrial()
    } catch (e: Exception) {
        null
    }

    suspend fun saveTrial(info: TrialInfo) {
        context.dataStore.edit {
            it[Keys.TRIAL_STARTED_AT] = info.startedAt
            it[Keys.TRIAL_UNTIL] = info.until
        }
    }

    suspend fun isTrialWelcomeShown(): Boolean = try {
        context.dataStore.data.first()[Keys.TRIAL_WELCOME_SHOWN] ?: false
    } catch (e: Exception) {
        false
    }

    suspend fun setTrialWelcomeShown() {
        context.dataStore.edit { it[Keys.TRIAL_WELCOME_SHOWN] = true }
    }

    suspend fun getTrialReminderStage(): Int = try {
        context.dataStore.data.first()[Keys.TRIAL_REMINDER_STAGE] ?: 0
    } catch (e: Exception) {
        0
    }

    suspend fun setTrialReminderStage(stage: Int) {
        context.dataStore.edit { it[Keys.TRIAL_REMINDER_STAGE] = stage }
    }

    private fun androidx.datastore.preferences.core.Preferences.readTrial(): TrialInfo? {
        val startedAt = this[Keys.TRIAL_STARTED_AT] ?: 0L
        val until = this[Keys.TRIAL_UNTIL] ?: 0L
        return if (startedAt > 0L && until > startedAt) TrialInfo(startedAt, until) else null
    }

    // ---- Заказ в ожидании оплаты (блоки 59.2, 59.3) ----

    val pendingOrder: Flow<PendingOrder?> = context.dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it.readPendingOrder() }

    suspend fun getPendingOrder(): PendingOrder? = try {
        context.dataStore.data.first().readPendingOrder()
    } catch (e: Exception) {
        null
    }

    suspend fun savePendingOrder(order: PendingOrder) {
        val json = JSONObject()
            .put("oid", order.oid)
            .put("pay_url", order.payUrl)
            .put("amount_rub", order.amountRub)
            .put("created_at", order.createdAt)
            .toString()
        context.dataStore.edit { it[Keys.PENDING_ORDER] = json }
    }

    suspend fun clearPendingOrder() {
        context.dataStore.edit { it.remove(Keys.PENDING_ORDER) }
    }

    // ---- Мои покупки (блок 59.4) ----

    val purchases: Flow<List<PurchaseRecord>> = context.dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it.readPurchases() }

    suspend fun getPurchases(): List<PurchaseRecord> = try {
        context.dataStore.data.first().readPurchases()
    } catch (e: Exception) {
        emptyList()
    }

    /**
     * Атомарно меняет список покупок в одной транзакции DataStore: без
     * read-modify-write гонок между параллельными обновлениями статуса.
     */
    suspend fun updatePurchases(transform: (List<PurchaseRecord>) -> List<PurchaseRecord>) {
        context.dataStore.edit { prefs ->
            val updated = transform(prefs.readPurchases())
                .sortedByDescending { maxOf(it.paidAt, it.createdAt) }
                .take(MAX_PURCHASES)
            prefs[Keys.PURCHASES] = serializePurchases(updated)
        }
    }

    suspend fun upsertPurchase(record: PurchaseRecord) {
        updatePurchases { list ->
            list.filterNot { it.oid == record.oid } + record
        }
    }

    /**
     * Импорт заказов с сервера после переустановки (блок 59.5): «Мои покупки»
     * должны появиться, даже когда локальный DataStore пуст. Локальные записи,
     * которых нет в ответе, не удаляем.
     */
    suspend fun importPurchases(records: List<PurchaseRecord>) {
        if (records.isEmpty()) return
        updatePurchases { list ->
            val byOid = list.associateBy { it.oid }.toMutableMap()
            for (record in records) {
                val existing = byOid[record.oid]
                byOid[record.oid] = if (existing == null) {
                    record
                } else {
                    record.copy(
                        createdAt = existing.createdAt.takeIf { it > 0L } ?: record.createdAt,
                        paidAt = existing.paidAt.takeIf { it > 0L } ?: record.paidAt,
                        amountRub = existing.amountRub.takeIf { it.isNotEmpty() } ?: record.amountRub,
                        status = if (existing.status == "promo") existing.status else record.status
                    )
                }
            }
            byOid.values.toList()
        }
    }

    private fun androidx.datastore.preferences.core.Preferences.readPurchases(): List<PurchaseRecord> {
        val raw = this[Keys.PURCHASES] ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val oid = item.optString("oid", "")
                    if (oid.isEmpty()) continue
                    add(
                        PurchaseRecord(
                            oid = oid,
                            createdAt = item.optLong("created_at", 0L),
                            paidAt = item.optLong("paid_at", 0L),
                            status = item.optString("status", ""),
                            amountRub = item.optString("amount_rub", "499.00")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun serializePurchases(list: List<PurchaseRecord>): String {
        val arr = JSONArray()
        for (item in list) {
            arr.put(
                JSONObject()
                    .put("oid", item.oid)
                    .put("created_at", item.createdAt)
                    .put("paid_at", item.paidAt)
                    .put("status", item.status)
                    .put("amount_rub", item.amountRub)
            )
        }
        return arr.toString()
    }

    private fun androidx.datastore.preferences.core.Preferences.readPendingOrder(): PendingOrder? {
        val raw = this[Keys.PENDING_ORDER] ?: return null
        return runCatching {
            val json = JSONObject(raw)
            val oid = json.optString("oid", "")
            if (oid.isEmpty()) {
                null
            } else {
                PendingOrder(
                    oid = oid,
                    payUrl = json.optString("pay_url", ""),
                    amountRub = json.optString("amount_rub", "499.00"),
                    createdAt = json.optLong("created_at", 0L)
                )
            }
        }.getOrNull()
    }

    // ---- Гейт первого запуска и защита часов (блок 56) ----

    /** Максимальное виденное настенное время устройства (epoch ms); 0 — ещё не записано. */
    suspend fun getMaxSeenWallClock(): Long = try {
        context.dataStore.data.first()[Keys.MAX_SEEN_WALL_CLOCK] ?: 0L
    } catch (e: Exception) {
        0L
    }

    suspend fun getMaxSeenElapsed(): Long = try {
        context.dataStore.data.first()[Keys.MAX_SEEN_ELAPSED] ?: 0L
    } catch (e: Exception) {
        0L
    }

    suspend fun getMaxSeenBootCount(): Int = try {
        context.dataStore.data.first()[Keys.MAX_SEEN_BOOT_COUNT] ?: 0
    } catch (e: Exception) {
        0
    }

    /** Номер текущей загрузки ОС; 0 — недоступен. */
    fun getBootCount(): Int = try {
        AndroidSettings.Global.getInt(
            context.contentResolver,
            AndroidSettings.Global.BOOT_COUNT,
            0
        )
    } catch (e: Exception) {
        0
    }

    /**
     * Сохранить опору часов: настенное время (сервер или локальное),
     * монотонное elapsedRealtime и номер загрузки — одной записью.
     */
    suspend fun setMaxSeenAnchor(epochMs: Long, elapsedMs: Long, bootCount: Int) {
        context.dataStore.edit {
            it[Keys.MAX_SEEN_WALL_CLOCK] = epochMs
            it[Keys.MAX_SEEN_ELAPSED] = elapsedMs
            it[Keys.MAX_SEEN_BOOT_COUNT] = bootCount
        }
    }

    suspend fun isNetworkGatePassed(): Boolean = try {
        context.dataStore.data.first()[Keys.NETWORK_GATE_PASSED] ?: false
    } catch (e: Exception) {
        false
    }

    suspend fun setNetworkGatePassed() {
        gatePrefs.edit().putBoolean("network_gate_passed", true).apply()
        context.dataStore.edit { it[Keys.NETWORK_GATE_PASSED] = true }
    }

    /** Синхронная проверка для первого кадра: сетевой гейт уже пройден. */
    fun isNetworkGatePassedFast(): Boolean =
        gatePrefs.getBoolean("network_gate_passed", false)
}
