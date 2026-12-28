package com.anyclaw.unifiedmusic
import androidx.compose.ui.unit.dp

import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.anyclaw.unifiedmusic.data.spotify.SpotifyApi
import com.anyclaw.unifiedmusic.data.spotify.SpotifyTokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SpotifyLoginDialog(onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember { SpotifyTokenStore(context) }
    val scope = rememberCoroutineScope()
    var loggedIn by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Вход в Spotify") },
        text = {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(vertical = 8.dp),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.userAgentString = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                checkSpDc(ctx, store) {
                                    if (!loggedIn) {
                                        loggedIn = true
                                        scope.launch {
                                            runCatching {
                                                SpotifyApi(store).getValidAccessToken()
                                            }.onSuccess {
                                                Toast.makeText(ctx, "Spotify успешно подключён!", Toast.LENGTH_LONG).show()
                                                CookieManager.getInstance().removeAllCookies(null)
                                                onDismiss()
                                            }.onFailure {
                                                Toast.makeText(ctx, "Ошибка входа: ${it.message}", Toast.LENGTH_SHORT).show()
                                                loggedIn = false
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        loadUrl("https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F")
                    }
                }
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Закрыть")
            }
        }
    )
}

private fun checkSpDc(context: android.content.Context, store: SpotifyTokenStore, onFound: () -> Unit) {
    val cookieManager = CookieManager.getInstance()
    val cookiesStr = cookieManager.getCookie("https://open.spotify.com") ?: cookieManager.getCookie(".spotify.com") ?: return
    val cookies = cookiesStr.split(";")
    for (cookie in cookies) {
        val parts = cookie.trim().split("=")
        if (parts.size == 2 && parts[0].trim() == "sp_dc") {
            val spDcValue = parts[1].trim()
            if (spDcValue.isNotBlank()) {
                store.putSpDc(spDcValue)
                onFound()
                break
            }
        }
    }
}
