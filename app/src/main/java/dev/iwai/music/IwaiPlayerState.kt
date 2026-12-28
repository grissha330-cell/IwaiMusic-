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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONArray
import org.json.JSONObject

data class IwaiQueueEntry(val uri: String, val title: String, val artist: String)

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
    var shuffleEnabled by mutableStateOf(false)
        private set
    var repeatMode by mutableStateOf(Player.REPEAT_MODE_OFF)
        private set
    var currentIndex by mutableStateOf(-1)
        private set
    val queue = mutableStateListOf<IwaiQueueEntry>()
    val history = mutableStateListOf<IwaiQueueEntry>()
    val favorites = mutableStateListOf<IwaiQueueEntry>()

    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val store by lazy { context.getSharedPreferences("iwai_library", Context.MODE_PRIVATE) }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) = syncState()
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = syncState()
        override fun onPlaybackStateChanged(playbackState: Int) = syncState()
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncState()
            rememberCurrentInHistory()
        }
        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = syncState()
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) { shuffleEnabled = shuffleModeEnabled }
        override fun onRepeatModeChanged(repeatMode: Int) { this@IwaiPlayerState.repeatMode = repeatMode }
    }

    init { loadSavedCollections() }

    fun connect() {
        if (controllerFuture != null) return
        val token = SessionToken(context, ComponentName(context, IwaiPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener({
            runCatching { future.get() }.onSuccess { connected ->
                controller = connected
                connected.addListener(listener)
                shuffleEnabled = connected.shuffleModeEnabled
                repeatMode = connected.repeatMode
                if (connected.mediaItemCount == 0) restoreQueue()
                syncState()
            }.onFailure { isConnected = false }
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
        if (uris.isEmpty()) return
        val entries = uris.map { uri -> IwaiQueueEntry(uri.toString(), displayName(uri), "Локальная музыка") }
        val active = controller
        if (active == null) {
            queue.clear(); queue.addAll(entries); persistQueue()
            return
        }
        val start = active.mediaItemCount
        active.addMediaItems(entries.map(::toMediaItem))
        if (active.mediaItemCount == entries.size) active.seekTo(0, 0)
        if (!active.isPlaying && active.playbackState == Player.STATE_IDLE) active.prepare()
        if (start == 0) active.play()
        syncQueueFromController()
        persistQueue()
    }

    fun playQueueEntry(index: Int) {
        val active = controller ?: return
        if (index in 0 until active.mediaItemCount) {
            active.seekToDefaultPosition(index)
            active.prepare()
            active.play()
        }
    }

    fun removeQueueEntry(index: Int) {
        val active = controller ?: return
        if (index in 0 until active.mediaItemCount) {
            active.removeMediaItem(index)
            syncQueueFromController()
            persistQueue()
        }
    }

    fun moveQueueEntry(from: Int, to: Int) {
        val active = controller ?: return
        if (from in 0 until active.mediaItemCount && to in 0 until active.mediaItemCount && from != to) {
            active.moveMediaItem(from, to)
            syncQueueFromController()
            persistQueue()
        }
    }

    fun clearQueue() {
        controller?.clearMediaItems()
        queue.clear()
        persistQueue()
        syncState()
    }

    fun toggleShuffle() {
        controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled; shuffleEnabled = it.shuffleModeEnabled }
    }

    fun cycleRepeat() {
        controller?.let {
            val next = when (it.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            it.repeatMode = next
            repeatMode = next
        }
    }

    fun toggleFavorite() {
        val current = currentEntry() ?: return
        val index = favorites.indexOfFirst { it.uri == current.uri }
        if (index >= 0) favorites.removeAt(index) else favorites.add(0, current)
        persistEntries("favorites", favorites)
    }

    fun isCurrentFavorite(): Boolean = currentEntry()?.let { entry -> favorites.any { it.uri == entry.uri } } ?: false

    fun playEntry(entry: IwaiQueueEntry) { playSingle(entry) }
    fun removeFavorite(entry: IwaiQueueEntry) { favorites.removeAll { it.uri == entry.uri }; persistEntries("favorites", favorites) }

    fun playFavorite(index: Int) {
        val entry = favorites.getOrNull(index) ?: return
        playSingle(entry)
    }

    fun playHistory(index: Int) {
        val entry = history.getOrNull(index) ?: return
        playSingle(entry)
    }

    fun togglePlayback() {
        controller?.let { if (it.isPlaying) it.pause() else { if (it.playbackState == Player.STATE_IDLE) it.prepare(); it.play() } }
        syncState()
    }
    fun skipNext() { controller?.seekToNextMediaItem(); syncState() }
    fun skipPrevious() { controller?.seekToPreviousMediaItem(); syncState() }
    fun seekTo(position: Long) { controller?.seekTo(position); syncState() }
    fun refreshPosition() { syncState() }

    private fun playSingle(entry: IwaiQueueEntry) {
        val active = controller ?: return
        active.setMediaItem(toMediaItem(entry))
        active.prepare()
        active.play()
        syncQueueFromController()
        persistQueue()
    }

    private fun currentEntry(): IwaiQueueEntry? {
        val active = controller ?: return null
        val item = active.currentMediaItem ?: return null
        val uri = item.localConfiguration?.uri?.toString() ?: return null
        return IwaiQueueEntry(uri, item.mediaMetadata.title?.toString() ?: "Аудиофайл",
            item.mediaMetadata.artist?.toString() ?: "Локальная музыка")
    }

    private fun rememberCurrentInHistory() {
        val entry = currentEntry() ?: return
        if (history.firstOrNull()?.uri == entry.uri) return
        history.removeAll { it.uri == entry.uri }
        history.add(0, entry)
        while (history.size > 100) history.removeAt(history.lastIndex)
        persistEntries("history", history)
    }

    private fun syncQueueFromController() {
        val active = controller ?: return
        val entries = (0 until active.mediaItemCount).mapNotNull { index ->
            val item = active.getMediaItemAt(index)
            val uri = item.localConfiguration?.uri?.toString() ?: return@mapNotNull null
            IwaiQueueEntry(uri, item.mediaMetadata.title?.toString() ?: "Аудиофайл",
                item.mediaMetadata.artist?.toString() ?: "Локальная музыка")
        }
        queue.clear(); queue.addAll(entries)
        currentIndex = active.currentMediaItemIndex
    }

    private fun syncState() {
        val active = controller ?: return
        isConnected = true
        isPlaying = active.isPlaying
        title = active.mediaMetadata.title?.toString()?.takeIf(String::isNotBlank) ?: "Аудиофайл"
        artist = active.mediaMetadata.artist?.toString()?.takeIf(String::isNotBlank) ?: "Локальная музыка"
        durationMs = active.duration.takeIf { it > 0 } ?: 0L
        positionMs = active.currentPosition.coerceAtLeast(0L)
        hasNext = active.hasNextMediaItem() || active.repeatMode == Player.REPEAT_MODE_ALL && active.mediaItemCount > 0
        hasPrevious = active.hasPreviousMediaItem() || active.repeatMode == Player.REPEAT_MODE_ALL && active.mediaItemCount > 0
        shuffleEnabled = active.shuffleModeEnabled
        repeatMode = active.repeatMode
        currentIndex = active.currentMediaItemIndex
        if (queue.size != active.mediaItemCount) syncQueueFromController()
    }

    private fun displayName(uri: Uri): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()?.substringBeforeLast('.', missingDelimiterValue = "")?.ifBlank { "Аудиофайл" } ?: "Аудиофайл"
    }

    private fun toMediaItem(entry: IwaiQueueEntry): MediaItem =
        MediaItem.Builder().setUri(Uri.parse(entry.uri))
            .setMediaMetadata(MediaMetadata.Builder().setTitle(entry.title).setArtist(entry.artist).build()).build()

    private fun persistQueue() {
        val json = JSONArray()
        queue.forEach { json.put(JSONObject().put("uri", it.uri).put("title", it.title).put("artist", it.artist)) }
        store.edit().putString("queue", json.toString()).apply()
    }

    private fun persistEntries(key: String, entries: List<IwaiQueueEntry>) {
        val json = JSONArray()
        entries.forEach { json.put(JSONObject().put("uri", it.uri).put("title", it.title).put("artist", it.artist)) }
        store.edit().putString(key, json.toString()).apply()
    }

    private fun parseEntries(key: String): List<IwaiQueueEntry> = runCatching {
        val json = JSONArray(store.getString(key, "[]"))
        (0 until json.length()).map { i ->
            val item = json.getJSONObject(i)
            IwaiQueueEntry(item.getString("uri"), item.optString("title", "Аудиофайл"), item.optString("artist", "Локальная музыка"))
        }
    }.getOrDefault(emptyList())

    private fun loadSavedCollections() {
        history.addAll(parseEntries("history"))
        favorites.addAll(parseEntries("favorites"))
        queue.addAll(parseEntries("queue"))
    }

    private fun restoreQueue() {
        val active = controller ?: return
        val valid = queue.filter { runCatching { context.contentResolver.openFileDescriptor(Uri.parse(it.uri), "r")?.use { fd -> true } ?: false }.getOrDefault(false) }
        if (valid.isNotEmpty()) {
            active.setMediaItems(valid.map(::toMediaItem))
            active.prepare()
            syncQueueFromController()
        }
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
