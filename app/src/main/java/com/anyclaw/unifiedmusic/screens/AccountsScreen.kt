package com.anyclaw.unifiedmusic.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anyclaw.unifiedmusic.data.auth.YandexTokenStore

@Composable
fun AccountsScreen(onCompleted: () -> Unit) {
    val context = LocalContext.current
    val tokenStore = remember { YandexTokenStore(context) }

    var userCode by remember { mutableStateOf<String?>(null) }
    var verificationUrl by remember { mutableStateOf("https://oauth.yandex.ru/device") }

    var status by remember {
        mutableStateOf(
            if (tokenStore.read() == null) {
                "Не подключен"
            } else {
                "Яндекс Музыка активна"
            }
        )
    }

    var loading by remember { mutableStateOf(false) }

    fun openVerificationUrl() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(verificationUrl))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    fun refreshStatus() {
        loading = true

        val connected = tokenStore.read() != null
        status = if (connected) {
            "Яндекс Музыка активна"
        } else {
            "Не подключен"
        }

        loading = false

        if (connected) {
            onCompleted()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "Подключение Яндекс Музыки",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )

        Text(
            text = status,
            color = Color.Gray
        )

        userCode?.let { code ->
            Text(
                text = "Код: $code",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Button(
            onClick = {
                openVerificationUrl()
            }
        ) {
            Text("Открыть страницу авторизации")
        }

        Button(
            onClick = {
                refreshStatus()
            },
            enabled = !loading
        ) {
            Text(
                if (loading) {
                    "Проверяем..."
                } else {
                    "Проверить подключение"
                }
            )
        }

        OutlinedButton(
            onClick = {
                onCompleted()
            }
        ) {
            Text("Продолжить")
        }
    }
}
