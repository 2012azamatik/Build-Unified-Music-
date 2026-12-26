package com.anyclaw.unifiedmusic

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.anyclaw.unifiedmusic.data.spotify.SpotifyApi
import com.anyclaw.unifiedmusic.data.spotify.SpotifyTokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun SpotifyLoginDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SpotifyTokenStore(context) }
    var clientId by remember { mutableStateOf(store.get("client_id") ?: "8a491a21b24c49e1bf682928717fa1b8") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Вход в Spotify") },
        text = { OutlinedTextField(clientId, { clientId = it }, label = { Text("Client ID") }) },
        confirmButton = {
            Button(onClick = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, SpotifyApi(store).buildAuthUrl(clientId)))
                }.onFailure { Toast.makeText(context, "Не найден браузер", Toast.LENGTH_LONG).show() }
                onDismiss()
            }) { Text("Войти") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

class SpotifyAuthActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data ?: return finish()
        CoroutineScope(Dispatchers.Main).launch {
            val result = runCatching { SpotifyApi(SpotifyTokenStore(applicationContext)).finishLogin(uri) }
            val message = if (result.isSuccess) "Spotify подключён!" else result.exceptionOrNull()?.message
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
            startActivity(Intent(this@SpotifyAuthActivity, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            finish()
        }
    }
}
