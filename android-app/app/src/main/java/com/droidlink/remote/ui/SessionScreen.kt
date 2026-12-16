package com.droidlink.remote.ui

import android.app.Activity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Send
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsControllerCompat
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer
import java.util.Locale
import kotlin.math.hypot

@Composable
fun SessionScreen(ui: UiState, act: Actions) {
    if (ui.role != "controller") {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Panel("Server Canlı Durum") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Bağlantı Türü", fontSize = 13.sp, color = Pal.Muted)
                    Pill(
                        text = if (ui.rtcConnected) "WebRTC P2P (Aktif)" else "Sinyalleşme (WSS)",
                        color = if (ui.rtcConnected) Pal.Green else Pal.Accent,
                        showDot = true
                    )
                }
                val rVer = ui.remoteAppVersion
                if (!rVer.isNullOrEmpty() && rVer != ui.appVersion) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Kontrol Sürümü", fontSize = 13.sp, color = Pal.Muted)
                        Pill("v$rVer (Güncelleme Önerilir)", Pal.Amber)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Bağlantı", fontSize = 13.sp, color = Pal.Muted)
                    Pill(
                        text = if (ui.peerConnected) "Kontrol Bağlı" else if (ui.roomActive) "Kontrol Bekleniyor" else "Kapalı",
                        color = if (ui.peerConnected) Pal.Green else if (ui.roomActive) Pal.Accent else Pal.Muted,
                        showDot = true
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Erişilebilirlik Kontrolü", fontSize = 13.sp, color = Pal.Muted)
                    Pill(
                        text = if (ui.a11yOn) "Açık" else "Kapalı",
                        color = if (ui.a11yOn) Pal.Green else Pal.Amber,
                        showDot = true
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Tam FPS Ekran Yayını", fontSize = 13.sp, color = Pal.Muted)
                    Pill(
                        text = if (ui.sharing) "Aktif" else "Yedek Mod",
                        color = if (ui.sharing) Pal.Green else Pal.Amber,
                        showDot = true
                    )
                }
                AppButton(
                    text = if (ui.sharing) "Ekran Paylaşımını Durdur" else "Tam FPS Ekran Paylaşımını Başlat",
                    onClick = { if (ui.sharing) act.stopScreenShare() else act.requestScreenShare() },
                    modifier = Modifier.fillMaxWidth(),
                    container = if (ui.sharing) Pal.Red.copy(alpha = 0.85f) else null,
                    icon = Icons.Rounded.Cast
                )
            }
        }
        return
    }
    val bmp = ui.frame
    val frameRatio = when {
        ui.rtcVideoActive && ui.rtcVideoWidth > 0 && ui.rtcVideoHeight > 0 ->
            (ui.rtcVideoWidth.toFloat() / ui.rtcVideoHeight.toFloat()).coerceIn(0.40f, 2.3f)
        bmp != null && bmp.height > 0 ->
            (bmp.width.toFloat() / bmp.height.toFloat()).coerceIn(0.40f, 2.3f)
        else -> 9f / 19.5f
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        HudRow(ui)
        ModeToggleRow(ui)
        val fullFpsActive = ui.quality == "HIGH" && ui.controlEnabled && ui.streamMode == "LIVE"
        AppButton(
            text = if (fullFpsActive) "Tam FPS Kontrol Aktif (60 FPS)" else "Tam FPS Kontrol",
            onClick = { act.activateFullFpsControl() },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            container = if (fullFpsActive) Pal.Green.copy(alpha = 0.88f) else null,
            icon = Icons.Rounded.Speed
        )
        Box(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            LiveMirror(
                ui, act,
                Modifier
                    .then(
                        if (frameRatio >= 1f) Modifier.fillMaxWidth().aspectRatio(frameRatio)
                        else Modifier.fillMaxHeight().aspectRatio(frameRatio)
                    )
                    .clip(RoundedCornerShape(18.dp))
                    .border(
                        width = if (ui.controlEnabled) 1.5.dp else 0.75.dp,
                        color = if (ui.controlEnabled) Pal.Green.copy(alpha = 0.75f) else Pal.Line,
                        shape = RoundedCornerShape(18.dp)
                    )
            )
        }
        val qualityCycle = listOf("AUTO" to "Oto", "LOW" to "Düşük", "MEDIUM" to "Denge", "HIGH" to "Akıcı")
        val qIdx = qualityCycle.indexOfFirst { it.first == ui.quality }.coerceAtLeast(0)
        val qLabel = qualityCycle[qIdx].second
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
        ) {
            AppButton(
                text = qLabel,
                onClick = {
                    val nextCode = qualityCycle[(qIdx + 1) % qualityCycle.size].first
                    act.setQuality(nextCode)
                },
                modifier = Modifier.weight(1.4f),
                primary = true,
                icon = Icons.Rounded.HighQuality
            )
            if (ui.streamMode != "LIVE") {
                SessionActionIconBtn(
                    icon = Icons.Rounded.Cast,
                    desc = "Yayını Başlat",
                    active = false,
                    activeColor = Pal.Accent,
                    modifier = Modifier.weight(1f),
                    onClick = { act.send("SCREEN_SHARE_START_REQ") }
                )
            }
            SessionActionIconBtn(
                icon = if (ui.remoteAudioListening) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff,
                desc = "Ortam Dinleme",
                active = ui.remoteAudioListening,
                activeColor = Pal.Accent,
                modifier = Modifier.weight(1f),
                onClick = { act.toggleRemoteAudioListen() }
            )
            SessionActionIconBtn(
                icon = if (ui.micPttActive) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                desc = "Bas-Konuş Mikrofon",
                active = ui.micPttActive,
                activeColor = Pal.Green,
                modifier = Modifier.weight(1f),
                onClick = { act.setPttActive(!ui.micPttActive) }
            )
            if (ui.rtcVideoActive || ui.frame != null) {
                SessionActionIconBtn(
                    icon = Icons.Rounded.CameraAlt,
                    desc = "Ekran Kaydet",
                    active = false,
                    activeColor = Pal.Accent,
                    modifier = Modifier.weight(1f),
                    onClick = { act.saveCurrentFrame() }
                )
            }
            SessionActionIconBtn(
                icon = Icons.Rounded.Fullscreen,
                desc = "Tam Ekran",
                active = false,
                activeColor = Pal.Accent,
                modifier = Modifier.weight(1f),
                onClick = { ui.fullscreen = true }
            )
        }
        if (ui.controlEnabled) {
            if (ui.keyboardOpen) KeyboardBar(act)
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
                    .background(Pal.Card, RoundedCornerShape(16.dp))
                    .border(0.75.dp, Pal.Line, RoundedCornerShape(16.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton({ act.send("SYSTEM_ACTION") { put("action", "BACK") } }, Modifier.weight(1f)) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "Geri", tint = Pal.Text)
                }
                IconButton({ act.send("SYSTEM_ACTION") { put("action", "HOME") } }, Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Home, contentDescription = "Ana Ekran", tint = Pal.Text)
                }
                IconButton({ act.send("SYSTEM_ACTION") { put("action", "RECENTS") } }, Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Apps, contentDescription = "Son Uygulamalar", tint = Pal.Text)
                }
                IconButton({ ui.keyboardOpen = !ui.keyboardOpen }, Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Keyboard, contentDescription = "Klavye", tint = if (ui.keyboardOpen) Pal.Accent else Pal.Text)
                }
                IconButton({ act.send("SYSTEM_ACTION") { put("action", "POWER_MENU") } }, Modifier.weight(1f)) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = "Güç Menüsü", tint = Pal.Accent)
                }
                IconButton({ act.send("SYSTEM_ACTION") { put("action", "LOCK") } }, Modifier.weight(1f)) {
                    Icon(Icons.Rounded.PowerSettingsNew, contentDescription = "Kilitle", tint = Pal.Red)
                }
            }
        }
    }
}

@Composable
private fun ModeToggleRow(ui: UiState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 2.dp)
            .background(Pal.Glass, RoundedCornerShape(14.dp))
            .border(0.75.dp, Pal.Line, RoundedCornerShape(14.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ModeSegment(
            label = "Sadece İzleme",
            selected = !ui.controlEnabled,
            activeColor = Pal.Accent,
            icon = Icons.Rounded.Visibility,
            modifier = Modifier.weight(1f)
        ) {
            ui.controlEnabled = false
            ui.keyboardOpen = false
        }
        ModeSegment(
            label = "Kontrol Açık",
            selected = ui.controlEnabled,
            activeColor = Pal.Green,
            icon = Icons.Rounded.TouchApp,
            modifier = Modifier.weight(1f)
        ) {
            ui.controlEnabled = true
        }
    }
}

@Composable
private fun ModeSegment(
    label: String,
    selected: Boolean,
    activeColor: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) activeColor.copy(alpha = 0.24f) else Color.Transparent)
            .border(
                width = if (selected) 0.75.dp else 0.dp,
                color = if (selected) activeColor.copy(alpha = 0.65f) else Color.Transparent,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (selected) Color.White else Pal.Muted,
            modifier = Modifier.padding(end = 6.dp)
        )
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else Pal.Muted
        )
    }
}

@Composable
private fun HudRow(ui: UiState) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        HudPills(ui)
    }
}

@Composable
private fun HudPills(ui: UiState) {
    val ms = ui.latencyMs
    if (ms != null) {
        val c = if (ms < 80) Pal.Green else if (ms < 200) Pal.Amber else Pal.Red
        Pill("$ms ms", c, showDot = true)
    } else {
        Pill("— ms", Pal.Muted)
    }
    val shownFps = if (ui.rtcVideoActive && ui.rtcFps > 0) ui.rtcFps else ui.fps
    Pill("$shownFps FPS", if (shownFps >= 4) Pal.Green else Pal.Amber)
    Pill(
        text = if (ui.controlEnabled) "Kontrol" else "İzleme",
        color = if (ui.controlEnabled) Pal.Green else Pal.Accent,
        showDot = true
    )
    if (ui.callProtected) Pill("Arama Koruması", Pal.Amber)
    if (ui.streamMode == "FALLBACK") Pill("Yedek Mod", Pal.Amber) else if (ui.streamMode == "LIVE") Pill("Tam FPS", Pal.Green)
    val b = ui.battery
    if (b != null) {
        Pill(
            text = "%$b",
            color = Pal.Green,
            icon = if (ui.charging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryStd
        )
    }
    val rtcLabel = when {
        ui.rtcConnected && ui.rtcIceType.isNotEmpty() -> "WebRTC · ${ui.rtcIceType}"
        ui.rtcConnected -> "WebRTC P2P"
        else -> "Sinyalleşme"
    }
    Pill(
        text = rtcLabel,
        color = if (ui.rtcConnected) Pal.Green else Pal.Accent,
        showDot = true
    )
    if (ui.rtcConnected && ui.rtcBitrateKbps > 0) {
        Pill("${ui.rtcBitrateKbps} kbps", Pal.Accent)
    }
    if (ui.rtcVideoActive && ui.rtcResolution.isNotEmpty()) {
        Pill(ui.rtcResolution, Pal.Muted)
    }
    val remoteVer = ui.remoteAppVersion
    if (!remoteVer.isNullOrEmpty() && remoteVer != ui.appVersion) {
        Pill("Sürüm Farklı (v$remoteVer)", Pal.Amber)
    }
    Pill("Şifreli", Pal.Accent, icon = Icons.Rounded.Lock)
}

@Composable
fun LiveMirror(ui: UiState, act: Actions, modifier: Modifier) {
    val bmp = ui.frame
    val currentBmp by rememberUpdatedState(bmp)
    var scale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = modifier
            .clipToBounds()
            .background(Color.Black)
            .pointerInput(ui.controlEnabled) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downTime = System.currentTimeMillis()
                    val startPos = down.position
                    var lastPos = startPos
                    var moved = false
                    var multiTouch = false
                    val slop = viewConfiguration.touchSlop

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressedCount = event.changes.count { it.pressed }
                        if (pressedCount >= 2) {
                            multiTouch = true
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                            scale = newScale
                            if (newScale > 1f) {
                                val maxOffsetX = (size.width * (newScale - 1f)) / 2f
                                val maxOffsetY = (size.height * (newScale - 1f)) / 2f
                                panX = (panX + panChange.x).coerceIn(-maxOffsetX, maxOffsetX)
                                panY = (panY + panChange.y).coerceIn(-maxOffsetY, maxOffsetY)
                            } else {
                                panX = 0f
                                panY = 0f
                            }
                            event.changes.forEach { it.consume() }
                            continue
                        }

                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        lastPos = change.position
                        if (!moved && hypot(lastPos.x - startPos.x, lastPos.y - startPos.y) > slop) {
                            moved = true
                        }
                        if (moved && ui.controlEnabled && !multiTouch) change.consume()
                        if (!change.pressed) break
                    }

                    if (multiTouch || !ui.controlEnabled) return@awaitEachGesture

                    val boxW = size.width.coerceAtLeast(1).toFloat()
                    val boxH = size.height.coerceAtLeast(1).toFloat()

                    fun toUnzoomed(pX: Float, pY: Float): Pair<Float, Float> {
                        val cx = boxW / 2f
                        val cy = boxH / 2f
                        val ux = (pX - cx - panX) / scale + cx
                        val uy = (pY - cy - panY) / scale + cy
                        return ux to uy
                    }

                    val activeBmp = currentBmp
                    val srcW = if (ui.rtcVideoActive && ui.rtcVideoWidth > 0) ui.rtcVideoWidth else (activeBmp?.width ?: 0)
                    val srcH = if (ui.rtcVideoActive && ui.rtcVideoHeight > 0) ui.rtcVideoHeight else (activeBmp?.height ?: 0)
                    val (imgLeft, imgTop, imgW, imgH) = if (srcW > 0 && srcH > 0) {
                        val imgRatio = srcW.toFloat() / srcH.toFloat()
                        val boxRatio = boxW / boxH
                        if (imgRatio > boxRatio) {
                            val rw = boxW
                            val rh = boxW / imgRatio
                            listOf(0f, (boxH - rh) / 2f, rw, rh)
                        } else {
                            val rh = boxH
                            val rw = boxH * imgRatio
                            listOf((boxW - rw) / 2f, 0f, rw, rh)
                        }
                    } else {
                        listOf(0f, 0f, boxW, boxH)
                    }

                    val (uStartX, uStartY) = toUnzoomed(startPos.x, startPos.y)
                    val sx = ((uStartX - imgLeft) / imgW).coerceIn(0f, 1f).toDouble()
                    val sy = ((uStartY - imgTop) / imgH).coerceIn(0f, 1f).toDouble()

                    if (!moved) {
                        val heldMs = System.currentTimeMillis() - downTime
                        act.send("TOUCH_TAP") {
                            put("xRatio", sx)
                            put("yRatio", sy)
                            if (heldMs >= 450L) put("durationMs", 600L)
                        }
                    } else {
                        val (uEndX, uEndY) = toUnzoomed(lastPos.x, lastPos.y)
                        val ex = ((uEndX - imgLeft) / imgW).coerceIn(0f, 1f).toDouble()
                        val ey = ((uEndY - imgTop) / imgH).coerceIn(0f, 1f).toDouble()
                        act.send("TOUCH_SWIPE") {
                            put("x1", sx)
                            put("y1", sy)
                            put("x2", ex)
                            put("y2", ey)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (ui.rtcVideoActive) {
            val eglCtx = SessionHolder.signalingClient?.getEglContext()
            if (eglCtx != null) {
                key(eglCtx) {
                    var rendererRef by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
                    val rendererEvents = remember(eglCtx) {
                        object : RendererCommon.RendererEvents {
                            override fun onFirstFrameRendered() {
                                rendererRef?.post {
                                    ui.rtcVideoActive = true
                                    ui.streamMode = "LIVE"
                                }
                            }
                            override fun onFrameResolutionChanged(videoWidth: Int, videoHeight: Int, rotation: Int) {
                                val rw = if (rotation == 90 || rotation == 270) videoHeight else videoWidth
                                val rh = if (rotation == 90 || rotation == 270) videoWidth else videoHeight
                                if (rw > 0 && rh > 0) {
                                    rendererRef?.post {
                                        ui.rtcVideoWidth = rw
                                        ui.rtcVideoHeight = rh
                                    }
                                }
                            }
                        }
                    }
                    DisposableEffect(eglCtx) {
                        onDispose {
                            rendererRef?.let { r ->
                                SessionHolder.signalingClient?.detachRemoteRenderer(r)
                                try { r.release() } catch (_: Exception) {}
                            }
                            rendererRef = null
                        }
                    }
                    AndroidView(
                        factory = { ctx ->
                            SurfaceViewRenderer(ctx).apply {
                                setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
                                setEnableHardwareScaler(true)
                                rendererRef = this
                                init(eglCtx, rendererEvents)
                                SessionHolder.signalingClient?.attachRemoteRenderer(this)
                            }
                        },
                        update = { view ->
                            rendererRef = view
                            SessionHolder.signalingClient?.attachRemoteRenderer(view)
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = panX
                                translationY = panY
                            }
                    )
                }
            } else {
                Text(
                    "Görüntü motoru hazırlanıyor...",
                    fontSize = 12.sp,
                    color = Pal.Muted,
                    modifier = Modifier.padding(16.dp)
                )
            }
        } else if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Canlı hedef ekranı",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = panX
                        translationY = panY
                    }
            )
        } else {
            Text(
                "Hedef cihazda ekran yakalamayı başlatın",
                fontSize = 12.sp,
                color = Pal.Muted,
                modifier = Modifier.padding(16.dp)
            )
        }
        if ((ui.rtcVideoActive || bmp != null) && scale > 1.05f) {
            Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(99.dp))
                        .background(Color(0xCC0F172A))
                        .border(0.75.dp, Pal.Accent.copy(alpha = 0.6f), RoundedCornerShape(99.dp))
                        .clickable {
                            scale = 1f
                            panX = 0f
                            panY = 0f
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Text(
                        text = String.format(Locale.getDefault(), "%.1fx · Sıfırla", scale),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Pal.Text
                    )
                }
        }
    }
}

@Composable
private fun KeyboardBar(act: Actions) {
    var text by remember { mutableStateOf("") }
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(bottom = 6.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text("Hedefe yaz…") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f)
            )
            AppButton("Gönder", {
                val t = text
                if (t.isNotEmpty()) {
                    act.send("TYPE_TEXT") { put("text", t) }
                    text = ""
                }
            }, icon = Icons.Rounded.Send)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AppButton("Sil", { act.send("TYPE_KEY") { put("key", "DEL") } }, Modifier.weight(1f), primary = false)
            AppButton("Enter", { act.send("TYPE_KEY") { put("key", "ENTER") } }, Modifier.weight(1f), primary = false)
        }
    }
}

@Composable
fun FullscreenLive(ui: UiState, act: Actions) {
    val view = LocalView.current
    DisposableEffect(Unit) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        LiveMirror(ui, act, Modifier.fillMaxSize())
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(14.dp)
                .background(Color(0xB8090B10), RoundedCornerShape(12.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            HudPills(ui)
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(12.dp)
                .fillMaxWidth()
        ) {
            if (ui.controlEnabled && ui.keyboardOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xE60F172A), RoundedCornerShape(16.dp))
                        .padding(8.dp)
                ) {
                    KeyboardBar(act)
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xCC121620), RoundedCornerShape(18.dp))
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AppButton(
                    text = if (ui.controlEnabled) "İzle" else "Kontrol Aç",
                    onClick = { ui.controlEnabled = !ui.controlEnabled },
                    modifier = Modifier.weight(1.2f),
                    primary = ui.controlEnabled,
                    container = if (ui.controlEnabled) Pal.Green.copy(alpha = 0.85f) else null,
                    icon = if (ui.controlEnabled) Icons.Rounded.Visibility else Icons.Rounded.TouchApp
                )
                if (ui.controlEnabled) {
                    listOf("BACK" to "Geri", "HOME" to "Ana", "RECENTS" to "Son").forEach { (a, label) ->
                        AppButton(
                            text = label,
                            onClick = { act.send("SYSTEM_ACTION") { put("action", a) } },
                            modifier = Modifier.weight(0.9f),
                            primary = false
                        )
                    }
                    IconButton(onClick = { ui.keyboardOpen = !ui.keyboardOpen }) {
                        Icon(Icons.Rounded.Keyboard, contentDescription = "Klavye", tint = if (ui.keyboardOpen) Pal.Accent else Pal.Text)
                    }
                }
                IconButton(onClick = { ui.fullscreen = false }) {
                    Icon(Icons.Rounded.FullscreenExit, contentDescription = "Küçült", tint = Pal.Red)
                }
            }
        }
    }
}


@Composable
private fun SessionActionIconBtn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    desc: String,
    active: Boolean,
    activeColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (active) activeColor.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.08f))
            .border(
                width = 1.dp,
                color = if (active) activeColor.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.16f),
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = desc,
            tint = if (active) Color.White else Pal.Text,
            modifier = Modifier.size(22.dp)
        )
    }
}
