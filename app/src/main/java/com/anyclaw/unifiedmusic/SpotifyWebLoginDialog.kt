package com.anyclaw.unifiedmusic

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBackIosNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
    var isLoading by remember { mutableStateOf(true) }
    var alreadyCaptured by remember { mutableStateOf(false) }

    fun grabCookie(): String {
        val cm = CookieManager.getInstance()
        cm.flush()
        val c1 = cm.getCookie("https://spotify.com").orEmpty()
        val c2 = cm.getCookie("https://spotify.com").orEmpty()
        return listOf(c1, c2).filter { it.isNotBlank() }.joinToString("; ")
    }

    fun tryAutoCapture(view: WebView?) {
        if (alreadyCaptured) return
        val cookie = grabCookie()
        if (!cookie.contains("sp_dc=")) return
        if (view == null) {
            alreadyCaptured = true
            onSessionCaptured(cookie, null)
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
            if (!alreadyCaptured) {
                alreadyCaptured = true
                val cleanToken = raw?.trim('"')?.takeIf { it.isNotBlank() && it != "null" }
                onSessionCaptured(cookie, cleanToken)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF121212))
                .statusBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.ArrowBackIosNew,
                        contentDescription = "Назад",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "Войти в Spotify",
                    color = Color.White,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            if (isLoading) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = Color(0xFF1DB954),
                    trackColor = Color(0xFF282828)
                )
            }

            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(android.graphics.Color.parseColor("#121212"))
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
                                if (url != null && url.contains("https://spotify.com")) {
                                    tryAutoCapture(view)
                                }
                            }
                        }
                        loadUrl(loginUrl)
                    }
                }
            )
        }
    }
}
