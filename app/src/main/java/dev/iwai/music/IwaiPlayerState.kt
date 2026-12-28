package dev.iwai.music

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

/**
 * Lifecycle-aware bridge between Compose and the app's MediaSessionService.
 * Audio URIs are supplied by the user through Android's document picker.
 */
class IwaiPlayerState internal constructor(private val context: Context) {
    var isConnected by mutableStateOf(false)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var title by mutableStateOf("Ничего не воспроизводится")
        private set
    var artist by mutableStateOf("Выбери аудиофайл на устройстве")
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var hasNext by mutableStateOf(false)
        private set
    var hasPrevious by mutableStateOf(false)
        private set

    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) = syncState()
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = syncState()
        override fun onPlaybackStateChanged(playbackState: Int) = syncState()
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = syncState()
        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = syncState()
    }

    fun connect() {
        if (controllerFuture != null) return
        val token = SessionToken(context, ComponentName(context, IwaiPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener({
            runCatching { future.get() }.onSuccess { connected ->
                controller = connected
                connected.addListener(listener)
                syncState()
            }
        }, java.util.concurrent.Executor { command -> android.os.Handler(android.os.Looper.getMainLooper()).post(command) })
    }

    fun disconnect() {
        controller?.removeListener(listener)
        controller = null
        controllerFuture?.let(MediaController::releaseFuture)
        controllerFuture = null
        isConnected = false
    }

    fun playUris(uris: List<Uri>) {
        val active = controller ?: return
        if (uris.isEmpty()) return
        val items = uris.map { uri ->
            val displayName = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.getOrNull()?.substringBeforeLast('.', missingDelimiterValue = "")
            MediaItem.Builder()
                .setUri(uri)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(displayName?.ifBlank { "Аудиофайл" } ?: "Аудиофайл").setArtist("Локальная музыка").build())
                .build()
        }
        active.setMediaItems(items)
        active.prepare()
        active.play()
        syncState()
    }

    fun togglePlayback() {
        controller?.let { if (it.isPlaying) it.pause() else it.play() }
        syncState()
    }

    fun skipNext() { controller?.seekToNextMediaItem(); syncState() }
    fun skipPrevious() { controller?.seekToPreviousMediaItem(); syncState() }
    fun seekTo(position: Long) { controller?.seekTo(position); syncState() }
    fun refreshPosition() { syncState() }

    private fun syncState() {
        val active = controller ?: return
        isConnected = true
        isPlaying = active.isPlaying
        title = active.mediaMetadata.title?.toString()?.takeIf(String::isNotBlank)
            ?: active.currentMediaItem?.mediaMetadata?.title?.toString()
            ?: "Аудиофайл"
        artist = active.mediaMetadata.artist?.toString()?.takeIf(String::isNotBlank)
            ?: "Локальная музыка"
        durationMs = active.duration.takeIf { it > 0 } ?: 0L
        positionMs = active.currentPosition.coerceAtLeast(0L)
        hasNext = active.hasNextMediaItem()
        hasPrevious = active.hasPreviousMediaItem()
    }
}

@Composable
fun rememberIwaiPlayerState(): IwaiPlayerState {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val state = remember(context) { IwaiPlayerState(context) }
    DisposableEffect(state) {
        state.connect()
        onDispose { state.disconnect() }
    }
    return state
}
