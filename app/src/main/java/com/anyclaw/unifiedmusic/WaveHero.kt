package com.anyclaw.unifiedmusic

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun WaveHero(setting: String?, onPlay: () -> Unit, onSetting: (String?) -> Unit) {
    val shift by rememberInfiniteTransition(label = "wave").animateFloat(
        0f, 1f, infiniteRepeatable(tween(6000), RepeatMode.Reverse), label = "shift")
    val options = listOf(
        null to "Всё", "settingDiversity:favorite" to "Любимое",
        "settingDiversity:discover" to "Незнакомое", "settingDiversity:popular" to "Популярное",
        "settingMoodEnergy:active" to "Бодрое", "settingMoodEnergy:calm" to "Спокойное",
        "settingMoodEnergy:sad" to "Грустное")
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
            .background(Brush.radialGradient(
                listOf(Color(0xFFFF6FB5), Color(0xFF7B3FE4), Color(0xFF1B1430)),
                center = Offset(150f + 700f * shift, 80f + 200f * (1f - shift)),
                radius = 650f + 250f * shift))
            .padding(vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Button(onClick = onPlay, colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent, contentColor = Color.White)) {
            Text("▶  Моя волна", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, title) ->
                FilterChip(selected = setting == value, onClick = { onSetting(value) },
                    label = { Text(title, color = Color.White) })
            }
        }
    }
}
