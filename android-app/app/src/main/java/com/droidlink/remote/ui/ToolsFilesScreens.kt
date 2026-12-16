package com.droidlink.remote.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.viewinterop.AndroidView
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ToolsScreen(ui: UiState, act: Actions) {
    var clip by remember { mutableStateOf("") }
    var chatInput by remember { mutableStateOf("") }
    var appQuery by remember { mutableStateOf("") }
    val localClipboard = LocalClipboardManager.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (ui.role == "controller") {
            Panel("Canlı Kamera ve Fotoğraf") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton(
                        text = if (ui.camStreaming && !ui.camFront) "Canlı Arka (Açık)" else "Canlı Arka",
                        onClick = { act.startCamStream(false) },
                        modifier = Modifier.weight(1f),
                        primary = ui.camStreaming && !ui.camFront,
                        icon = Icons.Rounded.Videocam
                    )
                    AppButton(
                        text = if (ui.camStreaming && ui.camFront) "Canlı Ön (Açık)" else "Canlı Ön",
                        onClick = { act.startCamStream(true) },
                        modifier = Modifier.weight(1f),
                        primary = ui.camStreaming && ui.camFront,
                        icon = Icons.Rounded.Cameraswitch
                    )
                }
                if (ui.camStreaming) {
                    AppButton(
                        text = "Canlı Kamerayı Durdur",
                        onClick = { act.stopCamStream() },
                        modifier = Modifier.fillMaxWidth(),
                        container = Pal.Red.copy(alpha = 0.85f),
                        icon = Icons.Rounded.Stop
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton(
                            text = "Arka Kare",
                            onClick = { act.send("CAMERA_REQ") { put("lens", "BACK") } },
                            modifier = Modifier.weight(1f),
                            primary = false,
                            icon = Icons.Rounded.PhotoCamera
                        )
                        AppButton(
                            text = "Ön Kare",
                            onClick = { act.send("CAMERA_REQ") { put("lens", "FRONT") } },
                            modifier = Modifier.weight(1f),
                            primary = false,
                            icon = Icons.Rounded.PhotoCamera
                        )
                    }
                }
                if (ui.camStreaming && ui.rtcVideoActive) {
                    val eglCtx = SessionHolder.signalingClient?.getEglContext()
                    if (eglCtx != null) {
                        key(eglCtx) {
                            var camRenderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
                            DisposableEffect(eglCtx) {
                                onDispose {
                                    camRenderer?.let { r ->
                                        SessionHolder.signalingClient?.detachRemoteRenderer(r)
                                        try { r.release() } catch (_: Exception) {}
                                    }
                                    camRenderer = null
                                }
                            }
                            val camRatio = if (ui.rtcVideoWidth > 0 && ui.rtcVideoHeight > 0) {
                                (ui.rtcVideoWidth.toFloat() / ui.rtcVideoHeight.toFloat()).coerceIn(0.5f, 2f)
                            } else 4f / 3f
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(camRatio)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.Black),
                                contentAlignment = Alignment.Center
                            ) {
                                AndroidView(
                                    factory = { ctx ->
                                        SurfaceViewRenderer(ctx).apply {
                                            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                                            setEnableHardwareScaler(true)
                                            camRenderer = this
                                            init(eglCtx, null)
                                            SessionHolder.signalingClient?.attachRemoteRenderer(this)
                                        }
                                    },
                                    update = { view ->
                                        camRenderer = view
                                        SessionHolder.signalingClient?.attachRemoteRenderer(view)
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }
                } else {
                    val cam = ui.camPhoto
                    if (cam != null) {
                        val ratio = if (cam.height > 0) (cam.width.toFloat() / cam.height.toFloat()).coerceIn(0.5f, 2f) else 4f / 3f
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(ratio)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = cam.asImageBitmap(),
                                contentDescription = "Hedef kamera görüntüsü",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        if (!ui.camStreaming) {
                            AppButton("Önizlemeyi Kapat", { ui.camPhoto = null }, Modifier.fillMaxWidth(), primary = false)
                        }
                    }
                }
            }

            Panel("Uygulama Başlatıcı") {
                AppButton(
                    text = if (ui.apps.isEmpty()) "Yüklü Uygulamaları Getir" else "Listeyi Yenile (${ui.apps.size})",
                    onClick = { act.requestAppList() },
                    modifier = Modifier.fillMaxWidth(),
                    primary = ui.apps.isEmpty(),
                    icon = Icons.Rounded.Apps
                )
                if (ui.apps.isNotEmpty()) {
                    OutlinedTextField(
                        value = appQuery,
                        onValueChange = { appQuery = it },
                        placeholder = { Text("Uygulama ara…") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    val filtered = remember(ui.apps, appQuery) {
                        val q = appQuery.trim().lowercase()
                        if (q.isEmpty()) ui.apps.take(12)
                        else ui.apps.filter { it.label.lowercase().contains(q) || it.pkg.lowercase().contains(q) }.take(15)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        filtered.forEach { app ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))
                                    .clickable { act.launchRemoteApp(app.pkg) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(app.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(app.pkg, fontSize = 10.sp, color = Pal.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Pill("Aç", Pal.Accent)
                            }
                        }
                    }
                }
            }

            Panel("Ses, Medya, Fener ve Hızlı Kontroller") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppButton("Ses -", { act.send("AUDIO_ACTION") { put("action", "VOL_DOWN") } }, Modifier.weight(1f), primary = false, icon = Icons.Rounded.VolumeDown)
                    AppButton("Sessiz", { act.send("AUDIO_ACTION") { put("action", "MUTE") } }, Modifier.weight(1f), primary = false, icon = Icons.Rounded.VolumeOff)
                    AppButton("Ses +", { act.send("AUDIO_ACTION") { put("action", "VOL_UP") } }, Modifier.weight(1f), primary = false, icon = Icons.Rounded.VolumeUp)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AppButton("Önceki", { act.send("AUDIO_ACTION") { put("action", "MEDIA_PREV") } }, Modifier.weight(1f), primary = false, icon = Icons.Rounded.SkipPrevious)
                    AppButton("Oynat", { act.send("AUDIO_ACTION") { put("action", "MEDIA_PLAY_PAUSE") } }, Modifier.weight(1f), primary = false, icon = Icons.Rounded.PlayArrow)
                    AppButton("Sonraki", { act.send("AUDIO_ACTION") { put("action", "MEDIA_NEXT") } }, Modifier.weight(1f), primary = false, icon = Icons.Rounded.SkipNext)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton(
                        text = if (ui.torchOn) "Feneri Kapat" else "Feneri Aç",
                        onClick = { act.toggleTorch() },
                        modifier = Modifier.weight(1f),
                        primary = ui.torchOn,
                        icon = Icons.Rounded.FlashlightOn
                    )
                    AppButton("Zil Çaldır", { act.send("RING_ALARM") }, Modifier.weight(1f), primary = false, icon = Icons.Rounded.NotificationsActive)
                }
            }

            Panel("Cihaz Durumu") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TelemetryTile(
                        label = "Pil & Isı",
                        value = ui.battery?.let { "%$it" + if (ui.charging) " ⚡" else "" } ?: "—",
                        sub = ui.tempC?.let { String.format(java.util.Locale.getDefault(), "%.1f°C", it) } ?: "Sıcaklık —",
                        fraction = (ui.battery ?: 0) / 100f,
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryTile(
                        label = "Boş RAM",
                        value = ui.ramFreeMb?.let { "$it MB" } ?: "—",
                        sub = "Kullanılabilir bellek",
                        fraction = ((ui.ramFreeMb ?: 0L).coerceIn(0L, 4096L) / 4096f),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TelemetryTile(
                        label = "Depolama",
                        value = ui.storageFreeGb?.let { String.format(java.util.Locale.getDefault(), "%.1f GB", it) } ?: "—",
                        sub = "Boş alan",
                        fraction = ((ui.storageFreeGb ?: 0f).coerceIn(0f, 128f) / 128f),
                        modifier = Modifier.weight(1f)
                    )
                    TelemetryTile(
                        label = "Ağ & Ping",
                        value = ui.netType ?: "—",
                        sub = ui.latencyMs?.let { "$it ms gecikme" } ?: "Gecikme —",
                        fraction = if (ui.latencyMs != null) (1f - (ui.latencyMs!! / 400f)).coerceIn(0.15f, 1f) else 0f,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Panel("Bildirim Yansıtma") {
                if (ui.notifications.isEmpty()) {
                    Text("Henüz yansıtılan bildirim yok. Hedef cihazda Bildirim Yansıtma iznini açın.", fontSize = 12.sp, color = Pal.Muted)
                } else {
                    ui.notifications.take(8).forEach { n ->
                        Column(modifier = Modifier.fillMaxWidth().background(Pal.CardElevated, RoundedCornerShape(12.dp)).padding(10.dp)) {
                            Text("${n.app} · ${n.time}", fontSize = 11.sp, color = Pal.Accent)
                            if (n.title.isNotEmpty()) Text(n.title, fontSize = 13.sp, color = Pal.Text)
                            if (n.text.isNotEmpty()) Text(n.text, fontSize = 12.sp, color = Pal.Muted)
                        }
                    }
                    AppButton("Bildirimleri Temizle", { ui.notifications.clear() }, Modifier.fillMaxWidth(), primary = false)
                }
            }

            Panel("Çift Yönlü Pano") {
                OutlinedTextField(
                    value = clip,
                    onValueChange = { clip = it },
                    placeholder = { Text("Hedef panoya metin…") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("Panoya Gönder", {
                        val t = clip
                        if (t.isNotEmpty()) {
                            act.send("CLIPBOARD_SET") { put("text", t) }
                            ui.status = "Pano gönderildi"
                        }
                    }, Modifier.weight(1f), icon = Icons.Rounded.Send)
                    AppButton("Hedef Panoyu Al", { act.requestRemoteClipboard() }, Modifier.weight(1f), primary = false, icon = Icons.Rounded.ContentCopy)
                }
                val rClip = ui.remoteClipboard
                if (!rClip.isNullOrEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
                            .padding(10.dp)
                    ) {
                        Text(rClip, fontSize = 12.sp, color = Pal.Text, modifier = Modifier.weight(1f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                        AppButton("Kopyala", {
                            localClipboard.setText(AnnotatedString(rClip))
                            ui.status = "Hedef pano kopyalandı"
                        }, primary = false)
                    }
                }
            }
        }

        Panel("Sohbet") {
            if (ui.chat.isEmpty()) {
                Text("Henüz mesaj yok", fontSize = 12.sp, color = Pal.Muted)
            } else {
                ui.chat.takeLast(20).forEach { line ->
                    Text(
                        text = (if (line.mine) "Ben: " else "Karşı: ") + line.text,
                        fontSize = 13.sp,
                        color = if (line.mine) Pal.Accent else Pal.Green
                    )
                }
                AppButton("Sohbeti Temizle", { ui.chat.clear() }, Modifier.fillMaxWidth(), primary = false)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = chatInput,
                    onValueChange = { chatInput = it },
                    placeholder = { Text("Mesaj yaz…") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                )
                AppButton("Gönder", {
                    val t = chatInput
                    if (t.isNotEmpty()) {
                        ui.chat.add(ChatLine(true, t))
                        act.send("CHAT_MSG") { put("text", t) }
                        chatInput = ""
                    }
                }, icon = Icons.Rounded.Send)
            }
        }
    }
}

@Composable
fun FilesScreen(ui: UiState, act: Actions) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (ui.role == "controller") {
            Panel("Hedef Cihaza Dosya Gönder") {
                Text(
                    "Bu telefondan seçeceğiniz bir dosya hedefin Download klasörüne aktarılır (maks. 20 MB).",
                    fontSize = 12.sp,
                    color = Pal.Muted
                )
                AppButton(
                    text = ui.pushingFile?.let { "Gönderiliyor: $it" } ?: "Dosya Seç ve Gönder",
                    onClick = { if (ui.pushingFile == null) act.pushFile() },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = ui.pushingFile == null,
                    icon = Icons.Rounded.Upload
                )
                val pProg = ui.pushProgress
                if (ui.pushingFile != null && pProg != null) {
                    ProgressBar(pProg / 100f)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Aktarılıyor: %$pProg", fontSize = 11.sp, color = Pal.Accent)
                        AppButton(
                            text = "İptal",
                            onClick = { act.cancelPush() },
                            container = Pal.Red.copy(alpha = 0.85f),
                            icon = Icons.Rounded.Close
                        )
                    }
                }
            }

            Panel("Hedef Cihazdaki Paylaşılan Klasör") {
                var fileQuery by remember { mutableStateOf("") }
                var sortBySize by remember { mutableStateOf(false) }
                var renamingFile by remember { mutableStateOf<RemoteFile?>(null) }
                var renameText by remember { mutableStateOf("") }
                var deletingFile by remember { mutableStateOf<RemoteFile?>(null) }
                var installingApk by remember { mutableStateOf<RemoteFile?>(null) }

                renamingFile?.let { rf ->
                    AlertDialog(
                        onDismissRequest = { renamingFile = null },
                        title = { Text("Dosyayı Yeniden Adlandır") },
                        text = {
                            OutlinedTextField(
                                value = renameText,
                                onValueChange = { renameText = it },
                                label = { Text("Yeni dosya adı") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                if (renameText.trim().isNotEmpty()) act.renameRemoteFile(rf.name, renameText)
                                renamingFile = null
                            }) { Text("Kaydet") }
                        },
                        dismissButton = {
                            TextButton(onClick = { renamingFile = null }) { Text("İptal") }
                        }
                    )
                }

                deletingFile?.let { rf ->
                    AlertDialog(
                        onDismissRequest = { deletingFile = null },
                        title = { Text("Dosyayı Sil") },
                        text = { Text("'${rf.name}' dosyası hedef cihazdan kalıcı olarak silinecek.") },
                        confirmButton = {
                            TextButton(onClick = {
                                act.deleteRemoteFile(rf.name)
                                deletingFile = null
                            }) { Text("Sil", color = Pal.Red) }
                        },
                        dismissButton = {
                            TextButton(onClick = { deletingFile = null }) { Text("İptal") }
                        }
                    )
                }

                installingApk?.let { rf ->
                    AlertDialog(
                        onDismissRequest = { installingApk = null },
                        title = { Text("Uzaktan APK Kurulumu") },
                        text = { Text("'${rf.name}' dosyasını hedef cihazda kurmak için yöntem seçin.") },
                        confirmButton = {
                            TextButton(onClick = {
                                act.installRemoteApk(rf.name, silentRoot = true)
                                installingApk = null
                            }) { Text("Root Sessiz Kur") }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                act.installRemoteApk(rf.name, silentRoot = false)
                                installingApk = null
                            }) { Text("Normal Yükle") }
                        }
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("Dosyaları Listele", { act.send("FILE_LIST_REQ") }, Modifier.weight(1f), icon = Icons.Rounded.Folder)
                    AppButton(
                        text = if (sortBySize) "Boyut ↓" else "Ad A-Z",
                        onClick = { sortBySize = !sortBySize },
                        primary = false
                    )
                }
                if (ui.files.isNotEmpty()) {
                    OutlinedTextField(
                        value = fileQuery,
                        onValueChange = { fileQuery = it },
                        placeholder = { Text("Dosya ara…") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                val shownFiles = remember(ui.files, fileQuery, sortBySize) {
                    val q = fileQuery.trim().lowercase()
                    val filtered = if (q.isEmpty()) ui.files else ui.files.filter { it.name.lowercase().contains(q) }
                    if (sortBySize) filtered.sortedByDescending { it.size } else filtered.sortedBy { it.name.lowercase() }
                }
                if (shownFiles.isEmpty()) {
                    Text(
                        if (ui.files.isEmpty()) "Liste boş. Hedef cihazda bir klasör seçilmiş olmalı." else "Aramayla eşleşen dosya yok.",
                        fontSize = 12.sp,
                        color = Pal.Muted
                    )
                }
                shownFiles.forEach { f ->
                    FileRow(
                        ui = ui,
                        act = act,
                        f = f,
                        onRename = {
                            renameText = f.name
                            renamingFile = f
                        },
                        onDelete = { deletingFile = f },
                        onInstallApk = { installingApk = f }
                    )
                }
                Text(
                    "İndirilen dosyalar bu telefonun Download klasörüne kaydedilir. Sınır: 20 MB (akışlı aktarım).",
                    fontSize = 11.sp,
                    color = Pal.Muted
                )
            }
        } else {
            Panel("Paylaşılan Klasör") {
                Text(
                    "Karşı cihaz yalnızca seçtiğiniz klasördeki dosyaları görebilir ve indirebilir.",
                    fontSize = 12.sp,
                    color = Pal.Muted
                )
                Text("Seçili: ${ui.folderName ?: "yok"}", fontSize = 13.sp, color = Pal.Text)
                AppButton("Klasör Seç", { act.pickFolder() }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Folder)
                AppButton(
                    text = if (ui.allFilesAccess) "Tüm Dosyalara Erişim Açık" else "Tüm Dosyalara Erişim İzni Ver",
                    onClick = { if (!ui.allFilesAccess) act.requestAllFilesAccess() },
                    modifier = Modifier.fillMaxWidth(),
                    primary = false
                )
            }
        }
    }
}

@Composable
private fun FileRow(
    ui: UiState,
    act: Actions,
    f: RemoteFile,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onInstallApk: () -> Unit
) {
    val busy = ui.downloading == f.name
    val lower = f.name.lowercase()
    val isMedia = lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") ||
        lower.endsWith(".webp") || lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".webm")
    val isApk = lower.endsWith(".apk")
    val thumb = ui.fileThumbs[f.name]
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = f.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp))
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(f.name, fontSize = 13.sp, color = Pal.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (f.size > 0) formatSize(f.size) else "Boyut bilinmiyor", fontSize = 11.sp, color = Pal.Muted)
            }
            if (busy) {
                val inc = ui.incoming
                val statusTxt = when {
                    inc == null || inc.name != f.name -> "%0"
                    inc.expectedTotal > 0 -> "%${(inc.received * 100 / inc.expectedTotal).coerceIn(0, 100)}"
                    else -> "${inc.received} parça"
                }
                Pill(statusTxt, Pal.Amber)
                AppButton(
                    text = "İptal",
                    onClick = { act.cancelDownload() },
                    container = Pal.Red.copy(alpha = 0.85f),
                    icon = Icons.Rounded.Close
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (isMedia && thumb == null) {
                        IconButton(onClick = { act.requestFileThumb(f) }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.Image, contentDescription = "Önizle", tint = Pal.Accent, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (isApk) {
                        IconButton(onClick = onInstallApk, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.InstallMobile, contentDescription = "APK Kur", tint = Pal.Green, modifier = Modifier.size(18.dp))
                        }
                    }
                    IconButton(onClick = onRename, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Yeniden Adlandır", tint = Pal.Text, modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Sil", tint = Pal.Muted, modifier = Modifier.size(17.dp))
                    }
                    AppButton("İndir", { act.download(f) }, primary = false, icon = Icons.Rounded.Download)
                }
            }
        }
        if (busy) {
            val inc = ui.incoming
            val frac = when {
                inc == null || inc.name != f.name -> 0f
                inc.expectedTotal > 0 -> inc.received.toFloat() / inc.expectedTotal
                else -> 0.5f
            }
            ProgressBar(frac)
        }
    }
}

@Composable
private fun TelemetryTile(
    label: String,
    value: String,
    sub: String,
    fraction: Float,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(Color.White.copy(alpha = 0.06f), RoundedCornerShape(14.dp))
            .border(0.75.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(label, fontSize = 11.sp, color = Pal.Muted)
        Text(value, fontSize = 16.sp, color = Pal.Text)
        ProgressBar(fraction)
        Text(sub, fontSize = 10.sp, color = Pal.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
