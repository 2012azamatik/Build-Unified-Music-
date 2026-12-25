package com.anyclaw.unifiedmusic

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YtMusicWebLoginDialog(
    onDismiss: () -> Unit,
    onCookieCaptured: (String) -> Unit
) {
    var statusText by remember { mutableStateOf("Войдите в аккаунт ниже") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    fun tryGrabCookie(): Boolean {
        val cm = CookieManager.getInstance()
        cm.flush()
        val c1 = cm.getCookie("https://youtube.com").orEmpty()
        val c2 = cm.getCookie("https://youtube.com").orEmpty()
        val merged = listOf(c1, c2).filter { it.isNotBlank() }.joinToString("; ")
        if (merged.contains("SAPISID=") || merged.contains("__Secure-3PAPISID=")) {
            onCookieCaptured(merged)
            return true
        }
        return false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onDismiss) { Text("Закрыть") }
                    TextButton(onClick = {
                        if (!tryGrabCookie()) {
                            statusText = "Открываем YT Music..."
                            webViewRef?.loadUrl("https://youtube.com")
                        }
                    }) { Text("Сохранить вход") }
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewRef = this
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.userAgentString =
                                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean = false

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    if (url != null) {
                                        if (url.contains("https://youtube.com") || url.contains("youtube.com")) {
                                            tryGrabCookie()
                                        } else if (url.startsWith("https://www.google.")) {
                                            view?.loadUrl("https://youtube.com")
                                        }
                                    }
                                }
                            }
                            loadUrl("https://google.com")
                        }
                    }
                )
            }
        }
    }
}
