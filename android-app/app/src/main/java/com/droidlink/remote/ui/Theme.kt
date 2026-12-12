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
    val Bg = Color(0xFF07060F)
    val Card = Color(0xFF131126)
    val CardElevated = Color(0xFF1D1938)
    val Line = Color(0xFF312859)
    val Muted = Color(0xFF98A2C0)
    val Text = Color(0xFFF5F7FF)
    val Primary = Color(0xFF8B5CF6)
    val Indigo = Color(0xFF6366F1)
    val Accent = Color(0xFF2DD4BF)
    val Turq = Color(0xFF06B6D4)
    val Green = Color(0xFF2DD4BF)
    val Red = Color(0xFFF43F5E)
    val Amber = Color(0xFFC084FC)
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
            titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Pal.Text),
            bodyMedium = TextStyle(fontSize = 13.sp, color = Pal.Text),
            labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Pal.Muted)
        ),
        content = content
    )
}
