package com.droidlink.remote.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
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
import com.droidlink.remote.BuildConfig
import com.droidlink.remote.service.LauncherMode

@Composable
fun SettingsScreen(ui: UiState, act: Actions) {
    var newLockPin by remember { mutableStateOf("") }
    var hideMenuExpanded by remember { mutableStateOf(false) }
    var turnExpanded by remember { mutableStateOf(ui.turnUrl.isNotEmpty()) }
    val activeAccent = accentColor(ui.accentId)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (ui.role != "controller") {
        Panel {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { hideMenuExpanded = !hideMenuExpanded }
                    .padding(vertical = 2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.VisibilityOff, contentDescription = null, tint = activeAccent, modifier = Modifier.size(18.dp))
                    Column {
                        Text("Gizle Menüsü", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
                        Text("Simge gizleme, son uygulamalar, bildirim ve ekran koruması", fontSize = 11.sp, color = Pal.Muted)
                    }
                }
                Icon(
                    imageVector = if (hideMenuExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (hideMenuExpanded) "Daralt" else "Genişlet",
                    tint = Pal.Muted
                )
            }

            AnimatedVisibility(visible = hideMenuExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                    Text("Başlatıcı Simgesi ve Adı", fontSize = 12.sp, color = Pal.Muted)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LauncherMode.values().forEach { mode ->
                            val selected = ui.launcherMode == mode.id
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (selected) activeAccent.copy(alpha = 0.18f)
                                        else Color.White.copy(alpha = 0.05f)
                                    )
                                    .border(
                                        width = if (selected) 1.dp else 0.75.dp,
                                        color = if (selected) activeAccent.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.12f),
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable { act.setLauncherMode(mode.id) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(mode.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
                                    Text(mode.desc, fontSize = 11.sp, color = Pal.Muted)
                                }
                                Pill(
                                    text = if (selected) "Aktif" else "Seç",
                                    color = if (selected) activeAccent else Pal.Muted,
                                    showDot = selected
                                )
                            }
                        }
                    }
                    if (ui.launcherMode == LauncherMode.HIDDEN.id) {
                        Text(
                            "Uyarı: Başlatıcı simgesi gizliyken uygulamayı Hedef Servis bildirimine dokunarak veya Android Ayarlar > Uygulamalar bölümünden açabilirsiniz.",
                            fontSize = 11.sp,
                            color = Pal.Amber
                        )
                    }

                    SettingToggleRow(
                        title = "Son uygulamalardan gizle",
                        subtitle = "Son uygulamalar (Recents) listesinde görünmesini engeller",
                        checked = ui.hideFromRecents,
                        accent = activeAccent,
                        onCheckedChange = { act.setHideFromRecents(it) }
                    )
                    SettingToggleRow(
                        title = "Ekran görüntüsü koruması",
                        subtitle = "Uygulama içindeyken ekran görüntüsü ve kayıt alınmasını engeller",
                        checked = ui.secureScreen,
                        accent = activeAccent,
                        onCheckedChange = { act.setSecureScreen(it) }
                    )
                    SettingToggleRow(
                        title = "Gizli servis bildirimi",
                        subtitle = "Arka plan bildirimlerini 'Sistem Senkronizasyonu' olarak gösterir",
                        checked = ui.stealthNotification,
                        accent = activeAccent,
                        onCheckedChange = { act.setStealthNotification(it) }
                    )
                    SettingToggleRow(
                        title = "Güvenlik kodu ve QR'ı gizle",
                        subtitle = "Bağlan sekmesindeki kodu ve QR'ı maskeleyerek korur",
                        checked = ui.hidePinOnScreen,
                        accent = activeAccent,
                        onCheckedChange = { act.setHidePinOnScreen(it) }
                    )
                }
            }
        }

        }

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
                    Text("${BuildConfig.APP_TITLE} · v${ui.appVersion}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
                    Text("Git: ishakcic/Telkontrol-", fontSize = 11.sp, color = Pal.Muted)
                }
                Pill(
                    text = if (ui.updateInfo != null) "v${ui.updateInfo!!.version}" else "Güncel",
                    color = if (ui.updateInfo != null) Pal.Amber else Pal.Green
                )
            }
            val upd = ui.updateInfo
            if (upd != null) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Pal.Accent.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
                        .border(0.75.dp, Pal.Accent.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                        .padding(10.dp)
                ) {
                    val metaParts = buildList {
                        if (upd.publishedAt.isNotBlank()) add(upd.publishedAt)
                        if (upd.assetSizeBytes > 0L) add(String.format(java.util.Locale.getDefault(), "%.1f MB", upd.assetSizeBytes / (1024f * 1024f)))
                    }.joinToString(" · ")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Sürüm Notları (v${upd.version})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
                        if (metaParts.isNotEmpty()) {
                            Text(metaParts, fontSize = 10.sp, color = Pal.Muted)
                        }
                    }
                    Text(
                        text = upd.notes.ifBlank { "Performans iyileştirmeleri ve hata düzeltmeleri içerir." },
                        fontSize = 11.sp,
                        color = Pal.Muted
                    )
                }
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

        if (ui.role != "controller") {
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
                title = "Canlı ekran yakalama",
                subtitle = if (ui.sharing) "Aktif — durdurmak için dokunun" else "Yedek mod yerine akıcı yayın için",
                status = if (ui.sharing) "Aktif" else "Kapalı",
                ok = ui.sharing,
                onClick = { if (ui.sharing) act.stopScreenShare() else act.requestScreenShare() }
            )
            SettingActionRow(
                title = "Root ile onaysız ekran izni",
                subtitle = "Rootlu cihazda PROJECT_MEDIA iznini tek tıkla verir",
                status = if (ui.rootProjectMediaGranted) "Verildi" else "Root Ver",
                ok = ui.rootProjectMediaGranted,
                onClick = { act.grantRootProjectMedia() }
            )
            SettingActionRow(
                title = "Kamera izni",
                subtitle = "Canlı kamera ve tek kare çekim için",
                status = if (ui.cameraGranted) "Verildi" else "İzin ver",
                ok = ui.cameraGranted,
                onClick = { if (!ui.cameraGranted) act.requestCameraPermission() }
            )
            SettingActionRow(
                title = "Mikrofon izni",
                subtitle = "Canlı ortam dinleme (iki yönlü ses) için",
                status = if (ui.audioGranted) "Verildi" else "İzin ver",
                ok = ui.audioGranted,
                onClick = { if (!ui.audioGranted) act.requestAudioPermission() }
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
            val oemTips = remember { oemBackgroundTips() }
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(12.dp))
                    .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                    .padding(10.dp)
            ) {
                Text("Arka Plan Koruma Rehberi · ${oemTips.first}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = activeAccent)
                Text(oemTips.second, fontSize = 11.sp, color = Pal.Muted)
            }
            AppButton(
                text = "Uygulama Sistem Ayarlarını Aç",
                onClick = { act.openAppSettings() },
                modifier = Modifier.fillMaxWidth(),
                primary = false
            )
        }

        } else {
        Panel("Kontrol İzinleri") {
            SettingActionRow(
                title = "Kamera izni",
                subtitle = "QR kod tarama için",
                status = if (ui.cameraGranted) "Verildi" else "İzin ver",
                ok = ui.cameraGranted,
                onClick = { if (!ui.cameraGranted) act.requestCameraPermission() }
            )
            SettingActionRow(
                title = "Mikrofon izni",
                subtitle = "Bas-konuş (karşı cihaza ses gönderme) için",
                status = if (ui.audioGranted) "Verildi" else "İzin ver",
                ok = ui.audioGranted,
                onClick = { if (!ui.audioGranted) act.requestAudioPermission() }
            )
            AppButton(
                text = "Uygulama Sistem Ayarlarını Aç",
                onClick = { act.openAppSettings() },
                modifier = Modifier.fillMaxWidth(),
                primary = false
            )
        }
        }

        Panel {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { turnExpanded = !turnExpanded }
                    .padding(vertical = 2.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("WebRTC Ağ & TURN Testi", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
                    Text(
                        if (ui.turnUrl.isNotEmpty()) "Özel TURN tanımlı" else "STUN otomatik aktif · VPN / katı ağlar için TURN",
                        fontSize = 11.sp,
                        color = Pal.Muted
                    )
                }
                Icon(
                    imageVector = if (turnExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (turnExpanded) "Daralt" else "Genişlet",
                    tint = Pal.Muted
                )
            }
            AnimatedVisibility(visible = turnExpanded) {
                var turnUrl by remember(ui.turnUrl) { mutableStateOf(ui.turnUrl) }
                var turnUser by remember(ui.turnUser) { mutableStateOf(ui.turnUser) }
                var turnPass by remember(ui.turnPass) { mutableStateOf(ui.turnPass) }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                    OutlinedTextField(
                        value = turnUrl,
                        onValueChange = { turnUrl = it },
                        placeholder = { Text("turn:global.relay.metered.ca:80") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = turnUser,
                            onValueChange = { turnUser = it },
                            placeholder = { Text("Kullanıcı adı") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = turnPass,
                            onValueChange = { turnPass = it },
                            placeholder = { Text("Parola") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton(
                            text = "TURN Kaydet",
                            onClick = { act.setTurnConfig(turnUrl, turnUser, turnPass) },
                            modifier = Modifier.weight(1f),
                            primary = false
                        )
                        AppButton(
                            text = if (ui.turnTesting) "Test ediliyor..." else "STUN/TURN Testi",
                            onClick = { act.testTurn() },
                            modifier = Modifier.weight(1f),
                            enabled = !ui.turnTesting,
                            primary = false,
                            icon = Icons.Rounded.Refresh
                        )
                    }
                    val testRes = ui.turnTestResult
                    if (!testRes.isNullOrEmpty()) {
                        Pill(
                            text = testRes,
                            color = if (testRes.startsWith("Hazır")) Pal.Green else Pal.Amber,
                            showDot = true
                        )
                    }
                }
            }
            if (!turnExpanded) {
                AppButton(
                    text = if (ui.turnTesting) "Test ediliyor..." else "STUN / TURN Bağlantı Testi",
                    onClick = { act.testTurn() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !ui.turnTesting,
                    primary = false,
                    icon = Icons.Rounded.Refresh
                )
                val testRes = ui.turnTestResult
                if (!testRes.isNullOrEmpty()) {
                    Pill(
                        text = testRes,
                        color = if (testRes.startsWith("Hazır")) Pal.Green else Pal.Amber,
                        showDot = true
                    )
                }
            }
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
                if (ui.biometricEnabled && ui.appLockPin == null) {
                    Text(
                        "Öneri: Biyometrik doğrulama başarısız olursa yedek olarak bir giriş PIN'i tanımlayın.",
                        fontSize = 11.sp,
                        color = Pal.Amber
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = newLockPin,
                    onValueChange = { raw -> val digits = raw.filter(Char::isDigit); if (digits.length <= 6) newLockPin = digits },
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
            if (ui.appLockPin != null || ui.biometricEnabled) {
                AppButton(
                    text = "Uygulamayı Şimdi Kilitle",
                    onClick = { act.lockAppNow() },
                    modifier = Modifier.fillMaxWidth(),
                    primary = false,
                    icon = Icons.Rounded.Lock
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

private fun oemBackgroundTips(): Pair<String, String> {
    val brand = (Build.MANUFACTURER ?: "").lowercase()
    return when {
        brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") ->
            "MIUI / HyperOS" to "1) Otomatik Başlatma'yı açın. 2) Pil Tasarrufu'nu 'Kısıtlama Yok' yapın. 3) Son Uygulamalar'da kartı kilitleyin."
        brand.contains("samsung") ->
            "Samsung OneUI" to "1) Pil > Arka Plan Kullanım Sınırları > 'Asla uyku moduna alınmayan uygulamalar'a ekleyin. 2) Pil'i 'Kısıtlanmamış' yapın."
        brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus") ->
            "ColorOS / OxygenOS" to "1) Arka Planda Çalışmaya İzin Ver'i açın. 2) Otomatik Başlatma'ya izin verin. 3) Pil optimizasyonunu kapatın."
        brand.contains("huawei") || brand.contains("honor") ->
            "EMUI / MagicOS" to "Pil > Uygulama Başlatma > DriodGPP'yi 'Manuel yönet' yapıp tüm 3 seçeneği açık bırakın."
        brand.contains("vivo") || brand.contains("iqoo") ->
            "FuntouchOS" to "Pil > Arka Plan Güç Tüketimi Yönetimi > 'Yüksek arka plan güç tüketimi'ni açın."
        else ->
            "Android" to "Uygulama bilgileri > Pil > 'Kısıtlanmamış' seçeneğini açarak arka plan bağlantısının kapanmasını önleyin."
    }
}
