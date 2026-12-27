package com.castla.mirror.prex

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import kotlin.math.abs

/** KITT's front scanner: a red light sweeping across a row of LEDs. */
@Composable
fun ScannerBar(modifier: Modifier = Modifier, color: Color = Knight.Red, leds: Int = 12) {
    val sweep by rememberInfiniteTransition(label = "scanner").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Reverse),
        label = "sweep",
    )
    Canvas(modifier) {
        val gap = size.width * 0.012f
        val w = (size.width - gap * (leds - 1)) / leds
        val head = sweep * (leds - 1)
        for (i in 0 until leds) {
            val intensity = (1f - abs(i - head) / 3f).coerceIn(0.08f, 1f)
            drawRoundRect(
                color = color.copy(alpha = intensity),
                topLeft = Offset(i * (w + gap), 0f),
                size = Size(w, size.height),
                cornerRadius = CornerRadius(2f, 2f),
            )
        }
    }
}
