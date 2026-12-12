package com.droidlink.remote.ui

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Smartphone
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun AppRoot(ui: UiState, act: Actions) {
    if (ui.appLocked && ui.appLockPin != null) {
        AppLockGate(ui)
        return
    }
    var tab by remember { mutableStateOf(0) }

    LaunchedEffect(ui.peerConnected) {
        if (ui.peerConnected && ui.role == "controller") tab = 1
    }

    if (ui.fullscreen && ui.role == "controller" && tab == 1) {
        FullscreenLive(ui, act)
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Pal.Bg)
        ) {
            Header(ui)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    0 -> ConnectScreen(ui, act)
                    1 -> SessionScreen(ui, act)
                    2 -> ToolsScreen(ui, act)
                    3 -> FilesScreen(ui, act)
                    else -> SettingsScreen(ui, act)
                }
            }
            BottomNavBar(tab) { tab = it }
        }
    }
}

@Composable
private fun Header(ui: UiState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Pal.Card)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(Pal.Primary.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                .border(1.dp, Pal.Primary.copy(alpha = 0.35f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Smartphone, contentDescription = null, tint = Pal.Accent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("DriodGPP", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Pal.Text)
                Text(
                    "v${ui.appVersion}",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = Pal.Muted
                )
            }
            Text(
                ui.status,
                fontSize = 12.sp,
                color = Pal.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (ui.peerConnected) {
            Pill("Bağlı", Pal.Green, icon = Icons.Rounded.Lock, showDot = true)
        } else {
            Pill(if (ui.role == "target") "Hedef" else "Hazır", Pal.Muted, showDot = true)
        }
    }
    Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Pal.Line))
}

@Composable
private fun BottomNavBar(selected: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        Icons.Rounded.Link to "Bağlan",
        Icons.Rounded.Devices to "Oturum",
        Icons.Rounded.Build to "Araçlar",
        Icons.Rounded.Folder to "Dosyalar",
        Icons.Rounded.Settings to "Ayarlar"
    )
    Column {
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Pal.Line))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Pal.Card)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items.forEachIndexed { i, (icon, label) ->
                val active = i == selected
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) Pal.Primary.copy(alpha = 0.14f) else Color.Transparent)
                        .clickable { onSelect(i) }
                        .padding(vertical = 7.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        icon,
                        contentDescription = label,
                        tint = if (active) Pal.Primary else Pal.Muted,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        label,
                        fontSize = 10.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) Pal.Text else Pal.Muted,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun AppLockGate(ui: UiState) {
    var input by remember { mutableStateOf("") }
    var err by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Pal.Bg)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Panel("Uygulama Giriş Kilidi") {
            Text("Devam etmek için belirlediğiniz giriş PIN'ini girin.", fontSize = 13.sp, color = Pal.Muted)
            OutlinedTextField(
                value = input,
                onValueChange = { if (it.length <= 6) { input = it; err = false } },
                label = { Text("Giriş PIN") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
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
    }
}
