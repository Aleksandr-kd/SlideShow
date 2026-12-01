package com.example.slideshow.audio

import android.content.Context
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.example.slideshow.model.MusicConfig

/**
 * Управляет фоновой музыкой слайд-шоу.
 *
 * Плеер живёт на уровне приложения, но звук включается ТОЛЬКО когда активно
 * слайд-шоу и его таймер не на паузе. Все решения о воспроизведении принимает
 * SlideshowViewModel — здесь только состояние ExoPlayer и обработка ошибок.
 */
class MusicController(context: Context) {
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

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // Имя файла/URI не логируем (SEC-10).
                Log.w("Music", "Playback error: ${error.errorCode}")
                consecutiveErrors++
                if (consecutiveErrors >= 2 || config.tracks.size <= 1) {
                    desiredPlaying = false
                    player.pause()
                } else {
                    // Битый трек в плейлисте пропускаем, не останавливая показ.
                    player.seekToNextMediaItem()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) consecutiveErrors = 0
            }
        })
    }

    fun configure(newConfig: MusicConfig) {
        val effective = enabledOverride?.let { newConfig.copy(enabled = it) } ?: newConfig
        val tracksChanged = !mediaReady ||
            effective.tracks.map { it.uri } != config.tracks.map { it.uri }
        config = effective
        player.shuffleModeEnabled = effective.shuffle
        if (tracksChanged) {
            consecutiveErrors = 0
            player.stop()
            player.setMediaItems(effective.tracks.map { MediaItem.fromUri(it.uri) })
            mediaReady = effective.tracks.isNotEmpty()
            if (mediaReady) player.prepare()
        }
        applyState()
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
        desiredPlaying = false
        mediaReady = false
        // Сеанс показа закончился — настройка из диалога больше не должна
        // перекрывать значение, сохранённое в DataStore.
        enabledOverride = null
        player.stop()
        player.clearMediaItems()
    }

    fun release() {
        player.release()
    }

    private fun applyState() {
        if (!config.enabled || config.tracks.isEmpty() || !desiredPlaying) {
            if (player.isPlaying) player.pause()
            return
        }
        if (!player.isPlaying && player.playbackState != Player.STATE_IDLE) player.play()
    }
}
