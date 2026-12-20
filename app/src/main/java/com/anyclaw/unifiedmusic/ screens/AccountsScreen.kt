package com.anyclaw.unifiedmusic.screens

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anyclaw.unifiedmusic.data.auth.YandexDeviceAuth
import com.anyclaw.unifiedmusic.data.auth.YandexTokenStore

private const val YANDEX_CLIENT_ID = "90816e153f034c5aadf6b885050be22e"

@Composable
fun AccountsScreen(onCompleted: () -> Unit) {
    val context = LocalContext.current
    val tokenStore = remember { YandexTokenStore(context) }
    val deviceAuth = remember { YandexDeviceAuth(YANDEX_CLIENT_ID) }
    var userCode by remember { mutableStateOf<String?>(null) }
    var verificationUrl by remember { mutableStateOf("https://oauth.yandex.ru/device") }
    var status by remember {
        mutableStateOf(if (tokenStore.read() == null) "Не подключен" else "Яндекс Музыка активна")
    }
    var loading by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arr
