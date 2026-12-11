package com.btr.next.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Green = Color(0xFF5D923B)   // 呼应 MC 草方块
private val DarkGreen = Color(0xFF2E5220)
private val Surface = Color(0xFF101210)

private val DarkScheme = darkColorScheme(
    primary = Green, secondary = DarkGreen, background = Surface, surface = Surface,
)
private val LightScheme = lightColorScheme(primary = DarkGreen, secondary = Green)

@Composable
fun BtrTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) =
    MaterialTheme(
        colorScheme = if (dark) DarkScheme else LightScheme,
        content = content,
    )
