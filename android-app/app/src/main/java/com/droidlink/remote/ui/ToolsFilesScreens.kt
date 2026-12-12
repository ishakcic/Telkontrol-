package com.droidlink.remote.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Videocam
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ToolsScreen(ui: UiState, act: Actions) {
    var clip by remember { mutableStateOf("") }
    var chatInput by remember { mutableStateOf("") }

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

            Panel("Cihaz Durumu") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(
                        text = ui.battery?.let { "%$it" + if (ui.charging) " Şarj" else "" } ?: "Pil: —",
                        color = Pal.Accent
                    )
                    Pill(
                        text = ui.tempC?.let { String.format(java.util.Locale.getDefault(), "%.1f°C", it) } ?: "Isı: —",
                        color = Pal.Amber
                    )
                    Pill(text = ui.netType ?: "Ağ: —", color = Pal.Accent)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(
                        text = ui.ramFreeMb?.let { "Boş RAM: $it MB" } ?: "RAM: —",
                        color = Pal.Muted
                    )
                    Pill(
                        text = ui.storageFreeGb?.let { String.format(java.util.Locale.getDefault(), "Alan: %.1f GB", it) } ?: "Alan: —",
                        color = Pal.Muted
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

            Panel("Panoya Gönder ve Zil") {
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
                    AppButton("Zil Çaldır", { act.send("RING_ALARM") }, Modifier.weight(1f), primary = false, icon = Icons.Rounded.NotificationsActive)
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
            Panel("Hedef Cihazdaki Paylaşılan Klasör") {
                AppButton("Dosyaları Listele", { act.send("FILE_LIST_REQ") }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Folder)
                if (ui.files.isEmpty()) {
                    Text(
                        "Liste boş. Hedef cihazda bir klasör seçilmiş olmalı.",
                        fontSize = 12.sp,
                        color = Pal.Muted
                    )
                }
                ui.files.forEach { f -> FileRow(ui, act, f) }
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
private fun FileRow(ui: UiState, act: Actions, f: RemoteFile) {
    val busy = ui.downloading == f.name
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(f.name, fontSize = 13.sp, color = Pal.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(formatSize(f.size), fontSize = 11.sp, color = Pal.Muted)
            }
            if (busy) {
                val inc = ui.incoming
                val pct = if (inc != null && inc.name == f.name) inc.received * 100 / inc.total else 0
                Pill("%$pct", Pal.Amber)
            } else {
                AppButton("İndir", { act.download(f) }, primary = false, icon = Icons.Rounded.Download)
            }
        }
        if (busy) {
            val inc = ui.incoming
            val frac = if (inc != null && inc.name == f.name) inc.received.toFloat() / inc.total else 0f
            ProgressBar(frac)
        }
    }
}
