package com.droidlink.remote.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object Pal {
    val Bg = Color(0xFF0B0E14)
    val Card = Color(0xFF131822)
    val CardElevated = Color(0xFF1B2230)
    val Line = Color(0xFF263042)
    val Muted = Color(0xFF94A3B8)
    val Text = Color(0xFFF1F5F9)
    val Primary = Color(0xFF6C63FF)
    val Indigo = Color(0xFF5B54E8)
    val Accent = Color(0xFF2DD4BF)
    val Turq = Color(0xFF14B8A6)
    val Green = Color(0xFF22C55E)
    val Red = Color(0xFFEF4444)
    val Amber = Color(0xFFF59E0B)
}

@Composable
fun DroidTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Pal.Primary,
            onPrimary = Color.White,
            secondary = Pal.Accent,
            background = Pal.Bg,
            surface = Pal.Card,
            surfaceVariant = Pal.CardElevated,
            onBackground = Pal.Text,
            onSurface = Pal.Text,
            outline = Pal.Line
        ),
        typography = Typography(
            titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text),
            bodyMedium = TextStyle(fontSize = 14.sp, color = Pal.Text),
            labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Pal.Muted)
        ),
        content = content
    )
}
