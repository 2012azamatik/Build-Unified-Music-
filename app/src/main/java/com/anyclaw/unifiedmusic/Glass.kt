package com.anyclaw.unifiedmusic

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.dp

object Glass {
    var on by mutableStateOf(false)
        private set
    fun load(context: Context) {
        on = context.getSharedPreferences("glass", Context.MODE_PRIVATE).getBoolean("on", false)
    }
    fun set(context: Context, value: Boolean) {
        context.getSharedPreferences("glass", Context.MODE_PRIVATE).edit().putBoolean("on", value).apply()
        on = value
    }
}

fun Modifier.muzonBackground(): Modifier = if (!Glass.on) {
    background(Brush.verticalGradient(listOf(Color(0xFF241A33), Color(0xFF0C0B10), Color(0xFF0C0B10))))
} else {
    background(Color(0xFF0C0B14)).drawBehind {
        fun blob(scope: DrawScope, color: Color, x: Float, y: Float, r: Float) {
            val c = Offset(scope.size.width * x, scope.size.height * y)
            scope.drawCircle(
                brush = Brush.radialGradient(listOf(color, Color.Transparent), c, scope.size.width * r),
                radius = scope.size.width * r,
                center = c
            )
        }
        blob(this, Color(0xCC8B5CF6), 0.1f, 0.1f, 0.9f)
        blob(this, Color(0x99EC4899), 1f, 0.45f, 0.8f)
        blob(this, Color(0x9914B8A6), 0.1f, 0.85f, 0.9f)
    }
}

fun Modifier.glassEdge(shape: Shape): Modifier = if (!Glass.on) this else
    border(1.dp, Brush.linearGradient(listOf(Color(0x88FFFFFF), Color(0x11FFFFFF), Color(0x44FFFFFF))), shape)

fun Modifier.liquidPanel(
    shape: Shape = RoundedCornerShape(28.dp),
    clickable: (() -> Unit)? = null
): Modifier {
    val base = background(Color(0x18FFFFFF), shape)
        .border(1.dp, Color(0x33FFFFFF), shape)
        .shadow(6.dp, shape)
    return if (clickable != null) base.clickable(onClick = clickable) else base
}
