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
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF140D2B), Pal.Bg, Color(0xFF06151E))
                    )
                )
        ) {
            Header(ui)
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    0 -> ConnectScreen(ui, act)
                    1 -> SessionScreen(ui, act)
                    2 -> ToolsScreen(ui, act)
                    else -> FilesScreen(ui, act)
                }
            }
            FloatingBottomBar(tab) { tab = it }
        }
    }
}

@Composable
private fun Header(ui: UiState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(
                    Brush.linearGradient(listOf(Pal.Primary, Pal.Indigo, Pal.Accent)),
                    RoundedCornerShape(14.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.Smartphone, contentDescription = null, tint = Color.White, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("DriodGPP", fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, color = Pal.Text)
                Text(
                    "v${ui.appVersion}",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = Pal.Accent,
                    modifier = Modifier
                        .background(Pal.Accent.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                        .border(0.5.dp, Pal.Accent.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
            Text(
                ui.status,
                fontSize = 11.sp,
                color = Pal.Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (ui.peerConnected) {
            Pill("Bağlı", Pal.Accent, icon = Icons.Rounded.Lock, showDot = true)
        } else {
            Pill("Bekliyor", Pal.Amber, showDot = true)
        }
    }
}

@Composable
private fun FloatingBottomBar(selected: Int, onSelect: (Int) -> Unit) {
    val items = listOf(
        Icons.Rounded.Link to "Bağlan",
        Icons.Rounded.Devices to "Oturum",
        Icons.Rounded.Build to "Araçlar",
        Icons.Rounded.Folder to "Dosyalar"
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .background(Color(0xFF100E22), RoundedCornerShape(22.dp))
            .border(1.dp, Pal.Primary.copy(alpha = 0.25f), RoundedCornerShape(22.dp))
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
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
                                .background(
                                    Brush.linearGradient(listOf(Pal.Primary.copy(alpha = 0.28f), Pal.Accent.copy(alpha = 0.22f)))
                                )
                                .border(0.75.dp, Pal.Accent.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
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
                    tint = if (active) Pal.Accent else Pal.Muted,
                    modifier = Modifier.size(19.dp)
                )
                Text(
                    label,
                    fontSize = 10.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) Pal.Accent else Pal.Muted
                )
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
            .background(Brush.verticalGradient(listOf(Color(0xFF140D2B), Pal.Bg, Color(0xFF06151E))))
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Panel("Uygulama Giriş Kilidi") {
            Text("Devam etmek için belirlediğiniz 4 haneli giriş PIN'ini girin.", fontSize = 12.sp, color = Pal.Muted)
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
