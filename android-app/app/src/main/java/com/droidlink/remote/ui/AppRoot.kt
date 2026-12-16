package com.droidlink.remote.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidlink.remote.BuildConfig

@Composable
fun AppRoot(ui: UiState, act: Actions) {
    val accent = accentColor(ui.accentId)
    if (ui.appLocked && (ui.appLockPin != null || ui.biometricEnabled)) {
        WallpaperBackdrop(ui.wallpaperId, accent) {
            AppLockGate(ui, act)
        }
        return
    }
    var tab by remember { mutableStateOf(0) }
    var autoOpenedSession by remember { mutableStateOf(false) }

    LaunchedEffect(ui.roomActive) {
        if (!ui.roomActive) autoOpenedSession = false
    }

    LaunchedEffect(ui.peerConnected) {
        if (ui.peerConnected && ui.role == "controller" && tab == 0 && !autoOpenedSession) {
            autoOpenedSession = true
            tab = 1
        }
    }

    LaunchedEffect(ui.openSessionNonce) {
        if (ui.openSessionNonce > 0 && ui.role == "controller") {
            tab = 1
        }
    }

    if (ui.pendingPeerApproval && ui.role == "target") {
        AlertDialog(
            onDismissRequest = { act.approvePendingPeer(false) },
            containerColor = Color(0xFF0F172A),
            titleContentColor = Pal.Text,
            textContentColor = Pal.Muted,
            title = { Text("Bağlantı Onayı İsteği", fontWeight = FontWeight.Bold) },
            text = { Text("Bir kontrolcü cihaz bu telefona bağlanmak istiyor. Ekran ve kontrol erişimine izin verilsin mi?") },
            confirmButton = {
                AppButton("Onayla", { act.approvePendingPeer(true) }, container = Pal.Green.copy(alpha = 0.9f))
            },
            dismissButton = {
                AppButton("Reddet", { act.approvePendingPeer(false) }, primary = false)
            }
        )
    }

    if (ui.fullscreen && ui.role == "controller" && tab == 1) {
        FullscreenLive(ui, act)
    } else {
        WallpaperBackdrop(ui.wallpaperId, accent) {
            Column(modifier = Modifier.fillMaxSize()) {
                HeaderPillBar(ui, act, accent) { tab = 4 }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (tab) {
                        0 -> ConnectScreen(ui, act)
                        1 -> SessionScreen(ui, act)
                        2 -> ToolsScreen(ui, act)
                        3 -> FilesScreen(ui, act)
                        else -> SettingsScreen(ui, act)
                    }
                }
                FloatingGlassDock(tab, accent) { tab = it }
            }
        }
    }
}

@Composable
private fun HeaderPillBar(ui: UiState, act: Actions, accent: Color, onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(BuildConfig.APP_TITLE, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Pal.Text)
                Text(
                    "v${ui.appVersion}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = Pal.Muted
                )
            }
            Text(
                ui.status,
                fontSize = 12.sp,
                color = Pal.Text.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .background(Pal.GlassStrong, RoundedCornerShape(99.dp))
                .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(99.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp)
        ) {
            val headerBadgeText = when {
                ui.peerConnected && !ui.activeServerName.isNullOrBlank() -> ui.activeServerName!!
                ui.peerConnected -> "Bağlı"
                ui.role == "target" -> ui.serverName.ifBlank { "Server" }
                else -> "Hazır"
            }
            Pill(
                text = headerBadgeText,
                color = if (ui.peerConnected) Pal.Green else accent,
                icon = if (ui.peerConnected) Icons.Rounded.Lock else null,
                showDot = !ui.peerConnected
            )
            if (ui.role == "controller") {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.25f))
                        .clickable { act.scanQr() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = "QR", tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }
            if (ui.appLockPin != null || ui.biometricEnabled) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable { act.lockAppNow() },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = "Kilitle", tint = Pal.Text, modifier = Modifier.size(15.dp))
                }
            }
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.12f))
                    .clickable(onClick = onOpenSettings),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Settings, contentDescription = "Ayarlar", tint = Pal.Text, modifier = Modifier.size(16.dp))
            }
        }
    }
}

@Composable
private fun FloatingGlassDock(selected: Int, accent: Color, onSelect: (Int) -> Unit) {
    val items = listOf(
        Icons.Rounded.Link to "Bağlan",
        Icons.Rounded.Devices to "Oturum",
        Icons.Rounded.Build to "Araçlar",
        Icons.Rounded.Folder to "Dosyalar",
        Icons.Rounded.Settings to "Ayarlar"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .background(Pal.GlassStrong, RoundedCornerShape(22.dp))
            .border(
                1.dp,
                Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.06f))),
                RoundedCornerShape(22.dp)
            )
            .padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        items.forEachIndexed { i, (icon, label) ->
            val active = i == selected
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .then(
                        if (active) {
                            Modifier
                                .background(accent.copy(alpha = 0.24f), RoundedCornerShape(16.dp))
                                .border(0.75.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                        } else Modifier
                    )
                    .clickable { onSelect(i) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Icon(
                    icon,
                    contentDescription = label,
                    tint = if (active) Color.White else Pal.Muted,
                    modifier = Modifier.size(19.dp)
                )
                Text(
                    label,
                    fontSize = 10.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) Color.White else Pal.Muted,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun AppLockGate(ui: UiState, act: Actions) {
    var input by remember { mutableStateOf("") }
    var err by remember { mutableStateOf(false) }

    LaunchedEffect(ui.biometricEnabled) {
        if (ui.biometricEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            act.unlockWithBiometric()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Panel("Uygulama Giriş Kilidi") {
            Text(
                if (ui.appLockPin != null) "Devam etmek için PIN girin veya biyometrik doğrulama kullanın."
                else "Devam etmek için parmak izi veya yüz doğrulaması yapın.",
                fontSize = 13.sp,
                color = Pal.Muted
            )
            if (ui.appLockPin != null) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { if (it.length <= 6) { input = it; err = false } },
                    label = { Text("Giriş PIN") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                if (err) Text("Hatalı PIN, tekrar deneyin.", fontSize = 12.sp, color = Pal.Red)
                AppButton("Kilidi Aç", {
                    if (input == ui.appLockPin) {
                        ui.appLocked = false
                    } else {
                        err = true
                    }
                }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Lock)
            }
            if (ui.biometricEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                AppButton(
                    text = "Biyometrik ile Aç",
                    onClick = { act.unlockWithBiometric() },
                    modifier = Modifier.fillMaxWidth(),
                    primary = ui.appLockPin == null,
                    icon = Icons.Rounded.Fingerprint
                )
            }
        }
    }
}
