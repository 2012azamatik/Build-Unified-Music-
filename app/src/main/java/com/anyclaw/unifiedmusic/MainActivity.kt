package com.anyclaw.unifiedmusic

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import com.anyclaw.unifiedmusic.data.auth.YandexDeviceAuth
import com.anyclaw.unifiedmusic.data.auth.YandexTokenStore
import kotlinx.coroutines.delay

private const val YANDEX_CLIENT_ID = "90816e153f034c5aadf6b885050be22e"
private val TextPrimary = Color(0xFFF4F0F8)
private val TextSecondary = Color(0xFFAAA6B7)
private val Panel = Color(0xCC20212C)
private val Accent = Color(0xFFB994FF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { UnifiedMusicApp() }
    }
}

@Composable
private fun UnifiedMusicApp() {
    var showAccount by remember { mutableStateOf(false) }
    var showYandexMusic by remember { mutableStateOf(false) }
    var showPlayer by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(0) }

    if (showAccount) {
        YandexAccountScreen { showAccount = false }
        return
    }

    if (showYandexMusic) {
        YandexMusicScreen { showYandexMusic = false }
        return
    }

    if (showPlayer) {
        NativePlayerScreen { showPlayer = false }
        return
    }

    SoftBackground {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.weight(1f)) {
                when (tab) {
                    0 -> HomeScreen(
                        onAccounts = { showAccount = true },
                        onYandex = { showYandexMusic = true },
                        onPlayer = { showPlayer = true },
                    )
                    1 -> SearchScreen()
                    2 -> LibraryScreen()
                    else -> SettingsScreen { showAccount = true }
                }
            }
            NavigationBar(containerColor = Color(0xDD14151D)) {
                val items = listOf(
                    "Главная" to Icons.Default.Home,
                    "Поиск" to Icons.Default.Search,
                    "Моя музыка" to Icons.Default.LibraryMusic,
                    "Настройки" to Icons.Default.Settings,
                )
                items.forEachIndexed { index, item ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { tab = index },
                        icon = { Icon(item.second, item.first) },
                        label = { Text(item.first) },
                    )
                }
            }
        }
    }
}

@Composable
private fun YandexMusicScreen(onBack: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF111219))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = onBack) {
                Text("Назад")
            }
            Spacer(Modifier.width(12.dp))
            Text(
                "Яндекс Музыка",
                color = TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadsImagesAutomatically = true
                    settings.allowContentAccess = true
                    settings.userAgentString = settings.userAgentString + " UnifiedMusicAndroid"
                    CookieManager.getInstance().setAcceptCookie(true)
                    webViewClient = WebViewClient()
                    loadUrl("https://music.yandex.kz/")
                }
            },
        )
    }
}

@Composable
private fun SoftBackground(content: @Composable () -> Unit) {
    val transition = rememberInfiniteTransition(label = "gradient")
    val shift by transition.animateFloat(
        0f,
        1f,
        infiniteRepeatable(tween(12000, easing = LinearEasing), RepeatMode.Reverse),
        label = "gradient_shift",
    )
    val brush = Brush.linearGradient(
        colors = listOf(Color(0xFF111219), Color(0xFF191728), Color(0xFF21182C), Color(0xFF111219)),
        start = Offset(-500f + shift * 800f, -400f),
        end = Offset(900f + shift * 800f, 1400f),
    )
    Column(Modifier.fillMaxSize().background(brush)) { content() }
}

@Composable
private fun HomeScreen(onAccounts: () -> Unit, onYandex: () -> Unit, onPlayer: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Добро пожаловать", color = TextSecondary, fontSize = 14.sp)
                Text("Unified Music", color = TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            }
            OutlinedButton(onClick = onAccounts) {
                Icon(Icons.Default.AccountCircle, null)
                Spacer(Modifier.width(5.dp))
                Text("Аккаунт")
            }
        }
        Spacer(Modifier.height(28.dp))
        Text("Моя волна", color = TextPrimary, fontSize = 25.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Surface(Modifier.fillMaxWidth(), RoundedCornerShape(26.dp), Color.Transparent) {
            Column(
                Modifier.background(Brush.linearGradient(listOf(Color(0xFF7653B7), Color(0xFFB994FF), Color(0xFF5B91B5))))
                    .padding(22.dp)
            ) {
                Text("Твоя персональная музыка", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("Подключи Яндекс Музыку — и мы соберём волну по твоему вкусу.", color = Color(0xFFEDE5FF), fontSize = 14.sp)
                Spacer(Modifier.height(18.dp))
                Button(onClick = onYandex, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEDE5FF), contentColor = Color(0xFF35205E))) {
                    Icon(Icons.Default.PlayArrow, null)
                    Spacer(Modifier.width(5.dp))
                    Text("Слушать")
                }
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = onPlayer) {
                    Icon(Icons.Default.MusicNote, null)
                    Spacer(Modifier.width(5.dp))
                    Text("Открыть нативный плеер")
                }
            }
        }
        Spacer(Modifier.height(26.dp))
        Text("Музыкальные сервисы", color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        ServiceCard("Яндекс Музыка", "Моя волна, плейлисты и рекомендации", "Открыть", onYandex, true)
        Spacer(Modifier.height(10.dp))
        ServiceCard("Spotify", "Подключим следующим этапом", "Скоро", {}, false)
        Spacer(Modifier.height(10.dp))
        ServiceCard("YouTube Music", "Подключим следующим этапом", "Скоро", {}, false)
        Spacer(Modifier.height(10.dp))
        ServiceCard("Локальная музыка", "MP3 и другие аудиофайлы с телефона", "Выбрать трек", onPlayer, true)
    }
}

@Composable
private fun SearchScreen() {
    var query by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Spacer(Modifier.height(18.dp))
        Text("Поиск", color = TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(18.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, null) },
            placeholder = { Text("Песня, артист или альбом") },
        )
        Spacer(Modifier.height(24.dp))
        Text("Популярные разделы", color = TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        InfoTile(Icons.Default.Search, "Новые релизы", "Свежая музыка")
        InfoTile(Icons.Default.PlayArrow, "Популярное", "То, что слушают сейчас")
        InfoTile(Icons.Default.Favorite, "Рекомендации", "Подборка для тебя")
        Spacer(Modifier.height(12.dp))
        Text("Поиск песен подключим вместе с API Яндекс Музыки.", color = TextSecondary, fontSize = 14.sp)
    }
}

@Composable
private fun LibraryScreen() {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Spacer(Modifier.height(18.dp))
        Text("Моя музыка", color = TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(20.dp))
        InfoTile(Icons.Default.Favorite, "Мне нравится", "Любимые треки")
        InfoTile(Icons.Default.LibraryMusic, "Плейлисты", "Твои подборки")
        InfoTile(Icons.Default.PlayArrow, "Недавно слушали", "История прослушиваний")
        Spacer(Modifier.height(16.dp))
        Text("Подключи музыкальный аккаунт — и здесь появятся твои песни.", color = TextSecondary, fontSize = 14.sp)
    }
}

@Composable
private fun SettingsScreen(onAccounts: () -> Unit) {
    var animation by remember { mutableStateOf(true) }
    var lessAi by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp)) {
        Spacer(Modifier.height(18.dp))
        Text("Настройки", color = TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(20.dp))
        SettingSwitch("Нежный переливающийся фон", "Плавная анимация интерфейса", animation) { animation = it }
        SettingSwitch("Меньше музыки от ИИ", "Будем учитывать это в рекомендациях", lessAi) { lessAi = it }
        Spacer(Modifier.height(10.dp))
        SettingButton(Icons.Default.AccountCircle, "Аккаунты", "Яндекс Музыка и другие сервисы", onAccounts)
        SettingButton(Icons.Default.Tune, "Качество и воспроизведение", "Настроим после подключения плеера") {}
        SettingButton(Icons.Default.Settings, "О приложении", "Unified Music 0.1.0") {}
    }
}

@Composable
private fun InfoTile(icon: ImageVector, title: String, subtitle: String) {
    Surface(Modifier.fillMaxWidth().padding(bottom = 10.dp), RoundedCornerShape(18.dp), Panel) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Accent, modifier = Modifier.size(27.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = TextSecondary, fontSize = 13.sp)
            }
            Icon(Icons.Default.ChevronRight, null, tint = TextSecondary)
        }
    }
}

@Composable
private fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(bottom = 10.dp), RoundedCornerShape(18.dp), Panel) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = TextSecondary, fontSize = 13.sp)
            }
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }
}

@Composable
private fun SettingButton(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp), shape = RoundedCornerShape(18.dp)) {
        Icon(icon, null, tint = Accent)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
            Text(title, color = TextPrimary, fontSize = 16.sp)
            Text(subtitle, color = TextSecondary, fontSize = 12.sp)
        }
        Icon(Icons.Default.ChevronRight, null, tint = TextSecondary)
    }
}

@Composable
private fun ServiceCard(title: String, subtitle: String, buttonText: String, onClick: () -> Unit, enabled: Boolean) {
    Surface(Modifier.fillMaxWidth(), RoundedCornerShape(20.dp), Panel) {
        Column(Modifier.padding(18.dp)) {
            Text(title, color = TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(5.dp))
            Text(subtitle, color = TextSecondary, fontSize = 14.sp)
            Spacer(Modifier.height(14.dp))
            Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) { Text(buttonText) }
        }
    }
}

@Composable
private fun NativePlayerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val player = remember { ExoPlayer.Builder(context).build() }
    var trackTitle by remember { mutableStateOf("Трек не выбран") }
    var urlText by remember { mutableStateOf("") }
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableStateOf(0L) }
    var durationMs by remember { mutableStateOf(0L) }

    fun playUri(uri: Uri, title: String) {
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        player.play()
        trackTitle = title
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: SecurityException) {
                // Некоторые файловые менеджеры не дают постоянное разрешение.
                // Разовое разрешение всё равно достаточно для текущего запуска.
            }
            playUri(uri, uri.lastPathSegment ?: "Выбранный трек")
        }
    }

    DisposableEffect(player) {
        onDispose { player.release() }
    }

    LaunchedEffect(player) {
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.coerceAtLeast(0L)
            isPlaying = player.isPlaying
            delay(400)
        }
    }

    SoftBackground {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = onBack) { Text("Назад") }
            Spacer(Modifier.height(22.dp))
            Text("Мой плеер", color = TextPrimary, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("Слушай MP3 с телефона или разрешённую аудиоссылку", color = TextSecondary, fontSize = 15.sp)
            Spacer(Modifier.height(22.dp))

            Surface(
                Modifier.fillMaxWidth().height(250.dp),
                RoundedCornerShape(28.dp),
                Color.Transparent,
            ) {
                Column(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(Color(0xFF6A4BA8), Color(0xFFB994FF), Color(0xFF4F8FA3)),
                            ),
                        )
                        .padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(Icons.Default.MusicNote, null, tint = Color.White, modifier = Modifier.size(72.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("Unified Music", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("Нативное воспроизведение", color = Color(0xFFEDE5FF), fontSize = 14.sp)
                }
            }

            Spacer(Modifier.height(18.dp))
            Text(trackTitle, color = TextPrimary, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            Spacer(
