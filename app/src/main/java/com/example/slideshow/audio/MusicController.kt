package com.example.slideshow.audio

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.example.slideshow.model.MusicConfig
import java.io.File

/**
 * Управляет фоновой музыкой слайд-шоу.
 *
 * Плеер живёт на уровне приложения, но звук включается ТОЛЬКО когда активно
 * слайд-шоу и его таймер не на паузе. Все решения о воспроизведении принимает
 * SlideshowViewModel — здесь только состояние ExoPlayer и обработка ошибок.
 */
class MusicController(context: Context) {

    /** Позиция в плейлисте, с которой можно продолжить воспроизведение. */
    data class MusicPosition(val index: Int, val positionMs: Long)
    private val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            true // системный audio focus: звонок/другое приложение заглушит музыку
        )
        .build()
        .apply { repeatMode = Player.REPEAT_MODE_ALL }

    private var config = MusicConfig()
    private var desiredPlaying = false
    private var consecutiveErrors = 0
    // Выбор из диалога запуска имеет приоритет над сохранённым flags на время
    // этого показа; иначе гонка DataStore-потока могла бы откатить переключатель.
    private var enabledOverride: Boolean? = null
    // stop() очищает media items — при следующем запуске их надо загрузить заново,
    // даже если список треков в конфиге не изменился.
    private var mediaReady = false
    // Позиция, на которой остановился прошлый показ: нужна для варианта
    // «Продолжить музыку» в диалоге запуска.
    private var savedPosition: MusicPosition? = null
    // Отложенный seek: плеер мог быть ещё не готов (configure/prepare идут
    // асинхронно), поэтому применяем позицию, когда медиа уже загружено.
    private var pendingSeek: MusicPosition? = null
    // Активна ли сессия показа. После stop() повторные вызовы и эмиссии
    // DataStore не должны пересоздавать плеер и затирать сохранённую позицию.
    private var sessionActive = false
    private val musicRoot = File(context.applicationContext.filesDir, "music").canonicalFile

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Имя файла/URI не логируем (SEC-10).
                Log.w("Music", "Playback error: ${error.errorCode}")
                consecutiveErrors++
                // Для плейлиста даём несколько попыток: подряд могут идти два
                // битых файла, это не повод глушить музыку до конца показа.
                val limit = if (config.tracks.size <= 1) 1 else MAX_SKIPPED_IN_A_ROW
                if (consecutiveErrors >= limit) {
                    desiredPlaying = false
                    player.pause()
                } else {
                    // Битый трек в плейлисте пропускаем, не останавливая показ.
                    // После ошибки плеер в IDLE — без prepare() следующий трек
                    // не загрузится и музыка просто замолчит.
                    player.seekToNextMediaItem()
                    player.prepare()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    consecutiveErrors = 0
                    // prepare() асинхронный: play() мог прийти ДО того, как плеер
                    // вышел из IDLE, и тогда трек не стартовал бы вообще.
                    // Договариваем запуск здесь, когда плеер действительно готов.
                    applyState()
                }
            }
        })
    }

    /** Новый показ: разрешаем загрузку медиа и повторные configure. */
    fun beginSession() {
        sessionActive = true
    }

    fun configure(newConfig: MusicConfig) {
        if (!sessionActive) return
        val effective = enabledOverride?.let { newConfig.copy(enabled = it) } ?: newConfig
        // L-05: даже если DataStore подменён, ExoPlayer не должен открывать
        // произвольный file/content/http URI. Разрешены только копии внутри
        // filesDir/music, созданные MusicRepository.
        val safeTracks = effective.tracks.filter { isAllowedMusicUri(it.uri) }
        val safeConfig = if (safeTracks.size == effective.tracks.size) {
            effective
        } else {
            effective.copy(tracks = safeTracks)
        }
        val tracksChanged = !mediaReady ||
            safeConfig.tracks.map { it.uri } != config.tracks.map { it.uri }
        config = safeConfig
        player.shuffleModeEnabled = safeConfig.shuffle
        if (tracksChanged) {
            consecutiveErrors = 0
            player.stop()
            player.setMediaItems(safeConfig.tracks.map { MediaItem.fromUri(it.uri) })
            mediaReady = safeConfig.tracks.isNotEmpty()
            if (mediaReady) player.prepare()
            applyPendingSeek()
        }
        applyState()
    }

    private fun isAllowedMusicUri(uri: Uri): Boolean {
        if (uri.scheme != "file") return false
        val path = uri.path ?: return false
        return runCatching {
            val file = File(path).canonicalFile
            file.parentFile == musicRoot && file.isFile
        }.getOrDefault(false)
    }

    fun setEnabled(enabled: Boolean) {
        enabledOverride = enabled
        config = config.copy(enabled = enabled)
        applyState()
    }

    fun play() {
        desiredPlaying = true
        applyState()
    }

    fun pause() {
        desiredPlaying = false
        applyState()
    }

    fun stop() {
        // Фиксируем позицию ДО stop(): после clearMediaItems её уже не узнать.
        // Даже если вызывающий не сохранит её в DataStore, «Продолжить музыку»
        // внутри текущего процесса сработает.
        // Позицию фиксируем только один раз, в рамках активной сессии.
        // Второй stop() (onDispose → onCleared) уже не должен её затирать.
        if (sessionActive) {
            savedPosition = capturePosition() ?: savedPosition
            sessionActive = false
        }
        desiredPlaying = false
        mediaReady = false
        // Сеанс показа закончился — настройка из диалога больше не должна
        // перекрывать значение, сохранённое в DataStore.
        enabledOverride = null
        player.stop()
        player.clearMediaItems()
    }

    /** Текущая позиция трека для сохранения между сеансами. */
    fun capturePosition(): MusicPosition? {
        if (config.tracks.isEmpty()) return null
        if (!mediaReady) return savedPosition
        val index = player.currentMediaItemIndex
        if (index < 0 || index >= config.tracks.size) return savedPosition
        return MusicPosition(index, player.currentPosition.coerceAtLeast(0L))
    }

    /** «Продолжить музыку»: встать на сохранённую позицию и играть дальше. */
    fun resumeFrom(position: MusicPosition?) {
        if (position == null) {
            restartFromBeginning()
            return
        }
        savedPosition = position
        pendingSeek = position
        if (mediaReady) applyPendingSeek()
    }

    /** «Музыка с начала»: сбросить сохранённую позицию и начать первый трек. */
    fun restartFromBeginning() {
        savedPosition = null
        pendingSeek = null
        if (mediaReady) player.seekToDefaultPosition()
    }

    private fun applyPendingSeek() {
        val position = pendingSeek ?: return
        if (config.tracks.isEmpty()) {
            pendingSeek = null
            return
        }
        pendingSeek = null
        val index = position.index.coerceIn(0, config.tracks.lastIndex)
        player.seekTo(index, position.positionMs.coerceAtLeast(0L))
    }

    fun release() {
        player.release()
    }

    private fun applyState() {
        if (!config.enabled || config.tracks.isEmpty() || !desiredPlaying) {
            if (player.isPlaying) player.pause()
            return
        }
        // play() на STATE_IDLE (ещё не prepare) не даёт звука: ждём STATE_READY,
        // колбэк onPlaybackStateChanged вызовет applyState повторно.
        if (!player.isPlaying && player.playbackState == Player.STATE_READY) player.play()
    }

    private companion object {
        // Сколько битых файлов подряд пропускаем, прежде чем признать, что
        // играть нечего. Больше — риск бесконечного цикла переключений.
        const val MAX_SKIPPED_IN_A_ROW = 5
    }
}
