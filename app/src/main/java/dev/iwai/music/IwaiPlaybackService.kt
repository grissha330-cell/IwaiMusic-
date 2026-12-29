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

    @androidx.annotation.OptIn(markerClass = [UnstableApi::class])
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
            runCatching { Equalizer(0, sessionId).apply { enabled = true } }.getOrNull()
        } else null
        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        runCatching { activeEqualizer?.release() }
        activeEqualizer = null
        activeAudioSessionId = C.AUDIO_SESSION_ID_UNSET
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    companion object {
        @Volatile private var activeEqualizer: Equalizer? = null
        @Volatile var activeAudioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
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
            runCatching { activeEqualizer?.setBandLevel(band.toShort(), level.coerceIn(equalizerLevelRange()).toShort()) }
        }
        fun equalizerCenterFrequencyKhz(band: Int): Float =
            runCatching { (activeEqualizer?.getCenterFreq(band.toShort()) ?: 0) / 1_000_000f }.getOrDefault(0f)
        fun equalizerEnabled(): Boolean = runCatching { activeEqualizer?.enabled == true }.getOrDefault(false)
        fun setEqualizerEnabled(enabled: Boolean) { runCatching { activeEqualizer?.enabled = enabled } }
    }
}
