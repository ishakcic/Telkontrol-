package com.droidlink.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen(ui: UiState, act: Actions) {
    var newLockPin by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Panel("Bağlantı ve Koruma") {
            SettingToggleRow(
                title = "Hedef cihazda otomatik bağlan",
                subtitle = "Uygulama açıldığında veya telefon yeniden başladığında odada çevrimiçi ol",
                checked = ui.autoConnect,
                onCheckedChange = { act.setAutoConnect(it) }
            )
            SettingToggleRow(
                title = "Otomatik arama koruma modu",
                subtitle = "WhatsApp veya telefon görüşmesinde kamerayı kapatır ve FPS'i düşürür",
                checked = ui.callProtectEnabled,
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newLockPin,
                    onValueChange = { if (it.length <= 6) newLockPin = it },
                    placeholder = { Text(if (ui.appLockPin != null) "Yeni PIN (4-6 hane)" else "4 haneli giriş PIN'i") },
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

        Panel("Sürüm ve Güncelleme") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Column {
                    Text("DriodGPP", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
                    Text("Yüklü sürüm: v${ui.appVersion}", fontSize = 12.sp, color = Pal.Muted)
                }
                Pill("v${ui.appVersion}", Pal.Accent)
            }
            val upd = ui.updateInfo
            if (upd != null) {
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
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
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
                checkedThumbColor = Pal.Text,
                checkedTrackColor = Pal.Primary,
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
            .clip(RoundedCornerShape(10.dp))
            .background(Pal.CardElevated)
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
