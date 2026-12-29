package dev.iwai.music

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

private val android.content.Context.iwaiStore by preferencesDataStore(name = "iwai_settings")
private val AccentKey = intPreferencesKey("accent_index")
private val AmoledKey = booleanPreferencesKey("amoled_black")
private val GlassKey = booleanPreferencesKey("glass_mode")
private val WallpaperKey = stringPreferencesKey("wallpaper_uri")

private enum class Tab(val title: String) {
    HOME("Главная"), SEARCH("Поиск"), LIBRARY("Медиатека"), PLAYER("Плеер"), SETTINGS("Настройки")
}
private data class Accent(val name: String, val color: Color)
private val accents = listOf(
    Accent("Violet", Color(0xFFB69CFF)), Accent("Blue", Color(0xFF82B1FF)),
    Accent("Cyan", Color(0xFF80DEEA)), Accent("Mint", Color(0xFF80CBC4)),
    Accent("Green", Color(0xFFA5D6A7)), Accent("Lime", Color(0xFFDCE775)),
    Accent("Yellow", Color(0xFFFFE082)), Accent("Orange", Color(0xFFFFAB91)),
    Accent("Coral", Color(0xFFFF8A80)), Accent("Pink", Color(0xFFF48FB1)),
    Accent("Rose", Color(0xFFCE93D8)), Accent("Lavender", Color(0xFFD1C4E9)),
    Accent("Red", Color(0xFFEF5350)), Accent("Indigo", Color(0xFF7986CB)),
    Accent("Teal", Color(0xFF4DB6AC)), Accent("White", Color(0xFFECEFF1))
)

class MainActivity : ComponentActivity() {
    private val oauthScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var accountRevision by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleOAuthIntent(intent)
        setContent { IwaiMusicApp(accountRevision) { accountRevision++ } }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthIntent(intent)
    }

    private fun handleOAuthIntent(intent: android.content.Intent?) {
        val callback = intent?.data ?: return
        if (callback.scheme != "iwai") return
        oauthScope.launch {
            val result = YandexOAuth.complete(this@MainActivity, callback, BuildConfig.YANDEX_CLIENT_ID)
            if (result.isSuccess) accountRevision++
            Toast.makeText(
                this@MainActivity,
                if (result.isSuccess) "Яндекс ID подключён" else "Ошибка входа: ${result.exceptionOrNull()?.message}",
                Toast.LENGTH_LONG
            ).show()
            setIntent(android.content.Intent(this@MainActivity, MainActivity::class.java))
        }
    }
}

@Composable
private fun IwaiMusicApp(accountRevision: Int, onAccountChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by context.iwaiStore.data.collectAsState(initial = androidx.datastore.preferences.core.emptyPreferences())
    var yandexProfile by remember { mutableStateOf<YandexProfile?>(null) }
    var yandexProfileLoading by remember { mutableStateOf(false) }
    var yandexProfileError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(accountRevision) {
        if (!SecureTokenStore.hasToken(context)) {
            yandexProfile = null
            yandexProfileError = null
            yandexProfileLoading = false
        } else {
            yandexProfileLoading = true
            yandexProfileError = null
            YandexOAuth.fetchProfile(context)
                .onSuccess { yandexProfile = it }
                .onFailure { yandexProfileError = it.message ?: "Не удалось обновить профиль" }
            yandexProfileLoading = false
        }
    }
    val refreshYandexProfile: () -> Unit = {
        scope.launch {
            yandexProfileLoading = true
            yandexProfileError = null
            YandexOAuth.fetchProfile(context)
                .onSuccess { yandexProfile = it }
                .onFailure { yandexProfileError = it.message ?: "Не удалось обновить профиль" }
            yandexProfileLoading = false
        }
    }
    var tab by remember { mutableStateOf(Tab.HOME) }
    val player = rememberIwaiPlayerState()
    var query by remember { mutableStateOf("") }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri -> runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
            player.playUris(uris)
            tab = Tab.PLAYER
        }
    }
    val lyricsPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            player.importLyrics(uri) { imported ->
                Toast.makeText(context, if (imported) "Текст песни импортирован" else "Не удалось прочитать .lrc для текущего трека",
                    Toast.LENGTH_LONG).show()
            }
        }
    }

    val accent = accents[(prefs[AccentKey] ?: 0).coerceIn(accents.indices)]
    val amoled = prefs[AmoledKey] ?: true
    val glass = prefs[GlassKey] ?: false
    val wallpaper = prefs[WallpaperKey]?.let(Uri::parse)
    val bg = if (amoled) Color.Black else Color(0xFF111116)
    val animatedAccent by animateColorAsState(accent.color, tween(500), label = "accent")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            scope.launch { context.iwaiStore.edit { it[WallpaperKey] = uri.toString() } }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = animatedAccent, secondary = animatedAccent,
        background = bg, surface = if (amoled) Color(0xFF101014) else Color(0xFF22212A),
        onBackground = Color(0xFFF5F1FA)
    )) {
        Box(Modifier.fillMaxSize().background(bg)) {
            if (wallpaper != null) {
                AsyncImage(wallpaper, contentDescription = "Обои",
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (glass) .30f else .17f }.blur(if (glass) 18.dp else 3.dp))
                Box(Modifier.fillMaxSize().background(bg.copy(alpha = if (glass) .52f else .72f)))
            }
            Box(Modifier.align(Alignment.TopEnd).offset(100.dp, (-110).dp).size(250.dp)
                .blur(100.dp).background(animatedAccent.copy(alpha = if (glass) .22f else .12f), CircleShape))

            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("IwaiMusic", fontSize = 24.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        Text(tab.title, fontSize = 12.sp, color = animatedAccent)
                    }
                    IconButton(onClick = { tab = Tab.SETTINGS }) {
                        Icon(Icons.Rounded.Tune, "Настройки", tint = Color.White)
                    }
                }
                AnimatedContent(
                    targetState = tab, modifier = Modifier.weight(1f), label = "screen",
                    transitionSpec = {
                        (fadeIn(tween(220)) + slideInHorizontally { it / 12 }) togetherWith
                            (fadeOut(tween(150)) + slideOutHorizontally { -it / 16 })
                    }
                ) { screen ->
                    when (screen) {
                        Tab.HOME -> HomeScreen(animatedAccent, glass, player.isPlaying, player.history.toList(), { player.togglePlayback() }, { tab = Tab.PLAYER }, { entry -> player.playEntry(entry); tab = Tab.PLAYER }, { audioPicker.launch(arrayOf("audio/*")) })
                        Tab.SEARCH -> SearchScreen(query, { query = it }, animatedAccent, player)
                        Tab.LIBRARY -> LibraryScreen(animatedAccent, player)
                        Tab.PLAYER -> PlayerScreen(animatedAccent, player, { audioPicker.launch(arrayOf("audio/*")) }, { lyricsPicker.launch(arrayOf("text/plain", "application/octet-stream")) }, glass)
                        Tab.SETTINGS -> SettingsScreen(
                            selectedIndex = prefs[AccentKey] ?: 0,
                            onAccent = { index -> scope.launch { context.iwaiStore.edit { it[AccentKey] = index } } },
                            amoled = amoled,
                            onAmoled = { value -> scope.launch { context.iwaiStore.edit { it[AmoledKey] = value } } },
                            glass = glass,
                            onGlass = { value -> scope.launch { context.iwaiStore.edit { it[GlassKey] = value } } },
                            hasWallpaper = wallpaper != null,
                            chooseWallpaper = { picker.launch(arrayOf("image/*")) },
                            clearWallpaper = { scope.launch { context.iwaiStore.edit { it.remove(WallpaperKey) } } },
                            yandexConnected = remember(accountRevision) { SecureTokenStore.hasToken(context) },
                            yandexProfile = yandexProfile,
                            yandexProfileLoading = yandexProfileLoading,
                            yandexProfileError = yandexProfileError,
                            onYandexRefresh = refreshYandexProfile,
                            onYandexLogin = {
                                if (!YandexOAuth.begin(context, BuildConfig.YANDEX_CLIENT_ID)) {
                                    Toast.makeText(context, "Добавь YANDEX_CLIENT_ID в Gradle properties и пересобери APK", Toast.LENGTH_LONG).show()
                                }
                            },
                            onYandexLogout = {
                                SecureTokenStore.clear(context)
                                onAccountChanged()
                                Toast.makeText(context, "Аккаунт отключён", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                }
                NavigationBar(containerColor = bg.copy(alpha = .96f), tonalElevation = 0.dp) {
                    listOf(Tab.HOME, Tab.SEARCH, Tab.LIBRARY, Tab.PLAYER, Tab.SETTINGS).forEach { item ->
                        NavigationBarItem(
                            selected = tab == item, onClick = { tab = item },
                            icon = { Icon(when (item) {
                                Tab.HOME -> Icons.Rounded.Home
                                Tab.SEARCH -> Icons.Rounded.Search
                                Tab.LIBRARY -> Icons.Rounded.LibraryMusic
                                Tab.PLAYER -> Icons.Rounded.GraphicEq
                                Tab.SETTINGS -> Icons.Rounded.Settings
                            }, item.title) },
                            label = { Text(item.title, fontSize = 10.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = animatedAccent, selectedTextColor = animatedAccent,
                                indicatorColor = animatedAccent.copy(alpha = .17f),
                                unselectedIconColor = Color.Gray, unselectedTextColor = Color.Gray
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExpressiveAction(text: String, accent: Color, onClick: () -> Unit, icon: @Composable (() -> Unit)? = null) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .96f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "buttonScale")
    FilledTonalButton(
        onClick = onClick, interactionSource = interaction,
        modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale },
        shape = RoundedCornerShape(22.dp),
        colors = ButtonDefaults.filledTonalButtonColors(containerColor = accent.copy(alpha = .18f), contentColor = accent)
    ) {
        if (icon != null) { icon(); Spacer(Modifier.width(8.dp)) }
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun HomeScreen(
    accent: Color, glass: Boolean, playing: Boolean, recent: List<IwaiQueueEntry>,
    toggle: () -> Unit, openPlayer: () -> Unit, playRecent: (IwaiQueueEntry) -> Unit, chooseAudio: () -> Unit
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(17.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("Твоя музыка", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text("Всё любимое — в одном месте", color = Color.Gray, fontSize = 14.sp)
        }
        item {
            Surface(onClick = openPlayer, modifier = Modifier.fillMaxWidth().animateContentSize(),
                shape = RoundedCornerShape(if (glass) 32.dp else 26.dp),
                color = if (glass) Color.White.copy(alpha = .075f) else accent.copy(alpha = .13f),
                border = BorderStroke(1.dp, if (glass) Color.White.copy(alpha = .16f) else accent.copy(alpha = .25f))) {
                Column(Modifier.padding(23.dp)) {
                    Text("IWAI PLAYER", color = accent, fontSize = 11.sp, letterSpacing = 1.8.sp)
                    Spacer(Modifier.height(12.dp))
                    Text("Твоя коллекция", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                    Text("Локальная музыка, плейлисты и история", color = Color.LightGray, fontSize = 13.sp)
                    Spacer(Modifier.height(18.dp))
                    ExpressiveAction(if (playing) "Пауза" else "Продолжить", accent, toggle) {
                        Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null)
                    }
                }
            }
        }
        item {
            OutlinedButton(onClick = chooseAudio, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                Icon(Icons.Rounded.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Добавить музыку с устройства")
            }
        }
        item { Text("Недавно прослушанные", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
        if (recent.isEmpty()) {
            item { Text("Здесь появятся треки, которые ты слушал.", color = Color.Gray, fontSize = 13.sp) }
        } else {
            items(recent.take(6).size) { index ->
                val entry = recent[index]
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { playRecent(entry) }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Surface(Modifier.size(52.dp), shape = RoundedCornerShape(16.dp), color = accent.copy(alpha = .18f)) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.MusicNote, null, tint = accent, modifier = Modifier.size(25.dp))
                        }
                    }
                    Column(Modifier.weight(1f).padding(start = 13.dp)) {
                        Text(entry.title, color = Color.White, fontWeight = FontWeight.Medium, maxLines = 1)
                        Text(entry.artist, color = Color.Gray, fontSize = 12.sp, maxLines = 1)
                    }
                    Icon(Icons.Rounded.ChevronRight, null, tint = Color.Gray)
                }
            }
        }
    }
}

@Composable
private fun SearchScreen(query: String, onQuery: (String) -> Unit, accent: Color, player: IwaiPlayerState) {
    val results = remember(query, player.library.toList(), player.queue.toList(), player.favorites.toList(), player.playlists.toList()) {
        (player.library.toList() + player.queue.toList() + player.favorites.toList() +
            player.playlists.flatMap { it.entries }).distinctBy { it.uri }
            .filter { query.isBlank() || it.title.contains(query, true) ||
                it.artist.contains(query, true) || it.album.contains(query, true) }
    }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Поиск по устройству", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(query, onQuery, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Название трека или исполнителя") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) }, shape = RoundedCornerShape(24.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accent, cursorColor = accent,
                focusedTextColor = Color.White, unfocusedTextColor = Color.White))
        Text(if (query.isBlank()) "Импортированные треки, очередь и коллекции" else "Найдено: ${results.size}",
            color = Color.Gray, fontSize = 12.sp)
        if (results.isEmpty()) {
            Text("Ничего не найдено. Добавь аудиофайлы через кнопку в плеере.", color = Color.Gray)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(results.size) { index ->
                    val entry = results[index]
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .clickable { player.playEntry(entry) }
                        .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.MusicNote, null, tint = accent)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(entry.title, color = Color.White, maxLines = 1)
                            Text(entry.artist, color = Color.Gray, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryScreen(accent: Color, player: IwaiPlayerState) {
    var section by remember { mutableStateOf("Избранное") }
    var showCreate by remember { mutableStateOf(false) }
    var playlistName by remember { mutableStateOf("") }
    var editingPlaylistId by remember { mutableStateOf<String?>(null) }
    var editingPlaylistName by remember { mutableStateOf("") }
    var managingPlaylistId by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        Text("Медиатека", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Избранное", "История", "Очередь", "Плейлисты").forEach { label ->
                FilterChip(selected = section == label, onClick = { section = label }, label = { Text(label) })
            }
        }
        if (section == "Плейлисты") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Мои плейлисты", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = { playlistName = ""; showCreate = true }) {
                    Icon(Icons.Rounded.Add, null); Text("Создать")
                }
            }
            if (player.playlists.isEmpty()) {
                Text("Создай первый плейлист. При создании можно сохранить текущую очередь.",
                    color = Color.Gray, modifier = Modifier.padding(top = 12.dp))
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
                    items(player.playlists.size) { index ->
                        val playlist = player.playlists[index]
                        Surface(shape = RoundedCornerShape(18.dp), color = Color.White.copy(alpha = .055f),
                            modifier = Modifier.fillMaxWidth().clickable { player.playPlaylist(playlist.id) }) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.QueueMusic, null, tint = accent, modifier = Modifier.size(26.dp))
                                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                    Text(playlist.name, color = Color.White, fontWeight = FontWeight.Medium)
                                    Text("${playlist.entries.size} треков", color = Color.Gray, fontSize = 12.sp)
                                }
                                IconButton(onClick = { editingPlaylistId = playlist.id; editingPlaylistName = playlist.name }) {
                                    Icon(Icons.Rounded.Edit, "Переименовать плейлист", tint = Color.Gray)
                                }
                                IconButton(onClick = { managingPlaylistId = playlist.id }) {
                                    Icon(Icons.Rounded.List, "Состав плейлиста", tint = Color.Gray)
                                }
                                IconButton(onClick = { player.addCurrentQueueToPlaylist(playlist.id) }) {
                                    Icon(Icons.Rounded.PlaylistAdd, "Добавить очередь", tint = accent)
                                }
                                IconButton(onClick = { player.deletePlaylist(playlist.id) }) {
                                    Icon(Icons.Rounded.DeleteOutline, "Удалить плейлист", tint = Color.Gray)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val entries = when (section) {
                "История" -> player.history.toList()
                "Очередь" -> player.queue.toList()
                else -> player.favorites.toList()
            }
            if (entries.isEmpty()) {
                Text(when (section) {
                    "История" -> "Здесь появятся недавно прослушанные треки."
                    "Очередь" -> "Очередь пока пуста."
                    else -> "Добавляй текущие треки в избранное из плеера."
                }, color = Color.Gray, modifier = Modifier.padding(top = 18.dp))
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                    items(entries.size) { index ->
                        val entry = entries[index]
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable {
                            when (section) {
                                "История" -> player.playHistory(index)
                                "Очередь" -> player.playQueueEntry(index)
                                else -> player.playFavorite(index)
                            }
                        }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.MusicNote, null, tint = accent)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(entry.title, color = Color.White, maxLines = 1)
                                Text(entry.artist, color = Color.Gray, fontSize = 12.sp)
                            }
                            if (section == "Избранное") {
                                IconButton(onClick = { player.removeFavorite(entry) }) {
                                    Icon(Icons.Rounded.Favorite, null, tint = accent)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showCreate) {
        AlertDialog(onDismissRequest = { showCreate = false },
            title = { Text("Новый плейлист") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = playlistName, onValueChange = { playlistName = it },
                        singleLine = true, label = { Text("Название") })
                    Text("Треки текущей очереди будут добавлены автоматически.", color = Color.Gray, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    player.createPlaylist(playlistName, player.queue.toList())
                    showCreate = false
                    section = "Плейлисты"
                }, enabled = playlistName.isNotBlank()) { Text("Создать") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("Отмена") } })
    }
    val editingId = editingPlaylistId
    if (editingId != null) {
        AlertDialog(onDismissRequest = { editingPlaylistId = null },
            title = { Text("Переименовать плейлист") },
            text = {
                OutlinedTextField(value = editingPlaylistName, onValueChange = { editingPlaylistName = it },
                    singleLine = true, label = { Text("Название") })
            },
            confirmButton = {
                TextButton(onClick = {
                    player.renamePlaylist(editingId, editingPlaylistName)
                    editingPlaylistId = null
                }, enabled = editingPlaylistName.isNotBlank()) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { editingPlaylistId = null }) { Text("Отмена") } })
    }
    val managedPlaylist = player.playlists.firstOrNull { it.id == managingPlaylistId }
    if (managedPlaylist != null) {
        AlertDialog(onDismissRequest = { managingPlaylistId = null },
            title = { Text(managedPlaylist.name) },
            text = {
                if (managedPlaylist.entries.isEmpty()) {
                    Text("В плейлисте пока нет треков.", color = Color.Gray)
                } else {
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(managedPlaylist.entries.size) { index ->
                            val entry = managedPlaylist.entries[index]
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(entry.title, color = Color.White, maxLines = 1)
                                    Text(entry.artist, color = Color.Gray, fontSize = 11.sp, maxLines = 1)
                                }
                                IconButton(onClick = { player.removeEntryFromPlaylist(managedPlaylist.id, entry.uri) }) {
                                    Icon(Icons.Rounded.Close, "Удалить трек из плейлиста", tint = Color.Gray)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { managingPlaylistId = null }) { Text("Готово") } })
    }
}

@Composable
private fun PlayerScreen(accent: Color, player: IwaiPlayerState, chooseAudio: () -> Unit, importLyrics: () -> Unit, glass: Boolean) {
    var sliderPosition by remember { mutableFloatStateOf(player.positionMs.toFloat()) }
    var isSeeking by remember { mutableStateOf(false) }
    LaunchedEffect(player.positionMs) {
        if (!isSeeking) sliderPosition = player.positionMs.toFloat()
    }
    var showQueue by remember { mutableStateOf(false) }
    var showSleepTimer by remember { mutableStateOf(false) }
    var showEqualizer by remember { mutableStateOf(false) }
    var equalizerBandCount by remember { mutableIntStateOf(0) }
    val equalizerLevels = remember { mutableStateListOf<Float>() }
    val equalizerRange = remember { IwaiPlaybackService.equalizerLevelRange() }
    LaunchedEffect(showEqualizer) {
        if (showEqualizer) {
            equalizerBandCount = IwaiPlaybackService.equalizerBandCount()
            equalizerLevels.clear()
            repeat(equalizerBandCount) { equalizerLevels.add(IwaiPlaybackService.equalizerBandLevel(it).toFloat()) }
        }
    }
    LaunchedEffect(player.isPlaying) {
        while (player.isPlaying) { player.refreshPosition(); delay(500) }
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Surface(Modifier.fillMaxWidth().aspectRatio(1f).weight(0.7f, fill = false),
            shape = RoundedCornerShape(32.dp), color = if (glass) Color.White.copy(alpha = .08f) else accent.copy(alpha = .15f),
            border = BorderStroke(1.dp, accent.copy(alpha = .25f))) {
            Box(contentAlignment = Alignment.Center) {
                if (player.artworkData != null) {
                    AsyncImage(model = player.artworkData, contentDescription = "Обложка трека", modifier = Modifier.fillMaxSize())
                } else {
                    Icon(Icons.Rounded.Album, null, tint = accent, modifier = Modifier.size(112.dp))
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(player.title, color = Color.White, fontSize = 23.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(player.artist, color = Color.Gray, fontSize = 13.sp, maxLines = 1)
        if (player.playbackError != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Ошибка воспроизведения: ${player.playbackError}", color = Color(0xFFFF8A80), fontSize = 11.sp,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = { player.retryPlayback() }) { Text("Повторить") }
            }
        }
        if (player.hasLyrics) {
            Text(player.currentLyric.ifBlank { "♪" }, color = Color.White, fontSize = 15.sp,
                modifier = Modifier.padding(top = 12.dp, bottom = 4.dp), maxLines = 2)
        } else {
            Text("Синхронизированный текст можно импортировать из .lrc",
                color = Color.Gray, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
        }
        Spacer(Modifier.height(12.dp))
        Slider(value = if (player.durationMs > 0) sliderPosition.coerceIn(0f, player.durationMs.toFloat()) else 0f,
            onValueChange = { sliderPosition = it; isSeeking = true },
            onValueChangeFinished = { player.seekTo(sliderPosition.toLong()); isSeeking = false },
            valueRange = 0f..player.durationMs.coerceAtLeast(1L).toFloat(), enabled = player.durationMs > 0,
            colors = SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatPlayerTime(player.positionMs), color = Color.Gray, fontSize = 11.sp)
            Text(formatPlayerTime(player.durationMs), color = Color.Gray, fontSize = 11.sp)
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            IconButton(onClick = { player.toggleShuffle() }) {
                Icon(Icons.Rounded.Shuffle, "Перемешивание", tint = if (player.shuffleEnabled) accent else Color.Gray)
            }
            IconButton(onClick = { player.skipPrevious() }, enabled = player.hasPrevious) {
                Icon(Icons.Rounded.SkipPrevious, "Предыдущий трек", tint = if (player.hasPrevious) Color.White else Color.DarkGray,
                    modifier = Modifier.size(32.dp))
            }
            FilledIconButton(onClick = { player.togglePlayback() }, modifier = Modifier.size(68.dp),
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = accent)) {
                Icon(if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Воспроизвести или поставить на паузу", modifier = Modifier.size(34.dp))
            }
            IconButton(onClick = { player.skipNext() }, enabled = player.hasNext) {
                Icon(Icons.Rounded.SkipNext, "Следующий трек", tint = if (player.hasNext) Color.White else Color.DarkGray,
                    modifier = Modifier.size(32.dp))
            }
            IconButton(onClick = { player.cycleRepeat() }) {
                Icon(if (player.repeatMode == androidx.media3.common.Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    "Режим повтора", tint = if (player.repeatMode != androidx.media3.common.Player.REPEAT_MODE_OFF) accent else Color.Gray)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { player.toggleFavorite() }) {
                Icon(if (player.isCurrentFavorite()) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    "Добавить в избранное", tint = if (player.isCurrentFavorite()) accent else Color.Gray)
            }
            TextButton(onClick = { showQueue = true }) {
                Icon(Icons.Rounded.QueueMusic, null); Spacer(Modifier.width(6.dp)); Text("Очередь · ${player.queue.size}")
            }
            TextButton(onClick = importLyrics) {
                Icon(Icons.Rounded.Subtitles, null); Text("Текст")
            }
            TextButton(onClick = { showEqualizer = true }) {
                Icon(Icons.Rounded.Tune, null); Text("EQ")
            }
            TextButton(onClick = { showSleepTimer = true }) {
                Icon(Icons.Rounded.Bedtime, null)
                Text(if (player.sleepRemainingSeconds > 0) "${player.sleepRemainingSeconds / 60} мин" else "Таймер")
            }
        }
        OutlinedButton(onClick = chooseAudio, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
            Icon(Icons.Rounded.PlaylistAdd, null); Spacer(Modifier.width(8.dp)); Text("Добавить аудиофайлы")
        }
        Text(if (player.isConnected) "MediaSession подключена · очередь сохраняется" else "Подключение к системному плееру…",
            color = Color.Gray, fontSize = 10.sp, modifier = Modifier.padding(top = 6.dp))
    }
    if (showEqualizer) {
        AlertDialog(onDismissRequest = { showEqualizer = false },
            title = { Text("Эквалайзер") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (IwaiPlaybackService.equalizerAvailable()) "Доступен" else "Недоступен на устройстве",
                            color = Color.Gray, modifier = Modifier.weight(1f))
                        Switch(checked = IwaiPlaybackService.equalizerEnabled(),
                            onCheckedChange = { IwaiPlaybackService.setEqualizerEnabled(it) },
                            enabled = IwaiPlaybackService.equalizerAvailable())
                    }
                    if (equalizerBandCount == 0) {
                        Text("Системный аудиоэффект не поддерживается этим устройством.", color = Color.Gray)
                    } else {
                        LazyColumn(Modifier.heightIn(max = 330.dp)) {
                            items(equalizerBandCount) { band ->
                                Column {
                                    Text("${IwaiPlaybackService.equalizerCenterFrequencyKhz(band)} kHz",
                                        color = Color.White, fontSize = 12.sp)
                                    Slider(
                                        value = equalizerLevels.getOrElse(band) { 0f },
                                        onValueChange = { value ->
                                            equalizerLevels[band] = value
                                            IwaiPlaybackService.setEqualizerBandLevel(band, value.toInt())
                                        },
                                        valueRange = equalizerRange.first.toFloat()..equalizerRange.last.toFloat()
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showEqualizer = false }) { Text("Готово") } })
    }
    if (showSleepTimer) {
        AlertDialog(onDismissRequest = { showSleepTimer = false },
            title = { Text("Таймер сна") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Остановить воспроизведение через:", color = Color.Gray)
                    listOf(15L, 30L, 45L, 60L, 90L).forEach { minutes ->
                        TextButton(onClick = {
                            player.startSleepTimer(minutes * 60L)
                            showSleepTimer = false
                        }, modifier = Modifier.fillMaxWidth()) { Text("$minutes минут") }
                    }
                    if (player.sleepRemainingSeconds > 0L) {
                        Text("Осталось: ${player.sleepRemainingSeconds / 60} мин ${player.sleepRemainingSeconds % 60} сек", color = accent)
                        TextButton(onClick = { player.cancelSleepTimer(); showSleepTimer = false }) { Text("Отключить таймер") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSleepTimer = false }) { Text("Закрыть") } })
    }
    if (showQueue) {
        AlertDialog(onDismissRequest = { showQueue = false },
            title = { Text("Очередь воспроизведения") },
            text = {
                if (player.queue.isEmpty()) Text("Очередь пуста")
                else LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(player.queue.size) { index ->
                        val entry = player.queue[index]
                        Row(Modifier.fillMaxWidth().clickable { player.playQueueEntry(index) }.padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(if (index == player.currentIndex) "▶" else "${index + 1}.",
                                color = accent, modifier = Modifier.width(30.dp))
                            Column(Modifier.weight(1f)) {
                                Text(entry.title, color = Color.White, maxLines = 1)
                                Text(entry.artist, color = Color.Gray, fontSize = 11.sp)
                            }
                            IconButton(enabled = index > 0, onClick = { player.moveQueueEntry(index, index - 1) }) {
                                Icon(Icons.Rounded.KeyboardArrowUp, "Переместить выше", tint = if (index > 0) Color.Gray else Color.DarkGray)
                            }
                            IconButton(enabled = index < player.queue.lastIndex, onClick = { player.moveQueueEntry(index, index + 1) }) {
                                Icon(Icons.Rounded.KeyboardArrowDown, "Переместить ниже", tint = if (index < player.queue.lastIndex) Color.Gray else Color.DarkGray)
                            }
                            IconButton(onClick = { player.removeQueueEntry(index) }) {
                                Icon(Icons.Rounded.Close, "Удалить из очереди", tint = Color.Gray)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showQueue = false }) { Text("Готово") } },
            dismissButton = { TextButton(onClick = { player.clearQueue() }) { Text("Очистить") } })
    }
}

private fun formatPlayerTime(milliseconds: Long): String {
    val totalSeconds = (milliseconds.coerceAtLeast(0L) / 1000L)
    return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}

@Composable
private fun SettingsScreen(
    selectedIndex: Int, onAccent: (Int) -> Unit,
    amoled: Boolean, onAmoled: (Boolean) -> Unit,
    glass: Boolean, onGlass: (Boolean) -> Unit,
    hasWallpaper: Boolean, chooseWallpaper: () -> Unit, clearWallpaper: () -> Unit,
    yandexConnected: Boolean,
    yandexProfile: YandexProfile?, yandexProfileLoading: Boolean, yandexProfileError: String?,
    onYandexRefresh: () -> Unit, onYandexLogin: () -> Unit, onYandexLogout: () -> Unit
) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(bottom = 28.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("Оформление", color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Text("Настрой IwaiMusic под себя", color = Color.Gray, fontSize = 14.sp)
        }
        item {
            Text("Акцентный цвет", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(14.dp))
            accents.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    row.forEach { option ->
                        val index = accents.indexOf(option)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Surface(
                                onClick = { onAccent(index) }, modifier = Modifier.size(48.dp),
                                shape = CircleShape, color = option.color,
                                border = if (selectedIndex == index) BorderStroke(3.dp, Color.White) else null
                            ) {
                                if (selectedIndex == index) Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Check, null, tint = Color(0xFF17131D))
                                }
                            }
                            Text(option.name, color = if (selectedIndex == index) Color.White else Color.Gray, fontSize = 10.sp)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
        item {
            HorizontalDivider(color = Color.White.copy(alpha = .10f))
            SettingSwitch("AMOLED black", "Абсолютно чёрный фон", amoled, onAmoled)
        }
        item {
            SettingSwitch("Стеклянный режим", "Полупрозрачные поверхности и мягкое размытие", glass, onGlass)
        }
        item {
            HorizontalDivider(color = Color.White.copy(alpha = .10f))
            Text("Аккаунт", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Text(
                if (yandexConnected) "Яндекс ID подключён. Токен хранится в Android Keystore."
                else "Подключение через официальный OAuth Яндекс ID.",
                color = Color.Gray, fontSize = 12.sp
            )
            Spacer(Modifier.height(12.dp))
            if (yandexConnected) {
                if (yandexProfile != null) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                            .background(Color.White.copy(alpha = .055f)).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (yandexProfile.avatarUrl != null) {
                            AsyncImage(
                                model = yandexProfile.avatarUrl,
                                contentDescription = "Аватар профиля Яндекса",
                                modifier = Modifier.size(56.dp).clip(CircleShape)
                            )
                        } else {
                            Surface(modifier = Modifier.size(56.dp), shape = CircleShape,
                                color = Color.White.copy(alpha = .09f)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.AccountCircle, null, tint = Color.White, modifier = Modifier.size(34.dp))
                                }
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(yandexProfile.displayName ?: yandexProfile.login,
                                color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text("@${yandexProfile.login}", color = Color.Gray, fontSize = 12.sp)
                            Text("ID: ${yandexProfile.id}", color = Color.Gray, fontSize = 10.sp)
                        }
                    }
                } else if (yandexProfileLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                        Spacer(Modifier.width(10.dp))
                        Text("Синхронизация профиля…", color = Color.Gray, fontSize = 12.sp)
                    }
                } else if (yandexProfileError != null) {
                    Text(yandexProfileError, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                } else {
                    Text("Профиль ещё не загружен.", color = Color.Gray, fontSize = 12.sp)
                }
                Text("Синхронизируются доступные данные Яндекс ID. Это не синхронизация подписки, музыки, лайков или плейлистов Яндекс Музыки.",
                    color = Color.Gray, fontSize = 11.sp)
                OutlinedButton(
                    onClick = onYandexRefresh, enabled = !yandexProfileLoading,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)
                ) {
                    if (yandexProfileLoading) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Refresh, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Обновить профиль")
                }
                OutlinedButton(onClick = onYandexLogout, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                    Text("Отключить аккаунт")
                }
            } else {
                OutlinedButton(onClick = onYandexLogin, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                    Icon(Icons.Rounded.AccountCircle, null); Spacer(Modifier.width(8.dp)); Text("Войти через Яндекс ID")
                }
            }
        }
        item {
            HorizontalDivider(color = Color.White.copy(alpha = .10f))
            Text("Фон приложения", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Text("Обои выбираются из галереи и остаются на устройстве.", color = Color.Gray, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = chooseWallpaper, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp)) {
                Icon(Icons.Rounded.Image, null); Spacer(Modifier.width(8.dp))
                Text(if (hasWallpaper) "Изменить обои" else "Выбрать обои")
            }
            if (hasWallpaper) TextButton(onClick = clearWallpaper) { Text("Убрать обои") }
        }
    }
}

@Composable
private fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onChecked: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Color.Gray, fontSize = 12.sp)
        }
        Switch(checked = checked, onCheckedChange = onChecked)
    }
}
