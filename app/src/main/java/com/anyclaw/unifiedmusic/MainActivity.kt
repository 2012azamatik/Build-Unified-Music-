package com.anyclaw.unifiedmusic

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
    Surface(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF14151B)),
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
                text = "Единый музыкальный клиент",
                color = Color(0xFF9896A3),
                fontSize = 16.sp,
                modifier = Modifier.padding(top = 8.dp),
            )

            Button(
                onClick = {},
                modifier = Modifier.padding(top = 24.dp),
            ) {
                Text("Моя волна")
            }
        }
    }
