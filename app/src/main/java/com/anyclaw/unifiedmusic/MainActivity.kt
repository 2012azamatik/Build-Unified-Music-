package com.anyclaw.unifiedmusic

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anyclaw.unifiedmusic.data.auth.YandexTokenStore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { UnifiedMusicApp() }
    }
}

@Composable
private fun UnifiedMusicApp() {
    var showAccount by remember { mutableStateOf(false) }
    Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF14151B)) {
        if (showAccount) YandexAccountScreen { showAccount = false }
        else HomeScreen { showAccount = true }
    }
}

@Composable
private fun HomeScreen(onAccounts: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Unified Music", color = Color(0xFFEAE7EE), fontSize = 30.sp)
        Spacer(Modifier.height(8.dp))
        Text("Единый музыкальный клиент", color = Color(0xFF9896A3), fontSize = 16.sp)
        Spacer(Modifier.height(28.dp))
        Button(onClick = onAccounts, modifier = Modifier.fillMaxWidth()) {
            Text("Аккаунты")
        }
    }
}

@Composable
private fun YandexAccountScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { YandexTokenStore(context) }
    var input by remember { mutableStateOf("") }
    var status by remember {
        mutableStateOf(if (store.read() == null) "Токен ещё не сохранён" else "Токен сохранён на этом телефоне")
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Top,
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onBack) { Text("Назад") }
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = {
                store.clear()
                input = ""
                status = "Токен удалён с этого телефона"
            }) { Text("Выйти") }
        }

        Spacer(Modifier.height(24.dp))
        Text("Аккаунт Яндекса", color = Color(0xFFEAE7EE), fontSize = 28.sp)
        Spacer(Modifier.height(8.dp))
        Text(
            "После входа в Яндекс скопируй всю ссылку из адресной строки и вставь её ниже.",
            color = Color(0xFF9896A3),
            fontSize = 15.sp,
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                val oauthUrl = Uri.parse("https://oauth.yandex.ru/authorize")
                    .buildUpon()
                    .appendQueryParameter("response_type", "token")
                    .appendQueryParameter("client_id", YANDEX_CLIENT_ID)
                    .appendQueryParameter("redirect_uri", "https://oauth.yandex.ru/verification_code")
                    .build()
                context.startActivity(Intent(Intent.ACTION_VIEW, oauthUrl))
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Получить токен в браузере") }

        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("URL после входа в Яндекс") },
            visualTransformation = PasswordVisualTransformation(),
            minLines = 3,
        )
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = {
                val token = extractToken(input)
                if (token == null) {
                    status = "В этой ссылке нет access_token. Скопируй URL после входа в Яндекс."
                } else {
                    store.save(token)
                    input = ""
                    status = "Токен сохранён только на этом телефоне"
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Сохранить токен") }
        Spacer(Modifier.height(16.dp))
        Text(status, color = Color(0xFF9AC5C5), fontSize = 15.sp)
    }
}

private const val YANDEX_CLIENT_ID = "90816e153f034c5aadf6b885050be22e"

private fun extractToken(value: String): String? {
    val text = value.trim()
    if (text.isEmpty() || !text.contains("http", ignoreCase = true)) return null
    val uri = runCatching { Uri.parse(text) }.getOrNull()
    val fromQuery = uri?.getQueryParameter("access_token")
    val fromFragment = uri?.fragment
        ?.let { Uri.parse("https://local/?$it").getQueryParameter("access_token") }
    return (fromQuery ?: fromFragment)?.takeIf { it.isNotBlank() }
}
