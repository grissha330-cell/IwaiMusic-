package dev.iwai.music

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.SystemClock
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
import androidx.media3.common.PlaybackException
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal fun resolveRestoredQueueIndex(validOriginalIndices: List<Int>, savedIndex: Int): Int? {
    if (validOriginalIndices.isEmpty()) return null
    val safeSavedIndex = savedIndex.coerceAtLeast(0)
    return validOriginalIndices.indexOfFirst { it >= safeSavedIndex }
        .takeIf { it >= 0 } ?: validOriginalIndices.lastIndex
}

data class IwaiQueueEntry(val uri: String, val title: String, val artist: String, val album: String = "", val artwork: ByteArray? = null)
data class IwaiPlaylist(val id: String, val name: String, val entries: List<IwaiQueueEntry>)

class IwaiPlayerState internal constructor(private val context: Context) {
    var isConnected by mutableStateOf(false)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var title by mutableStateOf("Ничего не воспроизводится")
        private set
    var artist by mutableStateOf("Выбери аудиофайл на устройстве")
        private set
    var artworkData by mutableStateOf<ByteArray?>(null)
        private set
    var currentLyric by mutableStateOf("")
        private set
    var hasLyrics by mutableStateOf(false)
        private set
    var playbackError by mutableStateOf<String?>(null)
        private set
    private var lyricLines: List<Pair<Long, String>> = emptyList()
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
    val library = mutableStateListOf<IwaiQueueEntry>()
    val history = mutableStateListOf<IwaiQueueEntry>()
    val favorites = mutableStateListOf<IwaiQueueEntry>()
    val playlists = mutableStateListOf<IwaiPlaylist>()
    var sleepRemainingSeconds by mutableLongStateOf(0L)
        private set
    private val timerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var sleepTimerJob: Job? = null
    private var reconnectJob: Job? = null
    private var reconnectAttempt = 0
    private var sleepDeadline = 0L

    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val store by lazy { context.getSharedPreferences("iwai_library", Context.MODE_PRIVATE) }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) = syncState()
        override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) = syncState()
        override fun onPlaybackStateChanged(playbackState: Int) = syncState()
        override fun onPlayerError(error: PlaybackException) {
            playbackError = error.errorCodeName
            isPlaying = false
        }
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncState()
            // Keep the selected queue item durable, including manual skips and automatic transitions.
            persistQueue()
            rememberCurrentInHistory()
            loadLyricsForCurrentTrack()
        }
        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = syncState()
        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) { shuffleEnabled = shuffleModeEnabled }
        override fun onRepeatModeChanged(repeatMode: Int) { this@IwaiPlayerState.repeatMode = repeatMode }
    }

    init { loadSavedCollections(); restoreSleepTimer() }

    fun connect() {
        if (controller != null || controllerFuture?.isDone == false) return
        val token = SessionToken(context, ComponentName(context, IwaiPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        controllerFuture = future
        future.addListener({
            if (controllerFuture !== future) {
                runCatching { MediaController.releaseFuture(future) }
                return@addListener
            }
            runCatching { future.get() }.onSuccess { connected ->
                reconnectJob?.cancel()
                reconnectJob = null
                reconnectAttempt = 0
                controller = connected
                connected.addListener(listener)
                shuffleEnabled = connected.shuffleModeEnabled
                repeatMode = connected.repeatMode
                if (connected.mediaItemCount == 0) restoreQueue()
                syncState()
                loadLyricsForCurrentTrack()
            }.onFailure {
                controllerFuture = null
                controller = null
                isConnected = false
                runCatching { MediaController.releaseFuture(future) }
                reconnectJob?.cancel()
                reconnectJob = timerScope.launch {
                    val backoff = 1_000L shl reconnectAttempt.coerceAtMost(5)
                    reconnectAttempt = (reconnectAttempt + 1).coerceAtMost(5)
                    delay(backoff)
                    connect()
                }
            }
        }, java.util.concurrent.Executor { command -> android.os.Handler(android.os.Looper.getMainLooper()).post(command) })
    }

    fun disconnect() {
        reconnectJob?.cancel()
        reconnectJob = null
        controller?.removeListener(listener)
        controller = null
        controllerFuture?.let(MediaController::releaseFuture)
        controllerFuture = null
        isConnected = false
    }

    fun playUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        timerScope.launch {
            val entries = withContext(Dispatchers.IO) { uris.map(::readAudioMetadata) }
            upsertLibrary(entries)
            val active = controller
            if (active == null) {
                queue.clear()
                queue.addAll(entries)
                persistQueue()
                return@launch
            }
            val start = active.mediaItemCount
            active.addMediaItems(entries.map(::toMediaItem))
            if (start == 0 && !active.isPlaying && active.playbackState == Player.STATE_IDLE) {
                active.prepare()
            }
            if (start == 0) active.play()
            syncQueueFromController()
            persistQueue()
        }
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

    fun createPlaylist(name: String, entries: List<IwaiQueueEntry> = emptyList()) {
        val cleanName = name.trim().take(48)
        if (cleanName.isBlank()) return
        playlists.add(0, IwaiPlaylist(UUID.randomUUID().toString(), cleanName, entries.toList()))
        persistPlaylists()
    }

    fun renamePlaylist(id: String, name: String) {
        val cleanName = name.trim().take(48)
        if (cleanName.isBlank()) return
        val index = playlists.indexOfFirst { it.id == id }
        if (index >= 0) playlists[index] = playlists[index].copy(name = cleanName)
        persistPlaylists()
    }

    fun deletePlaylist(id: String) {
        playlists.removeAll { it.id == id }
        persistPlaylists()
    }

    fun addCurrentQueueToPlaylist(id: String) {
        val index = playlists.indexOfFirst { it.id == id }
        if (index >= 0) {
            val current = playlists[index]
            playlists[index] = current.copy(entries = (current.entries + queue).distinctBy { it.uri })
            persistPlaylists()
        }
    }

    fun playPlaylist(id: String) {
        val playlist = playlists.firstOrNull { it.id == id } ?: return
        if (playlist.entries.isEmpty()) return
        timerScope.launch {
            val entries = withContext(Dispatchers.IO) {
                playlist.entries.map { entry ->
                    if (entry.artwork != null) entry else entry.copy(artwork = readArtwork(entry.uri))
                }
            }
            val active = controller ?: return@launch
            active.setMediaItems(entries.map(::toMediaItem))
            active.prepare()
            active.play()
            syncQueueFromController()
            persistQueue()
        }
    }

    fun startSleepTimer(seconds: Long) {
        if (seconds <= 0L) {
            cancelSleepTimer()
            return
        }
        val now = SystemClock.elapsedRealtime()
        val safeSeconds = seconds.coerceAtMost((Long.MAX_VALUE - now) / 1_000L)
        startSleepTimerUntil(now + safeSeconds * 1_000L)
    }

    private fun startSleepTimerUntil(deadline: Long) {
        sleepTimerJob?.cancel()
        sleepDeadline = deadline
        store.edit()
            .putLong("sleep_deadline", deadline)
            .putLong("sleep_boot_epoch", System.currentTimeMillis() - SystemClock.elapsedRealtime())
            .apply()
        sleepTimerJob = timerScope.launch {
            while (true) {
                val remainingMs = (sleepDeadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                sleepRemainingSeconds = remainingMs / 1_000L + if (remainingMs % 1_000L == 0L) 0L else 1L
                if (remainingMs <= 0L) break
                delay(minOf(1_000L, remainingMs))
            }
            controller?.pause()
            sleepRemainingSeconds = 0L
            store.edit().remove("sleep_deadline").remove("sleep_boot_epoch").apply()
            sleepTimerJob = null
        }
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepDeadline = 0L
        sleepRemainingSeconds = 0L
        store.edit().remove("sleep_deadline").remove("sleep_boot_epoch").apply()
    }

    private fun restoreSleepTimer() {
        val deadline = store.getLong("sleep_deadline", 0L)
        val savedBootEpoch = store.getLong("sleep_boot_epoch", Long.MIN_VALUE)
        val currentBootEpoch = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        val sameBoot = savedBootEpoch != Long.MIN_VALUE &&
            kotlin.math.abs(currentBootEpoch - savedBootEpoch) < 5_000L
        if (sameBoot && deadline > SystemClock.elapsedRealtime()) {
            startSleepTimerUntil(deadline)
        } else {
            store.edit().remove("sleep_deadline").remove("sleep_boot_epoch").apply()
        }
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
        controller?.let {
            if (it.isPlaying) it.pause()
            else {
                playbackError = null
                if (it.playbackState == Player.STATE_IDLE || it.playbackState == Player.STATE_ENDED) it.prepare()
                it.play()
            }
        }
        syncState()
    }

    fun retryPlayback() {
        controller?.let {
            playbackError = null
            it.prepare()
            it.play()
        }
    }

    fun removeEntryFromPlaylist(playlistId: String, uri: String) {
        val index = playlists.indexOfFirst { it.id == playlistId }
        if (index >= 0) {
            val current = playlists[index]
            playlists[index] = current.copy(entries = current.entries.filterNot { it.uri == uri })
            persistPlaylists()
        }
    }
    fun skipNext() { controller?.seekToNextMediaItem(); syncState() }
    fun skipPrevious() { controller?.seekToPreviousMediaItem(); syncState() }
    fun seekTo(position: Long) { controller?.seekTo(position); syncState() }
    fun refreshPosition() { syncState() }

    fun importLyrics(uri: Uri, onComplete: (Boolean) -> Unit) {
        val track = currentEntry()
        if (track == null) {
            onComplete(false)
            return
        }
        timerScope.launch {
            val parsedLyrics = withContext(Dispatchers.IO) {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)
                        ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: return@runCatching null
                    val parsed = LrcParser.parse(text)
                    if (parsed.isEmpty()) null else text to parsed
                }.getOrNull()
            }
            if (parsedLyrics == null) {
                onComplete(false)
                return@launch
            }
            val (text, parsed) = parsedLyrics
            store.edit().putString(lyricStorageKey(track.uri), text).remove("lyrics_${track.uri.hashCode()}").apply()
            if (currentEntry()?.uri == track.uri) {
                lyricLines = parsed
                hasLyrics = true
                currentLyric = parsed.firstOrNull()?.second.orEmpty()
            }
            onComplete(true)
        }
    }

    private fun loadLyricsForCurrentTrack() {
        val track = currentEntry()
        val text = track?.let { entry ->
            store.getString(lyricStorageKey(entry.uri), null)
                ?: store.getString("lyrics_${entry.uri.hashCode()}", null)
        }
        lyricLines = text?.let(LrcParser::parse).orEmpty()
        hasLyrics = lyricLines.isNotEmpty()
        currentLyric = lyricLines.lastOrNull { it.first <= positionMs }?.second.orEmpty()
    }

    private fun playSingle(entry: IwaiQueueEntry) {
        timerScope.launch {
            val playable = if (entry.artwork != null) entry else entry.copy(
                artwork = withContext(Dispatchers.IO) { readArtwork(entry.uri) }
            )
            upsertLibrary(listOf(playable))
            val active = controller ?: return@launch
            playbackError = null
            active.setMediaItem(toMediaItem(playable))
            active.prepare()
            active.play()
            syncQueueFromController()
            persistQueue()
        }
    }

    private fun currentEntry(): IwaiQueueEntry? {
        val active = controller ?: return null
        val item = active.currentMediaItem ?: return null
        val uri = item.localConfiguration?.uri?.toString() ?: return null
        return IwaiQueueEntry(uri, item.mediaMetadata.title?.toString() ?: "Аудиофайл",
            item.mediaMetadata.artist?.toString() ?: "Локальная музыка",
            item.mediaMetadata.albumTitle?.toString().orEmpty(), item.mediaMetadata.artworkData)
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
                item.mediaMetadata.artist?.toString() ?: "Локальная музыка",
                item.mediaMetadata.albumTitle?.toString().orEmpty(), item.mediaMetadata.artworkData)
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
        artworkData = active.mediaMetadata.artworkData
        durationMs = active.duration.takeIf { it > 0 } ?: 0L
        positionMs = active.currentPosition.coerceAtLeast(0L)
        currentLyric = lyricLines.lastOrNull { it.first <= positionMs }?.second.orEmpty()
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

    private fun readAudioMetadata(uri: Uri): IwaiQueueEntry {
        val fallback = displayName(uri)
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            IwaiQueueEntry(
                uri.toString(),
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: fallback,
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() } ?: "Локальная музыка",
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty(),
                retriever.embeddedPicture
            )
        } catch (_: Exception) {
            IwaiQueueEntry(uri.toString(), fallback, "Локальная музыка")
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun readArtwork(uri: String): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(uri))
            retriever.embeddedPicture
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun toMediaItem(entry: IwaiQueueEntry): MediaItem {
        val metadata = MediaMetadata.Builder().setTitle(entry.title).setArtist(entry.artist)
            .setAlbumTitle(entry.album)
        entry.artwork?.let { metadata.setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
        return MediaItem.Builder().setUri(Uri.parse(entry.uri)).setMediaMetadata(metadata.build()).build()
    }

    private fun persistQueue() {
        val json = JSONArray()
        queue.forEach { json.put(JSONObject().put("uri", it.uri).put("title", it.title).put("artist", it.artist).put("album", it.album)) }
        val activeIndex = controller?.currentMediaItemIndex?.takeIf { it >= 0 } ?: currentIndex.coerceAtLeast(0)
        store.edit().putString("queue", json.toString()).putInt("queue_index", activeIndex).apply()
    }

    private fun upsertLibrary(entries: List<IwaiQueueEntry>) {
        entries.forEach { entry ->
            val index = library.indexOfFirst { it.uri == entry.uri }
            if (index >= 0) library[index] = entry else library.add(0, entry)
        }
        persistEntries("library", library)
    }

    private fun persistEntries(key: String, entries: List<IwaiQueueEntry>) {
        val json = JSONArray()
        entries.forEach { json.put(JSONObject().put("uri", it.uri).put("title", it.title).put("artist", it.artist).put("album", it.album)) }
        store.edit().putString(key, json.toString()).apply()
    }

    private fun parseEntries(key: String): List<IwaiQueueEntry> = runCatching {
        val json = JSONArray(store.getString(key, "[]"))
        (0 until json.length()).map { i ->
            val item = json.getJSONObject(i)
            IwaiQueueEntry(item.getString("uri"), item.optString("title", "Аудиофайл"), item.optString("artist", "Локальная музыка"), item.optString("album", ""))
        }
    }.getOrDefault(emptyList())

    private fun loadSavedCollections() {
        library.addAll(parseEntries("library"))
        history.addAll(parseEntries("history"))
        favorites.addAll(parseEntries("favorites"))
        queue.addAll(parseEntries("queue"))
        playlists.addAll(runCatching {
            val json = JSONArray(store.getString("playlists", "[]"))
            (0 until json.length()).map { i ->
                val item = json.getJSONObject(i)
                val tracks = item.optJSONArray("entries") ?: JSONArray()
                val entries = (0 until tracks.length()).map { n ->
                    val track = tracks.getJSONObject(n)
                    IwaiQueueEntry(track.getString("uri"), track.optString("title", "Аудиофайл"),
                        track.optString("artist", "Локальная музыка"), track.optString("album", ""))
                }
                IwaiPlaylist(item.getString("id"), item.optString("name", "Плейлист"), entries)
            }
        }.getOrDefault(emptyList()))
    }

    private fun persistPlaylists() {
        val json = JSONArray()
        playlists.forEach { playlist ->
            val tracks = JSONArray()
            playlist.entries.forEach { entry ->
                tracks.put(JSONObject().put("uri", entry.uri).put("title", entry.title)
                    .put("artist", entry.artist).put("album", entry.album))
            }
            json.put(JSONObject().put("id", playlist.id).put("name", playlist.name).put("entries", tracks))
        }
        store.edit().putString("playlists", json.toString()).apply()
    }

    private fun restoreQueue() {
        timerScope.launch {
            val saved = queue.toList()
            val savedIndex = store.getInt("queue_index", 0).coerceAtLeast(0)
            val valid = withContext(Dispatchers.IO) {
                saved.mapIndexedNotNull { originalIndex, entry ->
                    val canRead = runCatching {
                        context.contentResolver.openFileDescriptor(Uri.parse(entry.uri), "r")
                            ?.use { true } ?: false
                    }.getOrDefault(false)
                    if (!canRead) return@mapIndexedNotNull null
                    val playable = if (entry.artwork != null) entry else entry.copy(artwork = readArtwork(entry.uri))
                    originalIndex to playable
                }
            }
            val active = controller ?: return@launch
            if (active.mediaItemCount != 0) return@launch
            // If the selected file is unavailable, resume at the next valid item.
            val restoredIndex = resolveRestoredQueueIndex(valid.map { it.first }, savedIndex)
            if (restoredIndex == null) {
                queue.clear()
                currentIndex = -1
                persistQueue()
                return@launch
            }
            active.setMediaItems(valid.map { it.second }.map(::toMediaItem))
            active.seekToDefaultPosition(restoredIndex)
            active.prepare()
            syncQueueFromController()
            persistQueue()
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
