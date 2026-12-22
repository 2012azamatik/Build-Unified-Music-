package com.anyclaw.unifiedmusic

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.anyclaw.unifiedmusic.data.auth.YandexDeviceAuth

private const val YANDEX_CLIENT_ID = "90816e153f034c5aadf6b885050be22e"

@Composable
fun YandexAuthDialog(
    onDismiss: () -> Unit,
    onSuccess: (String) -> Unit
) {
    val context = LocalContext.current
    var userCode by remember { mutableStateOf("") }
    var verifyUrl by remember { mutableStateOf("https://oauth.yandex.com/device") }
    var statusText by remember { mutableStateOf("Получение кода...") }
    var errorText by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(true) }

    val auth = remember { YandexDeviceAuth(YANDEX_CLIENT_ID) }

    DisposableEffect(Unit) {
        auth.start(
            onCode = { code, url ->
                userCode = code
                if (url.isNotBlank()) verifyUrl = url
                statusText = "Введи этот код на открывшейся странице Яндекса"
                isLoading = false
            },
            onStatus = { msg ->
                statusText = msg
            },
            onSuccess = { token ->
                isLoading = false
                Toast.makeText(context, "Яндекс ID подключён!", Toast.LENGTH_SHORT).show()
                onSuccess(token)
            },
            onError = { err ->
                isLoading = false
                errorText = err
            }
        )

        onDispose {
            auth.cancel()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF211D2D),
        title = {
            Text(
                text = "Вход в Яндекс ID",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (userCode.isNotBlank()) {
                    Text(
                        text = "Код подтверждения:",
                        color = Color(0xFFB6AFC8),
                        fontSize = 14.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = Color(0xFF322445),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = userCode,
                            color = Color(0xFFFFD600),
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 3.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    Spacer(Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Yandex Code", userCode))
                                Toast.makeText(context, "Код скопирован", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Копировать", fontSize = 12.sp)
                        }

                        Button(
                            onClick = {
                                runCatching {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(verifyUrl))
                                    context.startActivity(intent)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFFFD600),
                                contentColor = Color.Black
                            )
                        ) {
                            Icon(Icons.Default.OpenInBrowser, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Открыть", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }

                if (isLoading) {
                    CircularProgressIndicator(
                        color = Color(0xFFC29AFF),
                        modifier = Modifier.size(36.dp)
                    )
                    Spacer(Modifier.height(10.dp))
                }

                Text(
                    text = statusText,
                    color = Color(0xFFB6AFC8),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )

                errorText?.let { err ->
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = err,
                        color = Color(0xFFFF85AD),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Закрыть", color = Color(0xFFC29AFF))
            }
        }
    )
}
