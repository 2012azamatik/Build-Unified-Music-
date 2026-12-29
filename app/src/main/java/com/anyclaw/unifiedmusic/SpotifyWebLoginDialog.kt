package com.anyclaw.unifiedmusic

import android.net.Uri
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.anyclaw.unifiedmusic.data.spotify.SpotifyApi
import com.anyclaw.unifiedmusic.data.spotify.SpotifyTokenStore
import kotlinx.coroutines.launch

private const val TAG = "SpotifyLogin"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotifyLoginDialog(onDismiss: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember { SpotifyTokenStore(context) }
    val scope = rememberCoroutineScope()
    var loggedIn by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier.fillMaxSize()
            ) {
                TopAppBar(
                    title = { Text("Вход в Spotify") },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Закрыть")
                        }
                    }
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                                webViewClient = object : WebViewClient() {
                                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                        super.onPageStarted(view, url, favicon)
                                        isLoading = true
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        isLoading = false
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

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        super.onReceivedError(view, request, error)
                                        if (request?.isForMainFrame == true) {
                                            isLoading = false
                                        }
                                        Log.e(TAG, "onReceivedError: ${error?.errorCode} ${error?.description} for url: ${request?.url?.path ?: "unknown"}")
                                    }

                                    override fun onReceivedHttpError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        errorResponse: WebResourceResponse?
                                    ) {
                                        super.onReceivedHttpError(view, request, errorResponse)
                                        Log.e(TAG, "onReceivedHttpError: status=${errorResponse?.statusCode} for url: ${request?.url?.path ?: "unknown"}")
                                    }
                                }

                                webChromeClient = object : android.webkit.WebChromeClient() {
                                    override fun onConsoleMessage(consoleMessage: android.webkit.ConsoleMessage?): Boolean {
                                        consoleMessage?.let {
                                            Log.d(TAG, "Console: ${it.message()} -- Line: ${it.lineNumber()} -- Source: ${it.sourceId()}")
                                        }
                                        return super.onConsoleMessage(consoleMessage)
                                    }
                                }

                                loadUrl("https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F")
                            }
                        }
                    )

                    if (isLoading) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.7f)),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                }
            }
        }
    }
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
