package com.droidlink.remote.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen(ui: UiState, act: Actions) {
    var newLockPin by remember { mutableStateOf("") }
    val activeAccent = accentColor(ui.accentId)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Panel("Görünüm ve Tema") {
            Text("Arka Plan", fontSize = 12.sp, color = Pal.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                WallpaperPalettes.forEachIndexed { idx, colors ->
                    val selected = ui.wallpaperId == idx
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Brush.linearGradient(colors))
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) Color.White else Color.White.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { act.setWallpaper(idx) }
                    )
                }
            }
            Text("Vurgu Rengi", fontSize = 12.sp, color = Pal.Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                AccentPresets.forEachIndexed { idx, col ->
                    val selected = ui.accentId == idx
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(col)
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) Color.White else Color.White.copy(alpha = 0.25f),
                                shape = CircleShape
                            )
                            .clickable { act.setAccent(idx) }
                    )
                }
            }
        }

        Panel("Güncelleme") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                    .padding(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Sürüm: v${ui.appVersion}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
                    Text("Git: ishakcic/Telkontrol-", fontSize = 11.sp, color = Pal.Muted)
                }
                Pill(
                    text = if (ui.updateInfo != null) "v${ui.updateInfo!!.version}" else "Güncel",
                    color = if (ui.updateInfo != null) Pal.Amber else Pal.Green
                )
            }
            val upd = ui.updateInfo
            if (upd != null) {
                val prog = ui.updateProgress
                if (prog != null) {
                    ProgressBar(prog / 100f)
                    Text("İndiriliyor: %$prog", fontSize = 11.sp, color = activeAccent)
                } else {
                    AppButton(
                        text = "İndir ve Yükle (v${upd.version})",
                        onClick = { act.installUpdate() },
                        modifier = Modifier.fillMaxWidth(),
                        icon = Icons.Rounded.Refresh
                    )
                }
            } else {
                AppButton(
                    text = if (ui.updateChecking) "Kontrol ediliyor..." else "Güncellemeyi Kontrol Et",
                    onClick = { if (!ui.updateChecking) act.checkForUpdates(true) },
                    modifier = Modifier.fillMaxWidth(),
                    primary = false,
                    icon = Icons.Rounded.Refresh
                )
            }
        }

        Panel("Bağlantı ve Koruma") {
            SettingToggleRow(
                title = "Hedef cihazda otomatik bağlan",
                subtitle = "Uygulama açıldığında veya telefon yeniden başladığında odada çevrimiçi ol",
                checked = ui.autoConnect,
                accent = activeAccent,
                onCheckedChange = { act.setAutoConnect(it) }
            )
            SettingToggleRow(
                title = "Yeni bağlantıda onay iste",
                subtitle = "Kontrolcü bağlanmadan önce hedef ekranda onay diyaloğu gösterir",
                checked = ui.sessionApprovalRequired,
                accent = activeAccent,
                onCheckedChange = { act.setSessionApproval(it) }
            )
            SettingToggleRow(
                title = "Otomatik arama koruma modu",
                subtitle = "WhatsApp veya telefon görüşmesinde kamerayı kapatır ve FPS'i düşürür",
                checked = ui.callProtectEnabled,
                accent = activeAccent,
                onCheckedChange = { act.setCallProtect(it) }
            )
        }

        Panel("Sistem İzinleri") {
            SettingActionRow(
                title = "Erişilebilirlik servisi",
                subtitle = "Dokunma, yazma ve izinsiz yedek ekran modu için (1 kez açılır)",
                status = if (ui.a11yOn) "Açık" else "Kapalı",
                ok = ui.a11yOn,
                onClick = { act.openAccessibility() }
            )
            SettingActionRow(
                title = "Tam FPS ekran yakalama",
                subtitle = if (ui.sharing) "Aktif — durdurmak için dokunun" else "Yedek mod yerine akıcı yayın için",
                status = if (ui.sharing) "Aktif" else "Kapalı",
                ok = ui.sharing,
                onClick = { if (ui.sharing) act.stopScreenShare() else act.requestScreenShare() }
            )
            SettingActionRow(
                title = "Kamera izni",
                subtitle = "Canlı kamera ve tek kare çekim için",
                status = if (ui.cameraGranted) "Verildi" else "İzin ver",
                ok = ui.cameraGranted,
                onClick = { if (!ui.cameraGranted) act.requestCameraPermission() }
            )
            SettingActionRow(
                title = "Bildirim yansıtma",
                subtitle = "Gelen bildirimleri ve WhatsApp aramalarını algılamak için",
                status = if (ui.notifAccessOn) "Açık" else "Aç",
                ok = ui.notifAccessOn,
                onClick = { act.openNotificationAccess() }
            )
            SettingActionRow(
                title = "Pil kısıtlaması muafiyeti",
                subtitle = "Arka planda bağlantının kesilmemesi için",
                status = if (ui.batteryOptIgnored) "Muaf" else "Muaf tut",
                ok = ui.batteryOptIgnored,
                onClick = { if (!ui.batteryOptIgnored) act.requestBatteryOptimizationExemption() }
            )
            SettingActionRow(
                title = "Tüm dosyalara erişim",
                subtitle = "Paylaşılan klasör dışında tüm depolama için",
                status = if (ui.allFilesAccess) "Açık" else "İzin ver",
                ok = ui.allFilesAccess,
                onClick = { if (!ui.allFilesAccess) act.requestAllFilesAccess() }
            )
            AppButton(
                text = "Uygulama Sistem Ayarlarını Aç",
                onClick = { act.openAppSettings() },
                modifier = Modifier.fillMaxWidth(),
                primary = false
            )
        }

        Panel("Uygulama Giriş Kilidi") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                SettingToggleRow(
                    title = "Biyometrik kilit (Parmak izi / Yüz)",
                    subtitle = "Uygulama açılışında biyometrik doğrulama ister",
                    checked = ui.biometricEnabled,
                    accent = activeAccent,
                    onCheckedChange = { act.setBiometric(it) }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newLockPin,
                    onValueChange = { if (it.length <= 6) newLockPin = it },
                    placeholder = { Text(if (ui.appLockPin != null) "Yeni PIN (4-6 hane)" else "4 haneli giriş PIN'i") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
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
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    accent: Color,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Pal.Text)
            Text(subtitle, fontSize = 11.sp, color = Pal.Muted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = accent,
                uncheckedThumbColor = Pal.Muted,
                uncheckedTrackColor = Pal.CardElevated
            )
        )
    }
}

@Composable
private fun SettingActionRow(
    title: String,
    subtitle: String,
    status: String,
    ok: Boolean,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Pal.Text)
            Text(subtitle, fontSize = 11.sp, color = Pal.Muted)
        }
        Pill(status, if (ok) Pal.Green else Pal.Amber, showDot = true)
    }
}
