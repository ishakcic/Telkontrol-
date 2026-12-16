package com.droidlink.remote.ui

import android.os.Build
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.droidlink.remote.BuildConfig
import com.droidlink.remote.network.DiscoveredServer
import com.droidlink.remote.network.SignalingClient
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
        val upd = ui.updateInfo
        if (upd != null) {
            Panel("Güncelleme Mevcut · v${upd.version}") {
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

        BrokerSelectorPanel(ui, act)

        if (BuildConfig.APP_ROLE == "controller") {
            ControllerConnect(ui, act)
        } else {
            TargetSetup(ui, act)
        }
    }
}

@Composable
private fun BrokerSelectorPanel(ui: UiState, act: Actions) {
    var customBroker by remember(ui.brokerUrl) { mutableStateOf(ui.brokerUrl) }
    val isPreset = SignalingClient.BROKERS.any { it.url == ui.brokerUrl }
    var showCustom by remember(ui.brokerUrl) { mutableStateOf(!isPreset) }
    val accent = accentColor(ui.accentId)

    Panel("Sinyalleşme Kanalı (WebRTC)") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (ui.role == "controller") "Otomatik Kanal Bulma" else "Otomatik Kanal Yedekleme",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Pal.Text
                )
                Text(
                    text = if (ui.role == "controller")
                        "Server hangi sunucudaysa otomatik bulup bağlanır"
                    else
                        "Kanal erişilemezse otomatik çalışan sunucuya geçer",
                    fontSize = 11.sp,
                    color = Pal.Muted
                )
            }
            Switch(
                checked = ui.autoBroker,
                onCheckedChange = { act.setAutoBroker(it) },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = accent,
                    uncheckedThumbColor = Pal.Muted,
                    uncheckedTrackColor = Pal.CardElevated
                )
            )
        }

        if (ui.channelScanning && ui.role == "controller") {
            Pill("Diğer kanallar taranıyor...", Pal.Accent, showDot = true)
        }

        val options = SignalingClient.BROKERS.map { it.label to it.url } + ("Özel" to "__CUSTOM__")
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.chunked(3).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rowItems.forEach { (label, url) ->
                        val isCustomBtn = url == "__CUSTOM__"
                        val selected = if (isCustomBtn) showCustom else (ui.brokerUrl == url && !showCustom)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.06f))
                                .border(
                                    0.75.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.12f),
                                    RoundedCornerShape(10.dp)
                                )
                                .clickable {
                                    if (isCustomBtn) {
                                        showCustom = true
                                    } else {
                                        showCustom = false
                                        act.setBroker(url)
                                    }
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) Color.White else Pal.Muted,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
        if (showCustom) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = customBroker,
                    onValueChange = { customBroker = it },
                    placeholder = { Text("wss://sunucu:8884/mqtt") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    modifier = Modifier.weight(1f)
                )
                AppButton("Uygula", { act.setBroker(customBroker) }, primary = false)
            }
        }
        Text(
            "Aktif kanal: ${SignalingClient.brokerLabel(ui.brokerUrl)} · Bağlantı kurulunca görüntü ve kontrol WebRTC P2P üzerinden akar.",
            fontSize = 11.sp,
            color = Pal.Muted
        )
    }
}

@Composable
private fun GoogleBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(Color.White)
            .border(1.dp, Color(0xFFE2E8F0), CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "G",
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Color(0xFF4285F4)
        )
    }
}

@Composable
private fun GoogleSignInPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White)
            .border(1.dp, Color(0xFFDADCE0), RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        GoogleBadge()
        Spacer(Modifier.width(10.dp))
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color(0xFF1F1F1F)
        )
    }
}

@Composable
private fun GmailAccountLoginForm(ui: UiState, act: Actions, helperText: String) {
    var passwordInput by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var manualEntry by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<String?>(null) }

    Text(helperText, fontSize = 11.sp, color = Pal.Muted)

    if (ui.pendingAccountEmail.isNotEmpty() && !manualEntry) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .border(0.75.dp, Color(0xFF4285F4).copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GoogleBadge()
            Column(modifier = Modifier.weight(1f)) {
                Text("Seçili Google Hesabı", fontSize = 10.sp, color = Pal.Muted)
                Text(
                    text = ui.pendingAccountEmail,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Pal.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = "Değiştir",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Pal.Accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { act.signInWithGmail() }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }
    } else {
        GoogleSignInPillButton(
            text = "Google ile Hesap Seç",
            onClick = {
                manualEntry = false
                validationError = null
                act.signInWithGmail()
            }
        )
        Text(
            text = if (manualEntry) "Hesap seçiciye dön" else "veya Gmail adresini elle yaz",
            fontSize = 11.sp,
            color = Pal.Accent,
            modifier = Modifier.clickable {
                manualEntry = !manualEntry
                validationError = null
            }
        )
        if (manualEntry) {
            OutlinedTextField(
                value = ui.pendingAccountEmail,
                onValueChange = {
                    ui.pendingAccountEmail = it
                    validationError = null
                },
                label = { Text("Gmail Adresi") },
                placeholder = { Text("ornek@gmail.com") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    OutlinedTextField(
        value = passwordInput,
        onValueChange = {
            passwordInput = it
            validationError = null
        },
        label = { Text("Hesap Şifresi (en az 6 karakter)") },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            IconButton(onClick = { showPassword = !showPassword }) {
                Icon(
                    imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                    contentDescription = if (showPassword) "Gizle" else "Göster",
                    tint = Pal.Muted
                )
            }
        },
        modifier = Modifier.fillMaxWidth()
    )

    validationError?.let { err ->
        Text(err, fontSize = 11.sp, color = Pal.Red)
    }

    AppButton(
        text = "Giriş Yap",
        onClick = {
            val email = ui.pendingAccountEmail.trim()
            val pass = passwordInput.trim()
            when {
                !email.contains("@") || !email.contains(".") ->
                    validationError = "Önce Google hesabınızı seçin veya geçerli bir Gmail girin."
                pass.length < 6 ->
                    validationError = "Hesap şifresi en az 6 karakter olmalıdır."
                else -> {
                    validationError = null
                    act.signInAccount(email, pass)
                    if (ui.accountEmail.isNotEmpty()) passwordInput = ""
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
        icon = Icons.Rounded.Lock
    )
}

@Composable
private fun GmailAccountControllerPanel(ui: UiState, act: Actions) {
    val isConnectedOrWaiting = ui.roomActive || ui.peerConnected

    Panel("Gmail ile Sunucularım") {
        if (ui.accountEmail.isEmpty()) {
            GmailAccountLoginForm(
                ui = ui,
                act = act,
                helperText = "Server ve Kontrol cihazlarında aynı Gmail ve aynı Hesap Şifresi ile giriş yapın. Şifre olmadan kimse cihazlarınızı göremez."
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.AccountCircle, contentDescription = null, tint = Pal.Green, modifier = Modifier.size(18.dp))
                    Text(
                        text = ui.accountEmail,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Pal.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { act.refreshDiscoveredServers() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Yenile", tint = Pal.Text)
                    }
                    IconButton(onClick = { act.signOutGmail() }) {
                        Icon(Icons.Rounded.Logout, contentDescription = "Çıkış", tint = Pal.Muted)
                    }
                }
            }

            if (ui.directoryStatus.isNotEmpty()) {
                Pill(
                    text = ui.directoryStatus,
                    color = if (ui.directoryStatus.contains("aktif", ignoreCase = true)) Pal.Green else Pal.Amber,
                    showDot = true
                )
            }
            if (ui.discoveredServers.isEmpty()) {
                Text(
                    "Bu Gmail hesabında henüz aktif server bulunamadı. Her iki cihazda da aynı Gmail ve aynı Hesap Şifresi ile giriş yapıp Server'ı başlatın.",
                    fontSize = 12.sp,
                    color = Pal.Muted
                )
            } else {
                var editingServer by remember { mutableStateOf<DiscoveredServer?>(null) }
                var editNameText by remember { mutableStateOf("") }
                var deletingServer by remember { mutableStateOf<DiscoveredServer?>(null) }

                editingServer?.let { srv ->
                    AlertDialog(
                        onDismissRequest = { editingServer = null },
                        title = { Text("Cihaz Adını Düzenle") },
                        text = {
                            OutlinedTextField(
                                value = editNameText,
                                onValueChange = { editNameText = it },
                                label = { Text("Yeni cihaz adı") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                if (editNameText.trim().isNotEmpty()) {
                                    act.renameDiscoveredServer(srv, editNameText)
                                }
                                editingServer = null
                            }) { Text("Kaydet") }
                        },
                        dismissButton = {
                            TextButton(onClick = { editingServer = null }) { Text("İptal") }
                        }
                    )
                }

                deletingServer?.let { srv ->
                    AlertDialog(
                        onDismissRequest = { deletingServer = null },
                        title = { Text("Cihazı Kalıcı Olarak Sil") },
                        text = { Text("'${srv.serverName}' cihazını Gmail listesinden ve kayıtlı cihazlardan kaldırmak istiyor musunuz?") },
                        confirmButton = {
                            TextButton(onClick = {
                                act.deleteDiscoveredServer(srv)
                                deletingServer = null
                            }) { Text("Sil", color = Pal.Red) }
                        },
                        dismissButton = {
                            TextButton(onClick = { deletingServer = null }) { Text("İptal") }
                        }
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ui.discoveredServers.forEach { srv ->
                        val cleanPin = srv.pin.filter { !it.isWhitespace() }
                        val thisActive = isConnectedOrWaiting &&
                            ui.pinInput.filter { !it.isWhitespace() } == cleanPin
                        val statusLabel = when {
                            thisActive && ui.peerConnected -> "Bağlı"
                            thisActive -> "Bağlanıyor..."
                            srv.online -> "Çevrimiçi"
                            else -> "Çevrimdışı"
                        }
                        val statusColor = when {
                            (thisActive && ui.peerConnected) || srv.online -> Pal.Green
                            thisActive -> Pal.Amber
                            else -> Pal.Muted
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (thisActive) Pal.Accent.copy(alpha = 0.14f)
                                    else Color.White.copy(alpha = 0.06f)
                                )
                                .border(
                                    width = if (thisActive) 1.dp else 0.75.dp,
                                    color = if (thisActive) Pal.Accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable {
                                    if (thisActive && ui.peerConnected) {
                                        act.openSessionTab()
                                    } else {
                                        act.connectToServer(srv)
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 12.dp)
                        ) {
                            Icon(
                                Icons.Rounded.PhoneAndroid,
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(22.dp)
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = srv.serverName,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Pal.Text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Pill(statusLabel, statusColor, showDot = true)
                                }
                                val modelPart = srv.deviceModel.ifBlank { "Android" }
                                val chPart = SignalingClient.brokerLabel(srv.brokerUrl)
                                val seenPart = if (!srv.online && srv.updatedAt > 0L) {
                                    " · ${formatLastSeen(srv.updatedAt)}"
                                } else ""
                                Text(
                                    text = "$modelPart · $chPart$seenPart",
                                    fontSize = 11.sp,
                                    color = Pal.Muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (!srv.online && !thisActive) {
                                    IconButton(
                                        onClick = { act.wakeDiscoveredServer(srv) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.PowerSettingsNew,
                                            contentDescription = "Uyandır",
                                            tint = Pal.Amber,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        editNameText = srv.serverName
                                        editingServer = srv
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Edit,
                                        contentDescription = "Düzenle",
                                        tint = Pal.Text,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { deletingServer = srv },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "Sil",
                                        tint = Pal.Muted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                if (thisActive) {
                                    AppButton(
                                        text = if (ui.peerConnected) "Kontrol" else "Kes",
                                        onClick = {
                                            if (ui.peerConnected) act.openSessionTab() else act.disconnect()
                                        },
                                        container = if (ui.peerConnected) Pal.Green.copy(alpha = 0.88f) else Pal.Red.copy(alpha = 0.88f)
                                    )
                                } else {
                                    AppButton(
                                        text = "Bağlan",
                                        onClick = { act.connectToServer(srv) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ControllerConnect(ui: UiState, act: Actions) {
    val clipboard = LocalClipboardManager.current
    var deviceName by remember { mutableStateOf("") }
    val isConnectedOrWaiting = ui.roomActive || ui.peerConnected
    val masked = ui.hidePinOnScreen && !ui.pinRevealed

    GmailAccountControllerPanel(ui, act)

    Panel("Hızlı Eşleşme (QR / Kod)") {
        AppButton(
            text = "QR Kodu Tara",
            onClick = { act.scanQr() },
            modifier = Modifier.fillMaxWidth(),
            icon = Icons.Rounded.QrCodeScanner
        )
        OutlinedTextField(
            value = ui.pinInput,
            onValueChange = { ui.pinInput = it },
            label = { Text("20 karakterli güvenlik kodu") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            visualTransformation = if (masked) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton(
                text = "Yapıştır",
                onClick = { clipboard.getText()?.text?.let { ui.pinInput = it } },
                modifier = Modifier.weight(0.9f),
                primary = false,
                icon = Icons.Rounded.ContentPaste
            )
            AppButton(
                text = if (isConnectedOrWaiting) "Bağlantıyı Kes" else "Bağlan",
                onClick = {
                    if (isConnectedOrWaiting) act.disconnect() else act.connectController(ui.pinInput)
                },
                modifier = Modifier.weight(1.1f),
                container = if (isConnectedOrWaiting) Pal.Red.copy(alpha = 0.88f) else null,
                icon = if (isConnectedOrWaiting) Icons.Rounded.LinkOff else Icons.Rounded.Link
            )
        }
        if (ui.roomActive && !ui.peerConnected) {
            AppButton(
                text = "Yeniden Bağlan",
                onClick = { act.reconnectNow() },
                modifier = Modifier.fillMaxWidth(),
                primary = false,
                icon = Icons.Rounded.Refresh
            )
        }
    }

    Panel("Kayıtlı Cihazlar") {
        if (ui.pinInput.trim().length >= 8) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { deviceName = it },
                    placeholder = { Text("Cihaz adı (ör. Ev Telefonu)") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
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
            AppButton(
                text = if (ui.checkingSavedOnline) "Cihaz durumları kontrol ediliyor..." else "Çevrimiçi Durumunu Yenile",
                onClick = { act.checkSavedDevicesOnline() },
                modifier = Modifier.fillMaxWidth(),
                enabled = !ui.checkingSavedOnline,
                primary = false,
                icon = Icons.Rounded.Refresh
            )
            ui.savedDevices.forEach { dev ->
                val thisActive = isConnectedOrWaiting && ui.pinInput.filter { !it.isWhitespace() } == dev.pin.filter { !it.isWhitespace() }
                val cleanDevPin = dev.pin.filter { !it.isWhitespace() }
                val onlineState = if (ui.savedOnlineMap.containsKey(cleanDevPin)) ui.savedOnlineMap[cleanDevPin] else false
                val statusLabel = when {
                    thisActive && ui.peerConnected -> "Bağlı"
                    ui.savedOnlineMap.containsKey(cleanDevPin) && onlineState == null -> "Kontrol..."
                    onlineState == true -> "Çevrimiçi"
                    else -> "Çevrimdışı"
                }
                val statusColor = when {
                    (thisActive && ui.peerConnected) || onlineState == true -> Pal.Green
                    ui.savedOnlineMap.containsKey(cleanDevPin) && onlineState == null -> Pal.Amber
                    else -> Pal.Muted
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
                        .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(dev.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
                            Pill(statusLabel, statusColor, showDot = true)
                        }
                        val pinTxt = if (masked) "••••-••••-••••-••••-••••" else dev.pin
                        val chTxt = if (dev.brokerUrl.isNotEmpty()) " · ${SignalingClient.brokerLabel(dev.brokerUrl)}" else ""
                        Text(
                            pinTxt + chTxt,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = Pal.Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    AppButton(
                        text = if (thisActive) "Kes" else "Bağlan",
                        onClick = {
                            if (thisActive) {
                                act.disconnect()
                            } else {
                                ui.pinInput = dev.pin
                                act.connectController(dev.pin)
                            }
                        },
                        container = if (thisActive) Pal.Red.copy(alpha = 0.88f) else null
                    )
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
    val qrPayload = remember(ui.pin, ui.brokerUrl) { "DL1|${ui.pin}|${ui.brokerUrl}" }
    val qr = remember(qrPayload) { QrUtils.generateQrBitmap(qrPayload, 420) }
    val isConnectedOrWaiting = ui.roomActive || ui.peerConnected
    val masked = ui.hidePinOnScreen && !ui.pinRevealed
    var nameInput by remember(ui.serverName) { mutableStateOf(ui.serverName) }

    Panel("Gmail Hesabı ve Server Adı") {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = nameInput,
                onValueChange = { nameInput = it },
                label = { Text("Server Adı (ör. Ev Telefonu)") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
            AppButton("Kaydet", { act.saveServerName(nameInput) }, primary = false)
        }
        if (ui.accountEmail.isEmpty()) {
            GmailAccountLoginForm(
                ui = ui,
                act = act,
                helperText = "Kontrol cihazıyla aynı Gmail ve aynı Hesap Şifresi ile giriş yapın. Şifre olmadan cihazınız görünmez."
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.AccountCircle, contentDescription = null, tint = Pal.Green, modifier = Modifier.size(18.dp))
                    Text(
                        text = ui.accountEmail,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Pal.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { act.signOutGmail() }) {
                    Icon(Icons.Rounded.Logout, contentDescription = "Çıkış", tint = Pal.Muted)
                }
            }
            val serverDirText = when {
                ui.directoryStatus.isNotEmpty() -> ui.directoryStatus
                ui.roomActive -> "Dizin bağlanıyor: ${ui.serverName}..."
                else -> "Giriş Yapıldı · Server başlatılınca görünecek"
            }
            val serverDirColor = when {
                ui.directoryStatus.contains("Yayında", ignoreCase = true) -> Pal.Green
                ui.directoryStatus.contains("hata", ignoreCase = true) -> Pal.Red
                ui.roomActive -> Pal.Amber
                else -> Pal.Accent
            }
            Pill(
                text = serverDirText,
                color = serverDirColor,
                showDot = true
            )
        }
    }

    Panel("Server Eşleşme") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Pill(
                text = if (ui.peerConnected) "Kontrol Bağlı" else if (ui.roomActive) "Hazır · Bekleniyor" else "Kapalı",
                color = if (ui.peerConnected) Pal.Green else if (ui.roomActive) Pal.Accent else Pal.Muted,
                showDot = true
            )
            Pill(
                text = when {
                    !ui.a11yOn -> "Erişilebilirlik Kapalı"
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> "Yedek Mod Hazır"
                    else -> "Kontrol Hazır"
                },
                color = if (ui.a11yOn) Pal.Green else Pal.Amber,
                showDot = true
            )
        }
        if (!ui.batteryOptIgnored) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Pal.Amber.copy(alpha = 0.14f))
                    .border(0.75.dp, Pal.Amber.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    .clickable { act.requestBatteryOptimizationExemption() }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Server'ın hep hazır kalması için pil kısıtlamasını kaldırın",
                    fontSize = 11.sp,
                    color = Pal.Text,
                    modifier = Modifier.weight(1f)
                )
                Pill("İzin Ver", Pal.Amber)
            }
        }
        if (masked) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(14.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Rounded.VisibilityOff, contentDescription = null, tint = Pal.Muted, modifier = Modifier.size(32.dp))
                Text("QR Kod ve Güvenlik Kodu Gizli", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
                AppButton(
                    text = "Kodu Göster",
                    onClick = { ui.pinRevealed = true },
                    primary = false,
                    icon = Icons.Rounded.Visibility
                )
            }
        } else {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (qr != null) {
                    Image(
                        bitmap = qr.asImageBitmap(),
                        contentDescription = "Eşleşme QR kodu",
                        modifier = Modifier
                            .size(160.dp)
                            .background(Color.White, RoundedCornerShape(16.dp))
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
                            .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(8.dp))
                            .border(0.75.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(8.dp))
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
            if (ui.hidePinOnScreen) {
                AppButton(
                    text = "Kodu Gizle",
                    onClick = { ui.pinRevealed = false },
                    modifier = Modifier.fillMaxWidth(),
                    primary = false,
                    icon = Icons.Rounded.VisibilityOff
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
                onClick = { act.regeneratePin() },
                modifier = Modifier.weight(1f),
                primary = false,
                icon = Icons.Rounded.Refresh
            )
            AppButton(
                text = "Zil",
                onClick = { act.stopRing() },
                modifier = Modifier.weight(0.7f),
                primary = false,
                icon = Icons.Rounded.NotificationsOff
            )
        }
    }

    AppButton(
        text = if (isConnectedOrWaiting) "Bağlantıyı Kes" else "Server'ı Başlat",
        onClick = { if (isConnectedOrWaiting) act.disconnect() else act.startTarget() },
        modifier = Modifier.fillMaxWidth(),
        container = if (isConnectedOrWaiting) Pal.Red.copy(alpha = 0.88f) else null,
        icon = if (isConnectedOrWaiting) Icons.Rounded.LinkOff else Icons.Rounded.PlayArrow
    )
}

private fun formatLastSeen(updatedAt: Long): String {
    if (updatedAt <= 0L) return ""
    val diffSec = ((System.currentTimeMillis() - updatedAt) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "Az önce"
        diffSec < 3600L -> "${diffSec / 60L} dk önce"
        diffSec < 86_400L -> "${diffSec / 3600L} sa önce"
        else -> "${diffSec / 86_400L} gün önce"
    }
}
