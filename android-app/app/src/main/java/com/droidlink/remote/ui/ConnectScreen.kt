package com.droidlink.remote.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidlink.remote.security.PinGenerator
import com.droidlink.remote.security.QrUtils

@Composable
fun ConnectScreen(ui: UiState, act: Actions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Pal.Card, RoundedCornerShape(16.dp))
                .border(0.75.dp, Pal.Line, RoundedCornerShape(16.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            RoleSegment("Kontrol Eden", ui.role == "controller", Modifier.weight(1f)) {
                if (ui.role != "controller") {
                    act.disconnect()
                    ui.role = "controller"
                }
            }
            RoleSegment("Hedef Cihaz", ui.role == "target", Modifier.weight(1f)) {
                if (ui.role != "target") {
                    act.disconnect()
                    ui.role = "target"
                }
            }
        }
        if (ui.role == "controller") ControllerConnect(ui, act) else TargetSetup(ui, act)
    }
}

@Composable
private fun RoleSegment(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Brush.linearGradient(listOf(Pal.Primary, Pal.Turq)) else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)))
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else Pal.Muted
        )
    }
}

@Composable
private fun ControllerConnect(ui: UiState, act: Actions) {
    val clipboard = LocalClipboardManager.current
    var deviceName by remember { mutableStateOf("") }

    val upd = ui.updateInfo
    if (upd != null) {
        Panel("Yeni Güncelleme Hazır · v${upd.version}") {
            Text(
                if (upd.notes.isNotBlank()) upd.notes.take(180) else "DriodGPP v${upd.version} GitHub üzerinden indirilmeye hazır.",
                fontSize = 12.sp,
                color = Pal.Muted
            )
            val prog = ui.updateProgress
            if (prog != null) {
                ProgressBar(prog / 100f)
                Text("İndiriliyor: %$prog", fontSize = 11.sp, color = Pal.Accent)
            } else {
                AppButton(
                    text = "İndir ve Yükle (v${upd.version})",
                    onClick = { act.installUpdate() },
                    modifier = Modifier.fillMaxWidth(),
                    icon = Icons.Rounded.Refresh
                )
            }
        }
    }

    Panel("Hızlı Eşleşme") {
        AppButton(
            text = "QR Kodu Tara",
            onClick = { act.scanQr() },
            modifier = Modifier.fillMaxWidth(),
            icon = Icons.Rounded.QrCodeScanner
        )
    }

    Panel("Güvenlik Kodu ile Bağlan") {
        OutlinedTextField(
            value = ui.pinInput,
            onValueChange = { ui.pinInput = it },
            label = { Text("20 karakterli güvenlik kodu") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton(
                text = "Yapıştır",
                onClick = { clipboard.getText()?.text?.let { ui.pinInput = it } },
                modifier = Modifier.weight(1f),
                primary = false,
                icon = Icons.Rounded.ContentPaste
            )
            AppButton(
                text = "Bağlan",
                onClick = { act.connectController(ui.pinInput) },
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.Link
            )
        }
    }

    Panel("Kayıtlı Cihazlar") {
        if (ui.pinInput.trim().length >= 8) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    placeholder = { Text("Cihaz adı (ör. Bebek Odası)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                )
                AppButton("Kaydet", {
                    act.saveDevice(deviceName, ui.pinInput)
                    deviceName = ""
                }, primary = false)
            }
        }
        if (ui.savedDevices.isEmpty()) {
            Text(
                "Kod girdikten sonra cihazı kaydedip tek dokunuşla bağlanabilirsiniz.",
                fontSize = 12.sp,
                color = Pal.Muted
            )
        } else {
            ui.savedDevices.forEach { dev ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Pal.CardElevated, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(dev.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
                        Text(dev.pin, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Pal.Muted)
                    }
                    AppButton("Bağlan", {
                        ui.pinInput = dev.pin
                        act.connectController(dev.pin)
                    })
                    IconButton(onClick = { act.removeDevice(dev.pin) }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Sil", tint = Pal.Muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun TargetSetup(ui: UiState, act: Actions) {
    val clipboard = LocalClipboardManager.current
    val qr = remember(ui.pin) { QrUtils.generateQrBitmap(ui.pin, 420) }

    Panel("Eşleşme Kodu") {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (qr != null) {
                Image(
                    bitmap = qr.asImageBitmap(),
                    contentDescription = "Eşleşme QR kodu",
                    modifier = Modifier
                        .size(164.dp)
                        .background(Color.White, RoundedCornerShape(18.dp))
                        .padding(10.dp)
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ui.pin.split("-").forEach { part ->
                Text(
                    text = part,
                    modifier = Modifier
                        .weight(1f)
                        .background(Pal.Bg, RoundedCornerShape(10.dp))
                        .padding(vertical = 8.dp),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = Pal.Text,
                    maxLines = 1,
                    textAlign = TextAlign.Center
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton(
                text = "Kopyala",
                onClick = { clipboard.setText(AnnotatedString(ui.pin)) },
                modifier = Modifier.weight(1f),
                primary = false,
                icon = Icons.Rounded.ContentCopy
            )
            AppButton(
                text = "Yenile",
                onClick = {
                    act.disconnect()
                    act.regeneratePin()
                },
                modifier = Modifier.weight(1f),
                primary = false,
                icon = Icons.Rounded.Refresh
            )
        }
    }

    Panel("Hedef İzinleri") {
        PermRow(
            "Ekran yakalama",
            "Görüntüyü karşıya aktarmak için",
            ui.sharing,
            if (ui.sharing) "Durdur" else "Başlat"
        ) { if (ui.sharing) act.stopScreenShare() else act.requestScreenShare() }

        PermRow(
            "Erişilebilirlik",
            "Dokunma, kaydırma ve yazma için",
            ui.a11yOn,
            "Aç"
        ) { act.openAccessibility() }

        PermRow(
            "Kamera (isteğe bağlı)",
            "Canlı kamera veya fotoğraf için",
            ui.cameraGranted,
            if (ui.cameraGranted) "Verildi" else "İzin ver"
        ) { if (!ui.cameraGranted) act.requestCameraPermission() }

        PermRow(
            "Bildirim yansıtma",
            "Bir kez açılınca kalıcıdır",
            ui.notifAccessOn,
            "Aç"
        ) { act.openNotificationAccess() }

        PermRow(
            "Otomatik arama koruma modu",
            "WhatsApp/telefon görüşmesinde kamerayı engeller ve FPS'i düşürür",
            ui.callProtectEnabled,
            if (ui.callProtectEnabled) "Kapat" else "Aç"
        ) { act.setCallProtect(!ui.callProtectEnabled) }

        PermRow(
            "Pil kısıtlaması muafiyeti",
            "Bir kez verilince kalıcıdır",
            ui.batteryOptIgnored,
            if (ui.batteryOptIgnored) "Muaf" else "Muaf tut"
        ) { if (!ui.batteryOptIgnored) act.requestBatteryOptimizationExemption() }

        var newLockPin by remember { mutableStateOf("") }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = newLockPin,
                onValueChange = { if (it.length <= 6) newLockPin = it },
                placeholder = { Text(if (ui.appLockPin != null) "Yeni giriş PIN'i" else "4 haneli giriş kilidi") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            AppButton(if (ui.appLockPin != null) "Değiştir" else "Kilitle", {
                if (newLockPin.length >= 4) {
                    act.saveAppLock(newLockPin)
                    newLockPin = ""
                }
            }, primary = false)
            if (ui.appLockPin != null) {
                AppButton("Kaldır", { act.saveAppLock(null) }, primary = false)
            }
        }

        if (!ui.a11yOn) {
            AppButton(
                text = "Erişilebilirlik açılmıyorsa: Uygulama ayarları",
                onClick = { act.openAppSettings() },
                modifier = Modifier.fillMaxWidth(),
                primary = false
            )
        }
    }

    AppButton(
        text = "Oturumu Başlat · Bağlantı Bekle",
        onClick = { act.startTarget() },
        modifier = Modifier.fillMaxWidth(),
        icon = Icons.Rounded.PlayArrow
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppButton(
            text = if (ui.updateChecking) "Kontrol ediliyor..." else "Güncelleme Kontrol (v${ui.appVersion})",
            onClick = { if (!ui.updateChecking) act.checkForUpdates(true) },
            modifier = Modifier.weight(1f),
            primary = false
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AppButton("Zili Sustur", { act.stopRing() }, Modifier.weight(1f), primary = false)
        AppButton("Bağlantıyı Kes", { act.disconnect() }, Modifier.weight(1f), container = Pal.Red.copy(alpha = 0.85f))
    }
}

@Composable
private fun PermRow(title: String, sub: String, ok: Boolean, action: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Pal.Text)
            Text(sub, fontSize = 11.sp, color = Pal.Muted)
        }
        if (ok) Pill("Açık", Pal.Green, showDot = true) else Pill("Kapalı", Pal.Amber, showDot = true)
        AppButton(action, onClick, primary = false)
    }
}
