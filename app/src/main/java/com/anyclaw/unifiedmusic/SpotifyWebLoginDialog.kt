package com.anyclaw.unifiedmusic

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SpotifyWebLoginDialog(
    onDismiss: () -> Unit,
    onSessionCaptured: (cookie: String, token: String?) -> Unit
) {
    val loginUrl = "https://spotify.com"
    var statusText by remember { mutableStateOf("Загрузка страницы входа Spotify...") }
    var isLoading by remember { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    fun grabCookie(): String {
        val cm = CookieManager.getInstance()
        cm.flush()
        val c1 = cm.getCookie("https://spotify.com").orEmpty()
        val c2 = cm.getCookie("https://spotify.com").orEmpty()
        return listOf(c1, c2).filter { it.isNotBlank() }.joinToString("; ")
    }

    fun extractTokenFromWebView(view: WebView?) {
        val cookie = grabCookie()
        if (view == null) {
            if (cookie.contains("sp_dc=")) onSessionCaptured(cookie, null)
            return
        }
        val js = """
            (function() {
                try {
                    var el = document.getElementById('session');
                    if (el && el.textContent) {
                        var j = JSON.parse(el.textContent);
                        if (j.accessToken) return j.accessToken;
                    }
                } catch(e) {}
                try {
                    var xhr = new XMLHttpRequest();
                    xhr.open('GET', '/get_access_token?reason=transport&productType=web_player', false);
                    xhr.send(null);
                    if (xhr.status === 200) {
                        var r = JSON.parse(xhr.responseText);
                        if (r.accessToken) return r.accessToken;
                    }
                } catch(e) {}
                return '';
            })();
        """.trimIndent()
        view.evaluateJavascript(js) { raw ->
            val cleanToken = raw?.trim('"')?.takeIf { it.isNotBlank() && it != "null" }
            if (!cleanToken.isNullOrBlank() || cookie.contains("sp_dc=")) {
                onSessionCaptured(cookie, cleanToken)
            } else {
                statusText = "Войдите в аккаунт выше и нажмите кнопку"
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onDismiss) { Text("‹ Назад", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                    TextButton(onClick = { webViewRef?.loadUrl(loginUrl) }) { Text("Обновить", fontSize = 13.sp) }
                }

                if (isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewRef = this
                            setBackgroundColor(android.graphics.Color.WHITE)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.databaseEnabled = true
                            settings.userAgentString =
                                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    super.onPageStarted(view, url, favicon)
                                    isLoading = true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    isLoading = false
                                    statusText = "Войдите в свой аккаунт Spotify"
                                    val c = grabCookie()
                                    if (url != null && url.contains("https://spotify.com") && c.contains("sp_dc=")) {
                                        extractTokenFromWebView(view)
                                    }
                                }
                            }
                            loadUrl(loginUrl)
                        }
                    }
                )

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                    tonalElevation = 6.dp
                ) {
                    Column(modifier = Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(statusText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { extractTokenFromWebView(webViewRef) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("Подключить Spotify", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
}
