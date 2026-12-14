package com.droidlink.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object Pal {
    val Bg = Color(0xFF070B14)
    val Glass = Color(0x99111827)
    val GlassStrong = Color(0xBF0F172A)
    val Card = Color(0x99111827)
    val CardElevated = Color(0x881E293B)
    val Line = Color(0x2EFFFFFF)
    val LineSoft = Color(0x18FFFFFF)
    val Muted = Color(0xFF94A3B8)
    val Text = Color(0xFFF8FAFC)
    val Primary = Color(0xFF38BDF8)
    val Indigo = Color(0xFF6366F1)
    val Accent = Color(0xFF2DD4BF)
    val Turq = Color(0xFF14B8A6)
    val Green = Color(0xFF22C55E)
    val Red = Color(0xFFF43F5E)
    val Amber = Color(0xFFF59E0B)
}

val AccentPresets = listOf(
    Color(0xFF38BDF8), // Buz Mavisi
    Color(0xFF8B5CF6), // Elektrik Moru
    Color(0xFF2DD4BF), // Turkuaz
    Color(0xFFF59E0B)  // Kehribar
)

val WallpaperPalettes = listOf(
    listOf(Color(0xFF09152B), Color(0xFF0E294B), Color(0xFF070B14)), // Okyanus Ufku
    listOf(Color(0xFF092226), Color(0xFF134E4A), Color(0xFF060C12)), // Kuzey Isiklari
    listOf(Color(0xFF1B1035), Color(0xFF311B5E), Color(0xFF090714)), // Gece Vadisi
    listOf(Color(0xFF2B1422), Color(0xFF4A1D2D), Color(0xFF0A0912))  // Gun Batimi
)

fun accentColor(id: Int): Color = AccentPresets.getOrElse(id) { AccentPresets[0] }

@Composable
fun WallpaperBackdrop(
    wallpaperId: Int,
    accent: Color,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val colors = WallpaperPalettes.getOrElse(wallpaperId) { WallpaperPalettes[0] }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(colors))
            .background(
                Brush.radialGradient(
                    colors = listOf(accent.copy(alpha = 0.22f), Color.Transparent),
                    center = Offset(240f, 180f),
                    radius = 900f
                )
            )
            .background(
                Brush.radialGradient(
                    colors = listOf(colors[1].copy(alpha = 0.45f), Color.Transparent),
                    center = Offset(820f, 1450f),
                    radius = 1000f
                )
            ),
        content = content
    )
}

@Composable
fun DroidTheme(accent: Color = Pal.Primary, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            secondary = Pal.Accent,
            background = Pal.Bg,
            surface = Pal.Glass,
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
