package com.anyclaw.unifiedmusic

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import android.webkit.ConsoleMessage
import androidx.annotation.RequiresApi
import android.webkit.CookieManager
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.anyclaw.unifiedmusic.data.spotify.SpotifyApi
import com.anyclaw.unifiedmusic.data.spotify.SpotifyTokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val SPOTIFY_MOBILE_UA = "Mozilla/5.0 (Linux; Android 14; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
private const val SPOTIFY_DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
private const val SPOTIFY_LOGIN_URL = "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotifyLoginDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SpotifyTokenStore(context) }
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf("menu") }
    var isLoading by remember { mutableStateOf(false) }
    var desktopMode by remember { mutableStateOf(false) }
    var isChecking by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var cookieInput by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val attemptFinished = remember { java.util.concurrent.atomic.AtomicBoolean(false) }

    fun finishWithSpDc(rawCookie: String) {
        val value = extractSpDcValue(rawCookie)
        if (value.isBlank()) {
            errorText = "Не нашёл значение sp_dc. Вставьте значение cookie или строку вида sp_dc=..."
            return
        }
        if (isChecking || attemptFinished.get()) return
        isChecking = true
        errorText = null
        statusText = "Проверяем подключение к Spotify…"
        scope.launch {
            var result: Boolean? = null
            try {
                result = withTimeoutOrNull(15_000) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            store.putSpDc(value)
                            store.putAccessToken(null, 0L, false)
                            SpotifyApi(store).getValidAccessToken()
                            if (store.getSpDc().isNullOrBlank() || store.isGuest()) {
                                throw IllegalStateException("Spotify отклонил cookie sp_dc (401 или истёк срок). Войдите заново и попробуйте снова")
                            }
                            true
                        }.getOrDefault(false)
                    }
                }
            } finally {
                isChecking = false
            }
            if (result == true) {
                attemptFinished.set(true)
                statusText = "Подключено!"
                CookieManager.getInstance().removeAllCookies(null)
                Toast.makeText(context, "Spotify успешно подключён!", Toast.LENGTH_LONG).show()
                onDismiss()
            } else {
                statusText = ""
                errorText = "Таймаут или ошибка проверки cookie Spotify"
            }
        }
    }

    fun checkCookiesNow() {
        val cookie = findSpotifyDcCookie()
        if (!cookie.isNullOrBlank()) finishWithSpDc(cookie)
        else if (!isChecking) {
            statusText = ""
            errorText = "Cookie sp_dc пока нет. Войдите в аккаунт на странице Spotify или вставьте sp_dc во вкладке «sp_dc»."
        }
    }

    LaunchedEffect(isLoading) {
        if (isLoading) {
            delay(12_000L)
            isLoading = false
        }
    }

    LaunchedEffect(mode) {
        if (mode == "web") {
            while (true) {
                val cookie = findSpotifyDcCookie()
                if (!cookie.isNullOrBlank() && !attemptFinished.get()) finishWithSpDc(cookie)
                if (attemptFinished.get()) break
                delay(4000L)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF121417)) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                TopAppBar(
                    title = { Text("Spotify", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) { Icon(Icons.Default.Close, contentDescription = "Закрыть") }
                    },
                    actions = {
                        if (mode != "menu") {
                            TextButton(onClick = { mode = "menu"; errorText = null; statusText = "" }) {
                                Text("Режимы", color = Color(0xFF1ED760))
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF1B1E22), titleContentColor = Color.White, navigationIconContentColor = Color.White)
                )

                if (mode == "web" && isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Color(0xFF1ED760), trackColor = Color(0x221ED760))
                }

                if (mode != "web") {
                    (errorText ?: statusText.takeIf { it.isNotBlank() })?.let { msg ->
                        Text(
                            msg,
                            color = if (errorText != null) Color(0xFFFF8A9B) else Color(0xFF1ED760),
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
                        )
                    }
                }

                when (mode) {
                    "menu" -> {
                        Column(
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Spacer(Modifier.height(18.dp))
                            Surface(modifier = Modifier.size(88.dp), shape = CircleShape, color = Color(0xFF1ED760)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color.Black, modifier = Modifier.size(48.dp))
                                }
                            }
                            Spacer(Modifier.height(18.dp))
                            Text("Подключите Spotify", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "Раньше окно могло показывать пустой серый экран. Теперь есть несколько способов — выберите подходящий:",
                                color = Color(0xFFB6BDC8),
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(26.dp))
                            Button(
                                onClick = { mode = "web"; errorText = null; statusText = "" },
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1ED760), contentColor = Color.Black)
                            ) { Text("Открыть окно входа Spotify", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                            Spacer(Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = { mode = "cookie"; errorText = null },
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp)
                            ) { Text("Вставить cookie sp_dc", color = Color(0xFF1ED760), fontSize = 15.sp) }
                            Spacer(Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = {
                                    val api = SpotifyApi(store)
                                    val codeVerifier = api.generateCodeVerifier()
                                    val state = api.generateState()
                                    val codeChallenge = api.generateCodeChallenge(codeVerifier)
                                    store.putPkceCodeVerifier(codeVerifier)
                                    store.putPkceState(state)
                                    val authorizeUrl = api.buildAuthorizeUrl(state, codeChallenge)
                                    runCatching {
                                        CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(authorizeUrl))
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1DB954), contentColor = Color.Black)
                            ) { Text("Войти в Spotify через браузер (Custom Tabs, PKCE)", color = Color.Black, fontSize = 15.sp) }
                            Spacer(Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = {
                                    runCatching { openSpotifyInBrowser(context) }
                                },
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(16.dp)
                            ) { Text("Открыть Spotify в браузере", color = Color.White, fontSize = 15.sp) }
                            Spacer(Modifier.height(16.dp))
                            Text("Совет: если окно входа опять покажется пустым — нажмите «Обновить» или «Режим ПК», а лучше используйте вход через sp_dc.", color = Color(0xFF8E97A3), fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                    }

                    "web" -> {
                        Column(Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                TextButton(onClick = { webViewRef?.loadUrl(SPOTIFY_LOGIN_URL) }) {
                                    Text("Обновить", color = Color(0xFF1ED760), fontSize = 13.sp)
                                }
                                TextButton(onClick = {
                                    desktopMode = !desktopMode
                                    webViewRef?.settings?.userAgentString = if (desktopMode) SPOTIFY_DESKTOP_UA else SPOTIFY_MOBILE_UA
                                    webViewRef?.reload()
                                }) { Text(if (desktopMode) "Режим ПК" else "Режим телефона", color = Color(0xFF1ED760), fontSize = 13.sp) }
                                TextButton(onClick = { checkCookiesNow() }, enabled = !isChecking) {
                                    Text(if (isChecking) "Проверяем…" else "Я вошёл", color = Color(0xFF1ED760), fontSize = 13.sp)
                                }
                                TextButton(onClick = { mode = "cookie"; errorText = null }) {
                                    Text("sp_dc", color = Color(0xFFCFC6DF), fontSize = 13.sp)
                                }
                            }
                            Box(Modifier.fillMaxWidth().weight(1f)) {
                                AndroidView(
                                    modifier = Modifier.fillMaxSize(),
                                    factory = { ctx ->
                                        WebView(ctx).apply {
                                            setBackgroundColor(android.graphics.Color.WHITE)
                                            settings.javaScriptEnabled = true
                                            settings.domStorageEnabled = true
                                            settings.databaseEnabled = true
                                            settings.loadWithOverviewMode = true
                                            settings.useWideViewPort = true
                                            settings.javaScriptCanOpenWindowsAutomatically = true
                                            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                            settings.mediaPlaybackRequiresUserGesture = false
                                            settings.userAgentString = SPOTIFY_MOBILE_UA
                                            val cm = CookieManager.getInstance()
                                            cm.setAcceptCookie(true)
                                            cm.setAcceptThirdPartyCookies(this, true)

                                            var blankReloads = 0
                                            webViewClient = object : WebViewClient() {
                                                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                                    isLoading = true
                                                    Log.d("SpotifyLogin", "WebView onPageStarted: $url")
                                                }

                                                override fun onPageFinished(view: WebView?, url: String?) {
                                                    isLoading = false
                                                    runCatching { CookieManager.getInstance().flush() }
                                                    val u = url ?: ""
                                                    Log.d("SpotifyLogin", "WebView onPageFinished: $url")
                                                    if (u.isBlank() || u == "about:blank") {
                                                        if (blankReloads < 2) {
                                                            blankReloads++
                                                            Log.w("SpotifyLogin", "WebView blank page, reload attempt $blankReloads")
                                                            view?.reload()
                                                        } else {
                                                            errorText = "Не удалось загрузить страницу Spotify. Нажмите «Обновить», включите «Режим ПК» или используйте вкладку «sp_dc»."
                                                        }
                                                    } else {
                                                        blankReloads = 0
                                                    }
                                                    findSpotifyDcCookie()?.let { finishWithSpDc(it) }
                                                }

                                                @Suppress("DEPRECATION")
                                                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                                    if (request?.isForMainFrame == true) {
                                                        isLoading = false
                                                        val code = error?.errorCode ?: -1
                                                        val desc = error?.description ?: "unknown"
                                                        Log.e("SpotifyLogin", "WebView onReceivedError mainFrame: url=${request.url} code=$code desc=$desc")
                                                        errorText = "Ошибка загрузки: $desc (код $code)"
                                                    }
                                                }

                                                @RequiresApi(Build.VERSION_CODES.M)
                                                override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                                                    if (request?.isForMainFrame == true) {
                                                        val code = errorResponse?.statusCode ?: -1
                                                        val url = request.url.toString()
                                                        Log.e("SpotifyLogin", "WebView onReceivedHttpError mainFrame: url=$url status=$code")
                                                        if (code >= 400) {
                                                            errorText = "HTTP ошибка $code при загрузке Spotify"
                                                        }
                                                    }
                                                }

                                                @RequiresApi(Build.VERSION_CODES.O)
                                                override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                                    val didCrash = detail?.didCrash() ?: false
                                                    Log.e("SpotifyLogin", "WebView onRenderProcessGone: didCrash=$didCrash")
                                                    return didCrash
                                                }

                                                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                                                    val u = url ?: return false
                                                    Log.d("SpotifyLogin", "WebView shouldOverrideUrlLoading: $u")
                                                    if (u.startsWith("intent://")) {
                                                        runCatching {
                                                            val intent = Intent.parseUri(u, Intent.URI_INTENT_SCHEME)
                                                            if (intent.resolveActivity(ctx.packageManager) != null) {
                                                                ctx.startActivity(intent)
                                                            }
                                                        }
                                                        return true
                                                    }
                                                    if (u.startsWith("spotify://") || u.startsWith("market://")) {
                                                        runCatching {
                                                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
                                                        }
                                                        return true
                                                    }
                                                    return false
                                                }
                                            }

                                            webChromeClient = object : WebChromeClient() {
                                                override fun onConsoleMessage(message: ConsoleMessage?): Boolean {
                                                    Log.d("SpotifyLogin", "WebView console: ${message?.message()} [${message?.sourceId()}:${message?.lineNumber()}]")
                                                    return true
                                                }

                                                override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                                                    Log.d("SpotifyLogin", "WebView JS alert: $message")
                                                    result?.confirm()
                                                    return true
                                                }

                                                override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                                                    Log.d("SpotifyLogin", "WebView JS confirm: $message")
                                                    result?.confirm()
                                                    return true
                                                }

                                                override fun onJsPrompt(view: WebView?, url: String?, message: String?, defaultValue: String?, result: JsPromptResult?): Boolean {
                                                    Log.d("SpotifyLogin", "WebView JS prompt: $message")
                                                    result?.confirm(defaultValue)
                                                    return true
                                                }
                                            }

                                            webViewRef = this
                                            // Загружаем страницу только после присоединения к окну диалога,
                                            // иначе WebView может остаться серым/пустым.
                                            post { loadUrl(SPOTIFY_LOGIN_URL) }
                                        }
                                    }
                                )
                            }
                            if (isChecking || statusText.isNotBlank() || errorText != null) {
                                Text(
                                    text = errorText ?: if (isChecking) "Проверяем сессию Spotify…" else statusText,
                                    color = if (errorText != null) Color(0xFFFF8A9B) else Color(0xFF1ED760),
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    "cookie" -> {
                        Column(
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text("Вход по cookie sp_dc — работает даже когда окно Spotify глючит", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(
                                "sp_dc — сессионная кука Spotify. Как скопировать с компьютера или браузера:\n" +
                                    "1. Войдите в аккаунт на open.spotify.com.\n" +
                                    "2. Откройте инструменты разработчика (F12) → Application → Cookies → spotify.com.\n" +
                                    "3. Найдите имя sp_dc и скопируйте только его Value (или всю строку Cookie целиком).\n\n" +
                                    "Кука сохраняется в зашифрованном хранилище приложения.",
                                color = Color(0xFFB6BDC8),
                                fontSize = 13.sp
                            )
                            OutlinedTextField(
                                value = cookieInput,
                                onValueChange = { cookieInput = it; errorText = null },
                                label = { Text("Значение sp_dc или строка cookies") },
                                minLines = 2,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color(0xFF1ED760), focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                            )
                            Button(
                                onClick = { finishWithSpDc(cookieInput) },
                                enabled = !isChecking && cookieInput.isNotBlank(),
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1ED760), contentColor = Color.Black)
                            ) {
                                if (isChecking) CircularProgressIndicator(color = Color.Black, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                else Text("Проверить и войти", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun extractSpDcValue(input: String): String {
    val trimmed = input.trim()
    val marker = "sp_dc="
    val idx = trimmed.indexOf(marker, ignoreCase = true)
    val raw = if (idx >= 0) trimmed.substring(idx + marker.length).takeWhile { it != ';' && !it.isWhitespace() } else trimmed
    return raw.trim().trim('"', '\'')
}

private fun openSpotifyInBrowser(context: Context) {
    val url = "https://open.spotify.com/"
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
    val pm = context.packageManager
    val browsers = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        .filter { !it.activityInfo.packageName.contains("spotify", ignoreCase = true) }
    if (browsers.isNotEmpty()) {
        // Открываем первый доступный браузер (не Spotify). Предпочтение дефолтному браузеру
        // опущено: getDefaultBrowserPackageNameAsUser — скрытый API, недоступный в compileSdk.
        intent.setPackage(browsers.first().activityInfo.packageName)
    }
    context.startActivity(intent)
}

private fun findSpotifyDcCookie(): String? {
    val cm = CookieManager.getInstance()
    val urls = listOf("https://open.spotify.com", "https://accounts.spotify.com", "https://www.spotify.com", "https://spotify.com")
    for (url in urls) {
        val header = runCatching { cm.getCookie(url) }.getOrNull() ?: continue
        for (part in header.split(";")) {
            val trimmed = part.trim()
            if (trimmed.startsWith("sp_dc=", ignoreCase = true)) {
                val value = trimmed.substringAfter("=", "").substringBefore(";").trim()
                if (value.isNotBlank()) return value
            }
        }
    }
    return null
}
