package dev.iwai.music

import android.media.audiofx.Equalizer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import android.media.AudioManager
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * Media3 playback engine. Audio effects are attached to a generated audio session.
 */
class IwaiPlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    @UnstableApi
    override fun onCreate() {
        super.onCreate()
        val sessionId = (getSystemService(AUDIO_SERVICE) as AudioManager).generateAudioSessionId()
        val player = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                true
            )
            setHandleAudioBecomingNoisy(true)
            if (sessionId != C.AUDIO_SESSION_ID_UNSET) setAudioSessionId(sessionId)
        }
        activeAudioSessionId = sessionId
        activeEqualizer = if (sessionId != C.AUDIO_SESSION_ID_UNSET) {
            runCatching {
                Equalizer(0, sessionId).apply {
                    val preferences = getSharedPreferences(EQ_PREFERENCES, MODE_PRIVATE)
                    enabled = preferences.getBoolean(EQ_ENABLED, true)
                    repeat(numberOfBands.toInt()) { band ->
                        val key = "$EQ_BAND_PREFIX$band"
                        if (preferences.contains(key)) {
                            val level = preferences.getInt(key, 0)
                                .coerceIn(bandLevelRange[0].toInt(), bandLevelRange[1].toInt())
                            setBandLevel(band.toShort(), level.toShort())
                        }
                    }
                }
            }.getOrNull()
        } else null
        pendingPreferences = getSharedPreferences(EQ_PREFERENCES, MODE_PRIVATE)
        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    @UnstableApi
    override fun onDestroy() {
        runCatching { activeEqualizer?.release() }
        activeEqualizer = null
        pendingPreferences = null
        activeAudioSessionId = C.AUDIO_SESSION_ID_UNSET
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    companion object {
        private const val EQ_PREFERENCES = "iwai_equalizer"
        private const val EQ_ENABLED = "enabled"
        private const val EQ_BAND_PREFIX = "band_"

        @Volatile private var activeEqualizer: Equalizer? = null
        @Volatile var activeAudioSessionId: Int = -1
            private set

        fun equalizerAvailable(): Boolean = activeEqualizer != null
        fun equalizerBandCount(): Int = runCatching { activeEqualizer?.numberOfBands?.toInt() ?: 0 }.getOrDefault(0)
        fun equalizerLevelRange(): IntRange {
            val range = runCatching { activeEqualizer?.bandLevelRange }.getOrNull() ?: return -1500..1500
            return range[0].toInt()..range[1].toInt()
        }
        fun equalizerBandLevel(band: Int): Int =
            runCatching { activeEqualizer?.getBandLevel(band.toShort())?.toInt() ?: 0 }.getOrDefault(0)
        fun setEqualizerBandLevel(band: Int, level: Int) {
            val equalizer = activeEqualizer ?: return
            if (band !in 0 until equalizer.numberOfBands.toInt()) return
            val safeLevel = level.coerceIn(equalizerLevelRange())
            runCatching { equalizer.setBandLevel(band.toShort(), safeLevel.toShort()) }
                .onSuccess {
                    // Persist only the user-adjusted band; other bands keep their device defaults.
                    // The service restores values after recreating the audio session.
                    equalizer.javaClass // Keep the operation guarded against unsupported effects.
                    pendingPreferences?.edit()?.putInt("$EQ_BAND_PREFIX$band", safeLevel)?.apply()
                }
        }
        fun equalizerCenterFrequencyKhz(band: Int): Float =
            runCatching { (activeEqualizer?.getCenterFreq(band.toShort()) ?: 0) / 1_000_000f }.getOrDefault(0f)
        fun equalizerEnabled(): Boolean = runCatching { activeEqualizer?.enabled == true }.getOrDefault(false)
        private var pendingPreferences: android.content.SharedPreferences? = null

        fun setEqualizerEnabled(enabled: Boolean) {
            runCatching { activeEqualizer?.enabled = enabled }
            pendingPreferences?.edit()?.putBoolean(EQ_ENABLED, enabled)?.apply()
        }
    }
}
