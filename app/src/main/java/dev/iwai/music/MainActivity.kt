package dev.iwai.music

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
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
import coil.compose.AsyncImage

private enum class Tab(val title: String) { HOME("Главная"), SEARCH("Поиск"), LIBRARY("Медиатека"), PLAYER("Плеер"), SETTINGS("Настройки") }
private data class Accent(val name: String, val color: Color)
private val accents = listOf(
    Accent("Violet", Color(0xFFB69CFF)), Accent("Blue", Color(0xFF82B1FF)),
    Accent("Cyan", Color(0xFF80DEEA)), Accent("Mint", Color(0xFF80CBC4)),
    Accent("Green", Color(0xFFA5D6A7)), Accent("Lime", Color(0xFFDCE775)),
    Accent("Yellow", Color(0xFFFFE082)), Accent("Orange", Color(0xFFFFAB91)),
    Accent("Coral", Color(0xFFFF8A80)), Accent("Pink", Color(0xFFF48FB1)),
    Accent("Rose", Color(0xFFCE93D8)), Accent("Lavender", Color(0xFFD1C4E9))
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { IwaiMusicApp() } }
}

@Composable
private fun IwaiMusicApp() {
    val context = LocalContext.current
    var tab by remember { mutableStateOf(Tab.HOME) }
    var accent by remember { mutableStateOf(accents.first()) }
    var amoled by remember { mutableStateOf(true) }
    var wallpaper by remember { mutableStateOf<Uri?>(null) }
    var playing by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            wallpaper = uri
        }
    }
    val bg = if (amoled) Color.Black else Color(0xFF111116)
    val animatedAccent by animateColorAsState(accent.color, animationSpec = tween(450), label = "accent")
    MaterialTheme(colorScheme = darkColorScheme(
        background = bg, surface = if (amoled) Color(0xFF101014) else Color(0xFF22212A),
        primary = animatedAccent, secondary = animatedAccent, onBackground = Color(0xFFF5F1FA)
    )) {
        Box(Modifier.fillMaxSize().background(bg)) {
            if (wallpaper != null) {
                AsyncImage(model = wallpaper, contentDescription = "Обои",
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = .20f }.blur(2.dp))
                Box(Modifier.fillMaxSize().background(bg.copy(alpha = .58f)))
            }
            // Soft accent bloom, restrained so the layout stays clean.
            Box(Modifier.align(Alignment.TopEnd).offset(90.dp, (-100).dp).size(230.dp)
                .blur(95.dp).background(animatedAccent.copy(alpha = .16f), CircleShape))
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("IwaiMusic", fontSize = 23.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        Text(tab.title, fontSize = 12.sp, color = animatedAccent)
                    }
                    IconButton(onClick = { tab = Tab.SETTINGS }) { Icon(Icons.Default.Tune, "Настройки", tint = Color.White) }
                }
                AnimatedContent(
                    targetState = tab, modifier = Modifier.weight(1f), label = "screen",
                    transitionSpec = { (fadeIn(tween(180)) + slideInHorizontally { it / 14 }) togetherWith
                        (fadeOut(tween(120)) + slideOutHorizontally { -it / 18 }) }
                ) { screen ->
                    when (screen) {
                        Tab.HOME -> HomeScreen(animatedAccent, playing, { playing = !playing }, { tab = Tab.PLAYER })
                        Tab.SEARCH -> SearchScreen(query, { query = it }, animatedAccent)
                        Tab.LIBRARY -> LibraryScreen(animatedAccent)
                        Tab.PLAYER -> PlayerScreen(animatedAccent, playing, { playing = !playing })
                        Tab.SETTINGS -> SettingsScreen(accent, { accent = it }, amoled, { amoled = it },
                            wallpaper != null, { picker.launch(arrayOf("image/*")) }, { wallpaper = null })
                    }
                }
                NavigationBar(containerColor = bg.copy(alpha = .96f), tonalElevation = 0.dp) {
                    Tab.entries.forEach { item ->
                        NavigationBarItem(selected = tab == item, onClick = { tab = item },
                            icon = { Icon(when (item) {
                                Tab.HOME -> Icons.Default.Home; Tab.SEARCH -> Icons.Default.Search
                                Tab.LIBRARY -> Icons.Default.LibraryMusic; Tab.PLAYER -> Icons.Default.GraphicEq
                                Tab.SETTINGS -> Icons.Default.Settings
                            }, item.title) },
                            label = { Text(item.title, fontSize = 10.sp) },
                            colors = NavigationBarItemDefaults.colors(selectedIconColor = animatedAccent,
                                selectedTextColor = animatedAccent, indicatorColor = animatedAccent.copy(alpha = .16f),
                                unselectedIconColor = Color.Gray, unselectedTextColor = Color.Gray))
                    }
                }
            }
        }
    }
}

@Composable private fun HomeScreen(accent: Color, playing: Boolean, toggle: () -> Unit, openPlayer: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
        contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("Твоя музыка", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text("Всё любимое — в одном месте", color = Color.Gray, fontSize = 14.sp)
        }
        item {
            Surface(onClick = openPlayer, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp),
                color = accent.copy(alpha = .14f), border = BorderStroke(1.dp, accent.copy(alpha = .28f))) {
                Column(Modifier.padding(22.dp)) {
                    Text("ТВОЯ КОЛЛЕКЦИЯ", color = accent, fontSize = 11.sp, letterSpacing = 1.8.sp)
                    Spacer(Modifier.height(12.dp))
                    Text("Любимые треки", color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.SemiBold)
                    Text("Быстрый доступ к музыке", color = Color.LightGray, fontSize = 13.sp)
                    Spacer(Modifier.height(18.dp))
                    FilledTonalButton(onClick = toggle, shape = RoundedCornerShape(18.dp)) {
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null)
                        Spacer(Modifier.width(8.dp)); Text(if (playing) "Пауза" else "Слушать")
                    }
                }
            }
        }
        item { Text("Недавно прослушанные", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.SemiBold) }
        items(3) { index ->
            val names = listOf("Вечерний вайб", "Atmosphere", "Уютные треки")
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { openPlayer() }.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Surface(Modifier.size(54.dp), shape = RoundedCornerShape(16.dp), color = accent.copy(alpha = .18f)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.MusicNote, null, tint = accent) }
                }
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(names[index], color = Color.White, fontWeight = FontWeight.Medium)
                    Text("Плейлист", color = Color.Gray, fontSize = 12.sp)
                }
                Icon(Icons.Default.ChevronRight, null, tint = Color.Gray)
            }
        }
    }
}

@Composable private fun SearchScreen(query: String, onQuery: (String) -> Unit, accent: Color) {
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text("Поиск", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(query, onQuery, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Треки, исполнители, альбомы") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            shape = RoundedCornerShape(22.dp),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accent, cursorColor = accent,
                focusedTextColor = Color.White, unfocusedTextColor = Color.White))
        Text("Каталог подключается через поддерживаемый API.", color = Color.Gray, fontSize = 13.sp)
    }
}

@Composable private fun LibraryScreen(accent: Color) {
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Медиатека", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        listOf("Любимые треки", "Плейлисты", "Альбомы", "Исполнители").forEach {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.MusicNote, null, tint = accent)
                Text(it, color = Color.White, modifier = Modifier.weight(1f).padding(start = 14.dp))
                Icon(Icons.Default.ChevronRight, null, tint = Color.Gray)
            }
        }
    }
}

@Composable private fun PlayerScreen(accent: Color, playing: Boolean, toggle: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(26.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Surface(Modifier.fillMaxWidth().aspectRatio(1f), shape = RoundedCornerShape(30.dp),
            color = accent.copy(alpha = .16f), border = BorderStroke(1.dp, accent.copy(alpha = .25f))) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Default.Album, null, tint = accent, modifier = Modifier.size(112.dp)) }
        }
        Spacer(Modifier.height(28.dp))
        Text("IwaiMusic", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text("Трек появится после подключения сервиса", color = Color.Gray, fontSize = 13.sp)
        Spacer(Modifier.height(24.dp))
        LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth(), color = accent)
        Spacer(Modifier.height(18.dp))
        FilledIconButton(onClick = toggle, modifier = Modifier.size(68.dp),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = accent)) {
            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, null, modifier = Modifier.size(34.dp))
        }
        Text("Макет плеера · потоковое аудио ещё не подключено", color = Color.Gray, fontSize = 10.sp)
    }
}

@Composable private fun SettingsScreen(selected: Accent, onAccent: (Accent) -> Unit, amoled: Boolean,
    onAmoled: (Boolean) -> Unit, hasWallpaper: Boolean, chooseWallpaper: () -> Unit, clearWallpaper: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
        contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Spacer(Modifier.height(8.dp))
            Text("Оформление", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Text("Сделай IwaiMusic своим", color = Color.Gray, fontSize = 14.sp)
        }
        item {
            Text("Цветовая палитра", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(14.dp))
            accents.chunked(6).forEach { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    line.forEach { option ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Surface(Modifier.size(38.dp).clickable { onAccent(option) }, color = option.color,
                                shape = CircleShape, border = if (selected == option) BorderStroke(3.dp, Color.White) else null) {}
                            Text(option.name, color = if (selected == option) Color.White else Color.Gray, fontSize = 9.sp)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
        item {
            HorizontalDivider(color = Color.White.copy(alpha = .10f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("AMOLED black", color = Color.White, fontSize = 16.sp)
                    Text("Абсолютно чёрный фон", color = Color.Gray, fontSize = 12.sp)
                }
                Switch(amoled, onAmoled)
            }
        }
        item {
            HorizontalDivider(color = Color.White.copy(alpha = .10f))
            Text("Фон приложения", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text("Добавь свои обои. Изображение остаётся на устройстве.", color = Color.Gray, fontSize = 12.sp)
            OutlinedButton(onClick = chooseWallpaper, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp)) {
                Icon(Icons.Default.Image, null); Spacer(Modifier.width(8.dp))
                Text(if (hasWallpaper) "Изменить обои" else "Выбрать обои")
            }
            if (hasWallpaper) TextButton(onClick = clearWallpaper) { Text("Убрать обои") }
        }
    }
}
