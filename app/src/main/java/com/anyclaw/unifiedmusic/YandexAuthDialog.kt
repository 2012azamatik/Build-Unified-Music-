package com.anyclaw.unifiedmusic

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.anyclaw.unifiedmusic.data.auth.YandexDeviceAuth
import com.anyclaw.unifiedmusic.data.yandex.YandexMusicApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val YANDEX_CLIENT_ID = "23cabbbdc6cd418abb4b39c32c41195d"
private const val YANDEX_AUTH_URL = "https://oauth.yandex.ru/authorize?response_type=token&client_id=$YANDEX_CLIENT_ID"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YandexAuthDialog(
    onDismiss: () -> Unit,
    onSuccess: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var mode by remember { mutableStateOf("code") }
    var manualToken by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var isVerifying by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    var deviceAttempt by remember { mutableStateOf(0) }
    var userCode by remember { mutableStateOf("") }
    var verificationUrl by remember { mutableStateOf("https://oauth.yandex.ru/device") }
    var deviceStatus by remember { mutableStateOf("Подготовка кода…") }
    var deviceError by remember { mutableStateOf<String?>(null) }

    fun processToken(rawToken: String) {
        val cleanToken = rawToken.trim().let {
            if (it.startsWith("OAuth ", ignoreCase = true)) it.substring(6).trim() else it
        }
        if (cleanToken.isBlank()) {
            errorText = "Токен пустой"
            return
        }
        if (isVerifying) return
        isVerifying = true
        isLoading = true
        errorText = null

        scope.launch {
            try {
                val api = YandexMusicApi(cleanToken)
                val status = api.fetchAccountStatus()
                if (status.uid <= 0L) throw IllegalStateException("Сессия Яндекс Музыки недействительна. Войдите заново")
                withContext(Dispatchers.Main) {
                    isLoading = false
                    isVerifying = false
                    Toast.makeText(context, "Яндекс ID подключён!", Toast.LENGTH_SHORT).show()
                    onSuccess(cleanToken)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    isLoading = false
                    isVerifying = false
                    errorText = e.message ?: "Не удалось проверить токен Яндекс Музыки"
                }
            }
        }
    }

    DisposableEffect(mode, deviceAttempt) {
        if (mode == "code") {
            val auth = YandexDeviceAuth(YANDEX_CLIENT_ID)
            auth.start(
                onCode = { code, url ->
                    userCode = code
                    verificationUrl = url
                    deviceError = null
                    deviceStatus = "Введите этот код на странице Яндекса"
                },
                onStatus = { status -> deviceStatus = status },
                onSuccess = { token -> processToken(token) },
                onError = { message ->
                    deviceError = message
                    deviceStatus = ""
                }
            )
            onDispose { auth.cancel() }
        } else {
            onDispose { }
        }
    }

    fun copyCode() {
        if (userCode.isBlank()) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Код Яндекс ID", userCode))
        Toast.makeText(context, "Код скопирован", Toast.LENGTH_SHORT).show()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF17131F)) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                TopAppBar(
                    title = { Text("Вход в Яндекс Музыку", fontWeight = FontWeight.Bold) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Закрыть")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF211D2D), titleContentColor = Color.White, navigationIconContentColor = Color.White)
                )

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(selected = mode == "code", onClick = { mode = "code"; errorText = null }, label = { Text("По коду") })
                    FilterChip(selected = mode == "web", onClick = { mode = "web"; errorText = null }, label = { Text("WebView") })
                    FilterChip(selected = mode == "token", onClick = { mode = "token"; errorText = null }, label = { Text("Токен") })
                }

                (errorText ?: deviceError)?.let { err ->
                    Text(
                        text = err,
                        color = Color(0xFFFF85AD),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)
                    )
                }

                when (mode) {
                    "code" -> {
                        Column(
                            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                "Быстрый вход без встроенного браузера: откройте ссылку на этом или другом телефоне и введите код.",
                                color = Color(0xFFCFC6DF),
                                fontSize = 14.sp,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(18.dp))

                            Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = Color(0xFF2B233B)) {
                                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Код подтверждения", color = Color(0xFFCFC6DF), fontSize = 13.sp)
                                    Spacer(Modifier.height(8.dp))
                                    SelectionContainer {
                                        Text(
                                            text = userCode.ifBlank { "••••••••" },
                                            color = Color(0xFFFFD600),
                                            fontSize = 36.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontFamily = FontFamily.Monospace,
                                            letterSpacing = 3.sp,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    SelectionContainer {
                                        Text(verificationUrl, color = Color(0xFFC29AFF), fontSize = 13.sp, textAlign = TextAlign.Center)
                                    }
                                }
                            }

                            Spacer(Modifier.height(16.dp))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
                                if (deviceStatus.isNotBlank() && deviceError == null && !isVerifying) {
                                    CircularProgressIndicator(color = Color(0xFFC29AFF), strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                }
                                Text(deviceStatus.ifBlank { if (isVerifying) "Проверка аккаунта…" else "" }, color = Color(0xFFCFC6DF), fontSize = 13.sp, textAlign = TextAlign.Center)
                            }

                            Spacer(Modifier.height(20.dp))
                            Button(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(verificationUrl)))
                                    }.onFailure { Toast.makeText(context, "Не найден браузер на устройстве", Toast.LENGTH_LONG).show() }
                                },
                                enabled = userCode.isNotBlank(),
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD600), contentColor = Color.Black)
                            ) {
                                Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(19.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Открыть страницу для ввода кода", fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { copyCode() },
                                enabled = userCode.isNotBlank(),
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, tint = Color(0xFFC29AFF), modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Скопировать код", color = Color(0xFFC29AFF))
                            }
                            TextButton(
                                onClick = {
                                    userCode = ""
                                    deviceError = null
                                    errorText = null
                                    deviceStatus = "Запрашиваем новый код…"
                                    deviceAttempt++
                                }
                            ) { Text("Получить новый код", color = Color(0xFFC29AFF)) }
                            Text("После ввода кода нажмите «Разрешить» на странице Яндекса — приложение подхватит вход само.", color = Color(0xFF9E95B5), fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                    }

                    "web" -> {
                        Column(Modifier.fillMaxSize()) {
                            Text("Если токен не поймается автоматически, вернитесь во вкладку «По коду» — это самый стабильный способ.", color = Color(0xFFCFC6DF), fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                            Box(Modifier.fillMaxWidth().weight(1f)) {
                                AndroidView(
                                    factory = { ctx ->
                                        WebView(ctx).apply {
                                            settings.javaScriptEnabled = true
                                            settings.domStorageEnabled = true
                                            settings.loadWithOverviewMode = true
                                            settings.useWideViewPort = true
                                            webViewClient = object : WebViewClient() {
                                                private fun checkUrlForToken(url: String?): Boolean {
                                                    if (url == null) return false
                                                    val parsedUri = Uri.parse(url)
                                                    if (!parsedUri.scheme.equals("https", ignoreCase = true)) return false
                                                    val host = parsedUri.host ?: return false
                                                    val isOfficialYandex = host.equals("yandex.ru", ignoreCase = true) || host.endsWith(".yandex.ru") ||
                                                        host.equals("yandex.com", ignoreCase = true) || host.endsWith(".yandex.com") ||
                                                        host.equals("yandex.kz", ignoreCase = true) || host.endsWith(".yandex.kz")
                                                    if (!isOfficialYandex) return false
                                                    val fragment = parsedUri.fragment ?: return false
                                                    for (param in fragment.split("&")) {
                                                        val parts = param.split("=")
                                                        if (parts.size == 2 && parts[0] == "access_token" && parts[1].isNotBlank()) {
                                                            stopLoading()
                                                            runCatching {
                                                                CookieManager.getInstance().removeAllCookies(null)
                                                                CookieManager.getInstance().flush()
                                                                WebStorage.getInstance().deleteAllData()
                                                                clearCache(true)
                                                            }
                                                            processToken(parts[1])
                                                            return true
                                                        }
                                                    }
                                                    return false
                                                }

                                                override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                                                    return checkUrlForToken(request?.url?.toString()) || super.shouldOverrideUrlLoading(view, request)
                                                }

                                                override fun onPageFinished(view: WebView?, url: String?) {
                                                    super.onPageFinished(view, url)
                                                    checkUrlForToken(url)
                                                }

                                                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                                    super.doUpdateVisitedHistory(view, url, isReload)
                                                    checkUrlForToken(url)
                                                }
                                            }
                                            loadUrl(YANDEX_AUTH_URL)
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }

                    "token" -> {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Вставьте OAuth-токен Яндекс Музыки (например, начинается с y0_ или AQAAA):", color = Color(0xFFCFC6DF), fontSize = 14.sp)
                            OutlinedTextField(
                                value = manualToken,
                                onValueChange = { manualToken = it },
                                label = { Text("OAuth-токен Яндекса", color = Color(0xFFB6AFC8)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = Color(0xFFC29AFF), unfocusedBorderColor = Color(0xFF53486B), focusedTextColor = Color.White, unfocusedTextColor = Color.White)
                            )
                            Button(
                                onClick = { processToken(manualToken) },
                                enabled = !isVerifying,
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFD600), contentColor = Color.Black)
                            ) {
                                if (isLoading) CircularProgressIndicator(color = Color.Black, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                else Text("Проверить и сохранить", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}
