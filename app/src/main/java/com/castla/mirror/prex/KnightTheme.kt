package com.castla.mirror.prex

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Knight Industries palette: black console, scanner red, amber for KARR accents. */
object Knight {
    val Black = Color(0xFF050505)
    val Panel = Color(0xFF121212)
    val Red = Color(0xFFFF1A1A)
    val RedDim = Color(0xFF5A0A0A)
    val Amber = Color(0xFFFFB000)
    val Text = Color(0xFFEDEDED)
    val TextDim = Color(0xFF8A8A8A)

    const val RED_ARGB = 0xFFFF1A1A.toInt()
    const val BLACK_ARGB = 0xFF050505.toInt()
    const val TEXT_DIM_ARGB = 0xFF8A8A8A.toInt()
}

@Composable
fun KnightTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Knight.Red,
            onPrimary = Color.Black,
            secondary = Knight.Amber,
            background = Knight.Black,
            surface = Knight.Panel,
            onSurface = Knight.Text,
            onBackground = Knight.Text,
            error = Knight.Amber,
        ),
        content = content,
    )
}
