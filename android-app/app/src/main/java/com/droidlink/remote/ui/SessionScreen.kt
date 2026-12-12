package com.droidlink.remote.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.hypot

@Composable
fun SessionScreen(ui: UiState, act: Actions) {
    if (ui.role != "controller") {
        EmptyHint("Canlı oturum yalnızca Kontrol Eden modunda kullanılır.")
        return
    }
    val bmp = ui.frame
    val frameRatio = if (bmp != null && bmp.height > 0) {
        (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.42f, 2.2f)
    } else {
        9f / 16f
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        HudRow(ui)
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            LiveMirror(
                ui, act,
                Modifier
                    .then(
                        if (frameRatio >= 1f) Modifier.fillMaxWidth().aspectRatio(frameRatio)
                        else Modifier.fillMaxHeight().aspectRatio(frameRatio)
                    )
                    .clip(RoundedCornerShape(18.dp))
                    .border(0.75.dp, Pal.Line, RoundedCornerShape(18.dp))
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 6.dp)) {
            listOf("LOW" to "Tasarruf", "MEDIUM" to "Dengeli", "HIGH" to "Akıcı").forEach { (code, label) ->
                AppButton(
                    text = label,
                    onClick = { act.setQuality(code) },
                    modifier = Modifier.weight(1f),
                    primary = ui.quality == code
                )
            }
            if (ui.streamMode != "LIVE") {
                AppButton(
                    text = "Tam FPS",
                    onClick = { act.send("SCREEN_SHARE_START_REQ") },
                    modifier = Modifier.weight(0.95f),
                    primary = false,
                    icon = Icons.Rounded.Cast
                )
            }
            AppButton(
                text = "",
                onClick = { ui.fullscreen = true },
                modifier = Modifier.weight(0.55f),
                primary = false,
                icon = Icons.Rounded.Fullscreen
            )
        }
        if (ui.keyboardOpen) KeyboardBar(act)
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
                .background(Pal.Card, RoundedCornerShape(16.dp))
                .border(0.75.dp, Pal.Line, RoundedCornerShape(16.dp))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton({ act.send("SYSTEM_ACTION") { put("action", "BACK") } }, Modifier.weight(1f)) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "Geri", tint = Pal.Text)
            }
            IconButton({ act.send("SYSTEM_ACTION") { put("action", "HOME") } }, Modifier.weight(1f)) {
                Icon(Icons.Rounded.Home, contentDescription = "Ana Ekran", tint = Pal.Text)
            }
            IconButton({ act.send("SYSTEM_ACTION") { put("action", "RECENTS") } }, Modifier.weight(1f)) {
                Icon(Icons.Rounded.Apps, contentDescription = "Son Uygulamalar", tint = Pal.Text)
            }
            IconButton({ ui.keyboardOpen = !ui.keyboardOpen }, Modifier.weight(1f)) {
                Icon(Icons.Rounded.Keyboard, contentDescription = "Klavye", tint = if (ui.keyboardOpen) Pal.Accent else Pal.Text)
            }
            IconButton({ act.send("SYSTEM_ACTION") { put("action", "POWER_MENU") } }, Modifier.weight(1f)) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = "Güç Menüsü", tint = Pal.Accent)
            }
            IconButton({ act.send("SYSTEM_ACTION") { put("action", "LOCK") } }, Modifier.weight(1f)) {
                Icon(Icons.Rounded.PowerSettingsNew, contentDescription = "Kilitle", tint = Pal.Red)
            }
        }
    }
}

@Composable
private fun HudRow(ui: UiState) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        HudPills(ui)
    }
}

@Composable
private fun HudPills(ui: UiState) {
    val ms = ui.latencyMs
    if (ms != null) {
        val c = if (ms < 80) Pal.Green else if (ms < 200) Pal.Amber else Pal.Red
        Pill("$ms ms", c, showDot = true)
    } else {
        Pill("— ms", Pal.Muted)
    }
    Pill("${ui.fps} FPS", if (ui.fps >= 4) Pal.Green else Pal.Amber)
    if (ui.callProtected) Pill("Arama Koruması", Pal.Amber)
    if (ui.streamMode == "FALLBACK") Pill("Yedek Mod", Pal.Amber) else if (ui.streamMode == "LIVE") Pill("Tam FPS", Pal.Green)
    val b = ui.battery
    if (b != null) {
        Pill(
            text = "%$b",
            color = Pal.Green,
            icon = if (ui.charging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryStd
        )
    }
    Pill("Şifreli", Pal.Accent, icon = Icons.Rounded.Lock)
}

@Composable
fun LiveMirror(ui: UiState, act: Actions, modifier: Modifier) {
    Box(
        modifier = modifier
            .background(Color.Black)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startPos = down.position
                    var lastPos = startPos
                    var moved = false
                    val slop = viewConfiguration.touchSlop
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        lastPos = change.position
                        if (!moved && hypot(lastPos.x - startPos.x, lastPos.y - startPos.y) > slop) {
                            moved = true
                        }
                        if (moved) change.consume()
                        if (!change.pressed) break
                    }
                    val w = size.width.coerceAtLeast(1)
                    val h = size.height.coerceAtLeast(1)
                    if (!moved) {
                        act.send("TOUCH_TAP") {
                            put("xRatio", (startPos.x / w).coerceIn(0f, 1f).toDouble())
                            put("yRatio", (startPos.y / h).coerceIn(0f, 1f).toDouble())
                        }
                    } else {
                        act.send("TOUCH_SWIPE") {
                            put("x1", (startPos.x / w).coerceIn(0f, 1f).toDouble())
                            put("y1", (startPos.y / h).coerceIn(0f, 1f).toDouble())
                            put("x2", (lastPos.x / w).coerceIn(0f, 1f).toDouble())
                            put("y2", (lastPos.y / h).coerceIn(0f, 1f).toDouble())
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val bmp = ui.frame
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Canlı hedef ekranı",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                "Hedef cihazda ekran yakalamayı başlatın",
                fontSize = 12.sp,
                color = Pal.Muted,
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}

@Composable
private fun KeyboardBar(act: Actions) {
    var text by remember { mutableStateOf("") }
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(bottom = 6.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text("Hedefe yaz…") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f)
            )
            AppButton("Gönder", {
                val t = text
                if (t.isNotEmpty()) {
                    act.send("TYPE_TEXT") { put("text", t) }
                    text = ""
                }
            }, icon = Icons.Rounded.Send)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AppButton("Sil", { act.send("TYPE_KEY") { put("key", "DEL") } }, Modifier.weight(1f), primary = false)
            AppButton("Enter", { act.send("TYPE_KEY") { put("key", "ENTER") } }, Modifier.weight(1f), primary = false)
        }
    }
}

@Composable
fun FullscreenLive(ui: UiState, act: Actions) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        LiveMirror(ui, act, Modifier.fillMaxSize())
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(12.dp)
                .background(Color(0xB8090B10), RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            HudPills(ui)
        }
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(12.dp)
                .fillMaxWidth()
                .background(Color(0xCC121620), RoundedCornerShape(18.dp))
                .padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("BACK" to "Geri", "HOME" to "Ana", "RECENTS" to "Son", "LOCK" to "Kilit").forEach { (a, label) ->
                AppButton(
                    text = label,
                    onClick = { act.send("SYSTEM_ACTION") { put("action", a) } },
                    modifier = Modifier.weight(1f),
                    primary = false
                )
            }
            IconButton(onClick = { ui.fullscreen = false }) {
                Icon(Icons.Rounded.FullscreenExit, contentDescription = "Küçült", tint = Pal.Red)
            }
        }
    }
}
