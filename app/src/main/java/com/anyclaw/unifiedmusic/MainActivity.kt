package com.anyclaw.unifiedmusic

import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anyclaw.unifiedmusic.data.auth.YandexDeviceAuth
import com.anyclaw.unifiedmusic.data.auth.YandexTokenStore

private const val YANDEX_CLIENT_ID =
    "90816e153f034c5aadf6b885050be22e"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            UnifiedMusicApp()
        }
    }
}

@Composable
private fun UnifiedMusicApp() {
    var showAccount by remember {
        mutableStateOf(false)
    }

    val context = LocalContext.current

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF14151B)
    ) {
        if (showAccount) {
            YandexAccountScreen {
                showAccount = false
            }
        } else {
            HomeScreen(
                onAccounts = {
                    showAccount = true
                },
                onYandexMusic = {
                    context.startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://music.yandex.kz/")
                        )
                    )
                }
            )
        }
    }
}

@Composable
private fun HomeScreen(
    onAccounts: () -> Unit,
    onYandexMusic: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Top
    ) {
        Spacer(Modifier.height(28.dp))

        Text(
            text = "Unified Music",
            color = Color(0xFFEAE7EE),
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(Modifier.height(6.dp))

        Text(
            text = "Вся музыка в одном приложении",
            color = Color(0xFF9896A3),
            fontSize = 16.sp
        )

        Spacer(Modifier.height(32.dp))

        Text(
            text = "Слушать музыку",
            color = Color(0xFFEAE7EE),
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(Modifier.height(16.dp))

        ServiceCard(
            title = "Яндекс Музыка",
            subtitle = "Моя волна, плейлисты и рекомендации",
            buttonText = "Слушать",
            onClick = onYandexMusic,
            enabled = true
        )

        Spacer(Modifier.height(12.dp))

        ServiceCard(
            title = "Spotify",
            subtitle = "Подключим следующим этапом",
            buttonText = "Скоро",
            onClick = {},
            enabled = false
        )

        Spacer(Modifier.height(12.dp))

        ServiceCard(
            title = "YouTube Music",
            subtitle = "Подключим следующим этапом",
            buttonText = "Скоро",
            onClick = {},
            enabled = false
        )

        Spacer(Modifier.height(28.dp))

        OutlinedButton(
            onClick = onAccounts,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Аккаунты")
        }
    }
}

@Composable
private fun ServiceCard(
    title: String,
    subtitle: String,
    buttonText: String,
    onClick: () -> Unit,
    enabled: Boolean
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(0xFF20212A),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier.padding(18.dp)
        ) {
            Text(
                text = title,
                color = Color(0xFFEAE7EE),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(5.dp))

            Text(
                text = subtitle,
                color = Color(0xFF9896A3),
                fontSize = 14.sp
            )

            Spacer(Modifier.height(14.dp))

            Button(
                onClick = onClick,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(buttonText)
            }
        }
    }
}

@Composable
private fun YandexAccountScreen(
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val tokenStore = remember {
        YandexTokenStore(context)
    }
    val deviceAuth = remember {
        YandexDeviceAuth(YANDEX_CLIENT_ID)
    }

    var userCode by remember {
        mutableStateOf<String?>(null)
    }

    var verificationUrl by remember {
        mutableStateOf("https://oauth.yandex.ru/device")
    }

    var status by remember {
        mutableStateOf(
            if (tokenStore.read() == null) {
                "Вход ещё не выполнен"
            } else {
                "Яндекс подключён на этом телефоне"
            }
        )
    }

    var loading by remember {
        mutableStateOf(false)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Top
    ) {
        Row(
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = onBack
            ) {
                Text("Назад")
            }

            Spacer(Modifier.weight(1f))

            OutlinedButton(
                onClick = {
                    tokenStore.clear()
                    userCode = null
                    status = "Яндекс отключён"
                }
            ) {
                Text("Выйти")
            }
        }

        Spacer(Modifier.height(24.dp))

        Text(
            text = "Вход в Яндекс Музыку",
            color = Color(0xFFEAE7EE),
            fontSize = 28.sp
        )

        Spacer(Modifier.height(12.dp))

        Text(
            text = "Нажми кнопку. Приложение покажет код и откроет страницу Яндекса.",
            color = Color(0xFF9896A3),
            fontSize = 16.sp
        )

        Spacer(Modifier.height(20.dp))

        Button(
            enabled = !loading,
            onClick = {
                loading = true
                userCode = null
                status = "Получаем код…"

                deviceAuth.start(
                    onCode = { code, url ->
                        userCode = code
                        verificationUrl = url

                        val clipboard =
                            context.getSystemService(
                                Context.CLIPBOARD_SERVICE
                            ) as ClipboardManager

                        clipboard.setPrimaryClip(
                            android.content.ClipData.newPlainText(
                                "Yandex code",
                                code
                            )
                        )

                        context.startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse(url)
                            )
                        )
                    },
                    onStatus = { message ->
                        status = message
                    },
                    onSuccess = { token ->
                        tokenStore.save(token)
                        loading = false
                        status = "Яндекс подключён на этом телефоне"
                    },
                    onError = { message ->
                        loading = false
                        status = message
                    }
                )
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Войти через Яндекс ID")
        }

        userCode?.let { code ->
            Spacer(Modifier.height(20.dp))

            Text(
                text = "Код скопирован в буфер обмена:",
                color = Color(0xFF9AC5C5),
                fontSize = 15.sp
            )

            Text(
                text = code,
                color = Color(0xFFEAE7EE),
                fontSize = 32.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(8.dp))

            OutlinedButton(
                onClick = {
                    context.startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse(verificationUrl)
                        )
                    )
                }
            ) {
                Text("Открыть страницу Яндекса ещё раз")
            }
        }

        Spacer(Modifier.height(20.dp))

        Text(
            text = status,
            color = Color(0xFF9AC5C5),
            fontSize = 15.sp
        )
    }
}
