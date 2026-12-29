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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.anyclaw.unifiedmusic.data.yandex.YandexMusicApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val YANDEX_CLIENT_ID = "23cabbbdc6cd418abb4b39c32c41195d"
private const val YANDEX_AUTH_URL = "https://oauth.yandex.ru/authorize?response_type=token&client_id=$YANDEX_CLIENT_ID"
private const val CHROME_USER_AGENT = "Mozilla/5.0 (Linux; Android 14; SM-S918B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

@Composable
fun YandexAuthDialog(
    onDismiss: () -> Unit,
    onSuccess: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showManualInput by remember { mutableStateOf(false) }
    var manualToken by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var isVerifying by remember { mutableStateOf(false) }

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
                if (status.uid <= 0L) {
                    throw IllegalStateException("Сессия Яндекс Музыки устарела или недействительна. Войдите в аккаунт заново")
                }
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
                    errorText = e.message ?: "Сессия Яндекс Музыки устарела или недействительна. Войдите в аккаунт заново"
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF211D2D),
        title = {
            Text(
                text = "Вход в Яндекс Музыку",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.85f),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (isVerifying || isLoading && !showManualInput) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = Color(0xFFC29AFF), modifier = Modifier.size(40.dp))
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = if (isVerifying) "Проверка аккаунта..." else "Загрузка...",
                                color = Color(0xFFB6AFC8),
                                fontSize = 14.sp
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.userAgentString = CHROME_USER_AGENT
                                    settings.loadWithOverviewMode = true
                                    settings.useWideViewPort = true

                                    webViewClient = object : WebViewClient() {
                                        private fun checkUrlForToken(url: String?): Boolean {
                                            if (url == null) return false
                                            val parsedUri = Uri.parse(url)
                                            val scheme = parsedUri.scheme
                                            if (!scheme.equals("https", ignoreCase = true)) return false

                                            val host = parsedUri.host ?: return false
                                            // 4. Яндекс: принимай токен только по https и с доменов yandex.ru, yandex.com, yandex.kz или их поддоменов.
                                            // Не ограничивайся oauth.yandex.ru: редирект может идти на другой хост.
                                            val isOfficialYandex = host.equals("yandex.ru", ignoreCase = true) || host.endsWith(".yandex.ru") ||
                                                host.equals("yandex.com", ignoreCase = true) || host.endsWith(".yandex.com") ||
                                                host.equals("yandex.kz", ignoreCase = true) || host.endsWith(".yandex.kz")

                                            if (!isOfficialYandex) return false

                                            val fragment = parsedUri.fragment
                                            if (!fragment.isNullOrBlank()) {
                                                val params = fragment.split("&")
                                                for (param in params) {
                                                    val parts = param.split("=")
                                                    if (parts.size == 2 && parts[0] == "access_token") {
                                                        val token = parts[1]
                                                        if (token.isNotBlank()) {
                                                            // Stop loading immediately
                                                            stopLoading()
                                                            // Clear sensitive cookies/cache
                                                            runCatching {
                                                                CookieManager.getInstance().removeAllCookies(null)
                                                                CookieManager.getInstance().flush()
                                                                WebStorage.getInstance().deleteAllData()
                                                                clearCache(true)
                                                            }
                                                            processToken(token)
                                                            return true
                                                        }
                                                    }
                                                }
                                            }
                                            return false
                                        }

                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: android.webkit.WebResourceRequest?
                                        ): Boolean {
                                            val url = request?.url?.toString()
                                            if (checkUrlForToken(url)) return true
                                            return super.shouldOverrideUrlLoading(view, request)
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            super.onPageFinished(view, url)
                                            checkUrlForToken(url)
                                        }

                                        override fun doUpdateVisitedHistory(
                                            view: WebView?,
                                            url: String?,
                                            isReload: Boolean
                                        ) {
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

                Spacer(Modifier.height(8.dp))

                errorText?.let { err ->
                    Text(
                        text = err,
                        color = Color(0xFFFF85AD),
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                }

                TextButton(
                    onClick = { showManualInput = !showManualInput }
                ) {
                    Text(
                        text = if (showManualInput) "Скрыть ввод токена" else "Ввести токен вручную",
                        color = Color(0xFFC29AFF),
                        fontSize = 13.sp
                    )
                }

                AnimatedVisibility(visible = showManualInput) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = manualToken,
                            onValueChange = { manualToken = it },
                            label = { Text("OAuth-токен Яндекса", color = Color(0xFFB6AFC8)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = Color(0xFFC29AFF),
                                unfocusedBorderColor = Color(0xFF53486B),
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            )
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = { processToken(manualToken) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFFFD600),
                                contentColor = Color.Black
                            )
                        ) {
                            Text("Сохранить токен", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Закрыть", color = Color(0xFFC29AFF))
            }
        }
    )
}
