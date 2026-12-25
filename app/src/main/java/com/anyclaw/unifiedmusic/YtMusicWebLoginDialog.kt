package com.anyclaw.unifiedmusic

import android.annotation.SuppressLint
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
fun YtMusicWebLoginDialog(
    onDismiss: () -> Unit,
    onCookieCaptured: (String) -> Unit
) {
    var capturedCookie by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    fun syncCookies(): String {
        val cm = CookieManager.getInstance()
        cm.flush()
        val c1 = cm.getCookie("https://youtube.com").orEmpty()
        val c2 = cm.getCookie("https://youtube.com").orEmpty()
        val merged = listOf(c1, c2).filter { it.isNotBlank() }.joinToString("; ")
        if (merged.isNotBlank()) {
            capturedCookie = merged
        }
        return merged
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("‹ Войти", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(onClick = {
                        webViewRef?.loadUrl("https://youtube.com")
                    }) {
                        Text("Перейти в YT Music", fontSize = 13.sp)
                    }
                }

                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            webViewRef = this
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.userAgentString =
                                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean = false

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    val c = syncCookies()
                                    if (url != null && url.contains("https://youtube.com") &&
                                        (c.contains("SAPISID=") || c.contains("__Secure-3PAPISID="))
                                    ) {
                                        onCookieCaptured(c)
                                    }
                                }
                            }
                            loadUrl("https://google.com")
                        }
                    }
                )

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                    tonalElevation = 6.dp
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Ваш YouTube Cookie",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = capturedCookie,
                            onValueChange = { capturedCookie = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("Заполнится автоматически после входа...") },
                            singleLine = true
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                val finalCookie = capturedCookie.ifBlank { syncCookies() }
                                if (finalCookie.isNotBlank()) {
                                    onCookieCaptured(finalCookie)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text("Установить", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
