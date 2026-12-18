package com.anyclaw.unifiedmusic

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            UnifiedMusicScreen()
        }
    }
}

@Composable
fun UnifiedMusicScreen() {
    var waveMessage by remember {
        mutableStateOf("Нажми кнопку, чтобы запустить рекомендации")
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color(0xFF14151B),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = "Unified Music",
                color = Color(0xFFEAE7EE),
                fontSize = 30.sp,
            )

            Text(
                text = waveMessage,
                color = Color(0xFF9896A3),
                fontSize = 16.sp,
                modifier = Modifier.padding(top = 8.dp),
            )

            Button(
                onClick = {
                    waveMessage = "Моя волна запускается…"
                },
                modifier = Modifier.padding(top = 24.dp),
            ) {
                Text("Моя волна")
            }
        }
    }
}
