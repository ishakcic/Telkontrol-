package com.droidlink.remote.ui

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.droidlink.remote.network.AppUpdater
import com.droidlink.remote.network.SignalingClient
import com.droidlink.remote.service.CallGuard
import com.droidlink.remote.service.CameraCaptureHelper
import com.droidlink.remote.service.CameraStreamService
import com.droidlink.remote.service.FileSaver
import com.droidlink.remote.service.RemoteControlAccessibilityService
import com.droidlink.remote.service.ScreenCaptureService
import com.droidlink.remote.service.NotificationMirrorService
import com.droidlink.remote.service.SavedDevices
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.droidlink.remote.service.SharedFolder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

object SessionHolder {
    var signalingClient: SignalingClient? = null
}

class MainActivity : ComponentActivity(), Actions {

    private val ui = UiState()
    private var activeRingtone: Ringtone? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var tick = 0

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            ScreenCaptureService.projectionResultCode = result.resultCode
            ScreenCaptureService.projectionData = result.data
            ScreenCaptureService.signalingClient = SessionHolder.signalingClient
            ScreenCaptureService.onStatus = { st -> runOnUiThread { ui.status = st } }
        ScreenCaptureService.onStopped = { runOnUiThread { ui.sharing = false } }
            ContextCompat.startForegroundService(
                this@MainActivity,
                Intent(this@MainActivity, ScreenCaptureService::class.java)
            )
            ui.sharing = true
        } else {
            ui.status = "Ekran paylaşımı izni reddedildi"
        }
    }

    private val qrLauncher = registerForActivityResult(ScanContract()) { result ->
        val scanned = result.contents?.trim()
        if (!scanned.isNullOrEmpty()) {
            ui.pinInput = scanned
            connectController(scanned)
        } else {
            ui.status = "QR tarama iptal edildi"
        }
    }

    private val folderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            SharedFolder.save(this@MainActivity, uri)
            ui.folderName = SharedFolder.folderName(uri)
            ui.status = "Paylaşılan klasör: ${ui.folderName}"
        }
    }

    private var pendingCameraForQr = false

    private val cameraPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        ui.cameraGranted = granted
        if (granted && pendingCameraForQr) {
            pendingCameraForQr = false
            launchQrScanner()
        } else if (!granted) {
            pendingCameraForQr = false
            ui.status = "Kamera izni verilmedi"
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        launchMediaProjectionPrompt()
    }

    private val ticker = object : Runnable {
        override fun run() {
            tick++
            val now = System.currentTimeMillis()
            ui.fps = ui.frameCounter
            ui.frameCounter = 0
            ui.a11yOn = RemoteControlAccessibilityService.instance != null
            ui.cameraGranted = ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
            ui.batteryOptIgnored = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
            ui.notifAccessOn = NotificationMirrorService.connected
            ui.allFilesAccess = SharedFolder.hasAllFilesAccess()

            if (ui.role == "controller" && SessionHolder.signalingClient != null && tick % 2 == 0) {
                send("PING", 0) { put("ts", System.currentTimeMillis()) }
            }
            val inCall = CallGuard.isInCall(this@MainActivity)
            val protectActive = ui.callProtectEnabled && inCall
            ui.callProtected = protectActive
            ScreenCaptureService.callProtected = protectActive

            if (ui.role == "target" && inCall && CameraCaptureHelper.isStreaming()) {
                try { stopService(Intent(this@MainActivity, CameraStreamService::class.java)) } catch (_: Exception) {}
                ui.status = "Görüşme algılandı · canlı kamera otomatik durduruldu"
                send("CAMERA_BLOCKED") { put("reason", "Hedef cihazda görüntülü/sesli görüşme başladı — kamera durduruldu") }
            }

            if (ui.role == "target" && ui.peerConnected && tick % 5 == 0) {
                send("TELEMETRY", 0) { put("callProtected", protectActive) }
            }

            val fallbackDue = !protectActive || (tick % 3 == 0)
            if (ui.role == "target" && ui.peerConnected && !ui.sharing && fallbackDue &&
                SessionHolder.signalingClient != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
            ) {
                RemoteControlAccessibilityService.instance?.captureFallbackFrame { b64 ->
                    SessionHolder.signalingClient?.sendSignal(JSONObject().apply {
                        put("type", "SCREEN_FRAME")
                        put("mode", "FALLBACK")
                        put("data", b64)
                    }, 0)
                }
            }
            if (ui.latencyMs != null && now - ui.lastPongAt > 7000L) {
                ui.latencyMs = null
            }
            if (ui.downloading != null && ui.incoming == null &&
                now - ui.downloadRequestedAt > 15000L
            ) {
                ui.downloading = null
                ui.status = "Dosya isteği zaman aşımına uğradı"
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = AndroidColor.parseColor("#07060F")
        window.navigationBarColor = AndroidColor.parseColor("#07060F")

        ui.cameraGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

        ui.folderName = SharedFolder.saved(this)?.let { SharedFolder.folderName(it) }
        ui.pin = SavedDevices.getOrCreateTargetPin(this)
        ui.savedDevices = SavedDevices.list(this)
        ui.appLockPin = SavedDevices.getAppLockPin(this)
        ui.appLocked = ui.appLockPin != null
        ui.role = SavedDevices.getSavedRole(this)
        ui.autoConnect = SavedDevices.isAutoConnectEnabled(this)
        ui.wallpaperId = SavedDevices.getWallpaperId(this)
        ui.accentId = SavedDevices.getAccentId(this)
        ui.callProtectEnabled = SavedDevices.isCallProtectEnabled(this)
        RemoteControlAccessibilityService.onReady = {
            if (SavedDevices.getSavedRole(this) == "target" && SavedDevices.isAutoConnectEnabled(this) && SessionHolder.signalingClient == null) {
                runOnUiThread { startTarget() }
            }
        }
        if (ui.role == "target" && ui.autoConnect) {
            startTarget()
        }
        checkForUpdates(manual = false)
        ui.notifAccessOn = NotificationMirrorService.connected
        ui.batteryOptIgnored = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        mainHandler.post(ticker)

        setContent {
            DroidTheme(accentColor(ui.accentId)) {
                Surface(modifier = Modifier.fillMaxSize(), color = Pal.Bg) {
                    AppRoot(ui, this@MainActivity)
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacks(ticker)
    }

    // ------------------------------------------------------------------ Actions

    override fun send(type: String, qos: Int, build: JSONObject.() -> Unit) {
        val payload = JSONObject()
        payload.put("type", type)
        payload.build()
        SessionHolder.signalingClient?.sendSignal(payload, qos)
    }

    override fun startTarget() {
        SavedDevices.setSavedRole(this, "target")
        connectToRoom(ui.pin, "target")
    }

    override fun connectController(pin: String) = connectToRoom(pin, "controller")

    override fun scanQr() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchQrScanner()
        } else {
            pendingCameraForQr = true
            cameraPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchQrScanner() {
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt("Hedef telefondaki QR kodu okutun")
            setBeepEnabled(true)
            setOrientationLocked(false)
        }
        qrLauncher.launch(options)
    }

    override fun requestCameraPermission() {
        pendingCameraForQr = false
        cameraPermLauncher.launch(Manifest.permission.CAMERA)
    }

    override fun disconnect() {
        SessionHolder.signalingClient?.disconnect()
        SessionHolder.signalingClient = null
        ScreenCaptureService.signalingClient = null
        stopScreenShare()
        CameraCaptureHelper.stopLiveStream()
        ui.roomActive = false
        ui.resetSession()
        ui.status = "Bağlantı kesildi"
    }

    override fun requestScreenShare() {
        if (SessionHolder.signalingClient == null) connectToRoom(ui.pin, "target")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchMediaProjectionPrompt()
        }
    }

    private fun launchMediaProjectionPrompt() {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    override fun stopScreenShare() {
        try {
            stopService(Intent(this, ScreenCaptureService::class.java))
        } catch (_: Exception) {
        }
        ui.sharing = false
    }

    override fun requestBatteryOptimizationExemption() {
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
            )
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    override fun startCamStream(front: Boolean) {
        ui.camFront = front
        ui.camStreaming = true
        send("CAMERA_STREAM_START") { put("lens", if (front) "FRONT" else "BACK") }
    }

    override fun stopCamStream() {
        ui.camStreaming = false
        send("CAMERA_STREAM_STOP")
    }

    override fun openNotificationAccess() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: Exception) {
        }
    }

    override fun requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            } catch (_: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (_: Exception) {
                }
            }
        }
    }

    override fun saveAppLock(pin: String?) {
        SavedDevices.setAppLockPin(this, pin)
        ui.appLockPin = SavedDevices.getAppLockPin(this)
        ui.status = if (ui.appLockPin != null) "Uygulama giriş kilidi etkin" else "Uygulama giriş kilidi kaldırıldı"
    }

    override fun switchRole(newRole: String) {
        disconnect()
        ui.role = newRole
        SavedDevices.setSavedRole(this, newRole)
        if (newRole == "target" && ui.autoConnect) {
            startTarget()
        }
    }

    override fun setWallpaper(id: Int) {
        SavedDevices.setWallpaperId(this, id)
        ui.wallpaperId = id
    }

    override fun setAccent(id: Int) {
        SavedDevices.setAccentId(this, id)
        ui.accentId = id
    }

    override fun setAutoConnect(enabled: Boolean) {
        SavedDevices.setAutoConnectEnabled(this, enabled)
        ui.autoConnect = enabled
        ui.status = if (enabled) "Hedef otomatik bağlantı açıldı" else "Hedef otomatik bağlantı kapatıldı"
        if (enabled && ui.role == "target" && SessionHolder.signalingClient == null) {
            startTarget()
        }
    }

    override fun setCallProtect(enabled: Boolean) {
        SavedDevices.setCallProtectEnabled(this, enabled)
        ui.callProtectEnabled = enabled
        ui.status = if (enabled) "Otomatik arama koruma modu açıldı" else "Otomatik arama koruma modu kapatıldı"
    }

    override fun checkForUpdates(manual: Boolean) {
        ui.updateChecking = true
        worker.execute {
            val found = AppUpdater.checkForUpdate(ui.appVersion)
            runOnUiThread {
                ui.updateChecking = false
                ui.updateInfo = found
                if (manual) {
                    ui.status = if (found != null) "Yeni sürüm bulundu: v${found.version}" else "Uygulama güncel (v${ui.appVersion})"
                }
            }
        }
    }

    override fun installUpdate() {
        val upd = ui.updateInfo ?: return
        ui.updateProgress = 0
        worker.execute {
            AppUpdater.downloadAndInstall(
                ctx = this,
                downloadUrl = upd.downloadUrl,
                onProgress = { pct -> runOnUiThread { ui.updateProgress = pct } },
                onReady = { runOnUiThread { ui.updateProgress = null } },
                onError = { err ->
                    runOnUiThread {
                        ui.updateProgress = null
                        ui.status = err
                    }
                }
            )
        }
    }

    override fun openAccessibility() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    override fun openAppSettings() {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", packageName, null)
            }
        )
    }

    override fun stopRing() {
        try {
            activeRingtone?.stop()
        } catch (_: Exception) {
        }
    }

    override fun setQuality(profile: String) {
        ui.quality = profile
        send("QUALITY_SET") { put("profile", profile) }
    }

    override fun download(file: RemoteFile) {
        ui.incoming = null
        ui.downloading = file.name
        ui.downloadRequestedAt = System.currentTimeMillis()
        send("FILE_GET_REQ") { put("name", file.name) }
    }

    override fun pickFolder() {
        folderLauncher.launch(null)
    }

    override fun saveDevice(name: String, pin: String) {
        ui.savedDevices = SavedDevices.save(this, name, pin)
        ui.status = "Cihaz kaydedildi"
    }

    override fun removeDevice(pin: String) {
        ui.savedDevices = SavedDevices.remove(this, pin)
    }

    override fun regeneratePin() {
        ui.pin = SavedDevices.regenerateTargetPin(this)
    }

    // ------------------------------------------------------------------ Bağlantı

    private fun connectToRoom(pin: String, role: String) {
        val clean = pin.filter { !it.isWhitespace() }
        if (clean.length < 8) {
            ui.status = "Geçersiz güvenlik kodu"
            return
        }
        SessionHolder.signalingClient?.disconnect()
        ui.resetSession()
        val client = SignalingClient(
            onMessage = { msg -> runOnUiThread { process(msg) } },
            onStatusChange = { st -> runOnUiThread { ui.status = st } }
        )
        ui.roomActive = true
        SessionHolder.signalingClient = client
        ScreenCaptureService.signalingClient = client
        ScreenCaptureService.onStatus = { st -> runOnUiThread { ui.status = st } }
        ScreenCaptureService.onStopped = { runOnUiThread { ui.sharing = false } }
        client.connect(clean, role)
    }

    // ------------------------------------------------------------------ Gelen mesajlar

    private fun process(msg: JSONObject) {
        val isController = ui.role == "controller"
        val isTarget = !isController

        when (msg.optString("type")) {
            "peer-joined" -> {
                ui.peerConnected = true
                ui.status = "Karşı cihaz bağlandı · şifreli kanal aktif"
                send("peer-ack")
                if (isTarget) {
                    if (ui.sharing) ScreenCaptureService.resendLastFrame()
                    else triggerFallbackOnce()
                }
            }
            "peer-ack" -> {
                ui.peerConnected = true
                ui.status = "Karşı cihaz bağlandı · şifreli kanal aktif"
                if (isTarget) {
                    if (ui.sharing) ScreenCaptureService.resendLastFrame()
                    else triggerFallbackOnce()
                }
            }
            "peer-bye" -> {
                ui.peerConnected = false
                ui.camStreaming = false
                ui.status = "Karşı cihaz bağlantıyı kesti"
            }
            "PING" -> {
                val ts = msg.optLong("ts")
                send("PONG", 0) { put("ts", ts) }
            }
            "PONG" -> {
                ui.peerConnected = true
                ui.lastPongAt = System.currentTimeMillis()
                ui.latencyMs = (ui.lastPongAt - msg.optLong("ts")).toInt().coerceAtLeast(0)
            }
            "SCREEN_FRAME" -> {
                if (isController) {
                    val b64 = msg.optString("data")
                    if (b64.isNotEmpty()) {
                        try {
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) {
                                ui.frame = bmp
                                ui.frameCounter++
                                ui.streamMode = msg.optString("mode", "LIVE")
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            "CAMERA_PHOTO" -> {
                if (isController) {
                    val b64 = msg.optString("data")
                    if (b64.isNotEmpty()) {
                        try {
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) {
                                ui.camPhoto = bmp
                                ui.status = "Kamera fotoğrafı alındı"
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            "TELEMETRY" -> {
                if (isController) {
                    ui.battery = msg.optInt("battery", -1).takeIf { it >= 0 }
                    ui.charging = msg.optBoolean("charging", false)
                    val tc = msg.optDouble("tempC", -1.0)
                    if (tc > 0) ui.tempC = tc.toFloat()
                    val rf = msg.optLong("ramFreeMb", -1L)
                    if (rf >= 0) ui.ramFreeMb = rf
                    val sg = msg.optDouble("storageFreeGb", -1.0)
                    if (sg >= 0) ui.storageFreeGb = sg.toFloat()
                    val nt = msg.optString("netType")
                    if (nt.isNotEmpty()) ui.netType = nt
                    if (msg.has("callProtected")) ui.callProtected = msg.optBoolean("callProtected", false)
                }
            }
            "NOTIF_PUSH" -> {
                if (isController) {
                    val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
                    ui.notifications.add(0, MirroredNotif(
                        app = msg.optString("app", "Uygulama"),
                        title = msg.optString("title", ""),
                        text = msg.optString("text", ""),
                        time = time
                    ))
                    if (ui.notifications.size > 30) ui.notifications.removeAt(ui.notifications.lastIndex)
                }
            }
            "TOUCH_TAP" -> {
                if (isTarget) {
                    val acc = RemoteControlAccessibilityService.instance
                    if (acc != null) {
                        acc.performTap(
                            msg.optDouble("xRatio", 0.5).toFloat(),
                            msg.optDouble("yRatio", 0.5).toFloat()
                        )
                    } else {
                        ui.status = "Dokunma geldi ama Erişilebilirlik kapalı"
                    }
                }
            }
            "TOUCH_SWIPE" -> {
                if (isTarget) {
                    RemoteControlAccessibilityService.instance?.performSwipe(
                        msg.optDouble("x1", 0.5).toFloat(),
                        msg.optDouble("y1", 0.7).toFloat(),
                        msg.optDouble("x2", 0.5).toFloat(),
                        msg.optDouble("y2", 0.3).toFloat()
                    )
                }
            }
            "SYSTEM_ACTION" -> {
                if (isTarget) {
                    RemoteControlAccessibilityService.instance?.executeSystemAction(msg.optString("action"))
                }
            }
            "TYPE_TEXT" -> {
                if (isTarget) {
                    val ok = RemoteControlAccessibilityService.instance?.typeText(msg.optString("text")) ?: false
                    send("TYPE_RES") { put("ok", ok) }
                }
            }
            "TYPE_KEY" -> {
                if (isTarget) {
                    val acc = RemoteControlAccessibilityService.instance
                    val ok = when (msg.optString("key")) {
                        "DEL" -> acc?.deleteLast() ?: false
                        "ENTER" -> acc?.pressEnter() ?: false
                        else -> false
                    }
                    send("TYPE_RES") { put("ok", ok) }
                }
            }
            "TYPE_RES" -> {
                if (isController && !msg.optBoolean("ok", false)) {
                    ui.status = "Hedefte yazılabilir bir alan odakta değil (parola alanları desteklenmez)"
                }
            }
            "CLIPBOARD_SET" -> {
                if (isTarget) {
                    val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("DroidLink", msg.optString("text")))
                    ui.status = "Pano güncellendi"
                }
            }
            "SCREEN_SHARE_START_REQ" -> {
                if (isTarget) {
                    if (!ui.sharing) {
                        requestScreenShare()
                    } else {
                        ScreenCaptureService.resendLastFrame()
                    }
                }
            }
            "QUALITY_SET" -> {
                if (isTarget) {
                    val prof = msg.optString("profile", "MEDIUM")
                    ScreenCaptureService.qualityProfile = prof
                    ui.status = "Yayın kalitesi: $prof"
                }
            }
            "CAMERA_STREAM_START" -> {
                if (isTarget) {
                    if (CallGuard.isInCall(this)) {
                        ui.status = "Görüşme aktif olduğu için canlı kamera açılmadı"
                        send("CAMERA_BLOCKED") { put("reason", "Hedef cihazda görüntülü/sesli görüşme aktif — kamera açılmadı") }
                    } else {
                        val useFront = msg.optString("lens", "BACK") == "FRONT"
                        ui.status = if (useFront) "Canlı ön kamera yayını aktif" else "Canlı arka kamera yayını aktif"
                        CameraStreamService.onStatus = { err -> runOnUiThread { ui.status = err } }
                        ContextCompat.startForegroundService(
                            this,
                            Intent(this, CameraStreamService::class.java).putExtra(CameraStreamService.EXTRA_FRONT, useFront)
                        )
                    }
                }
            }
            "CAMERA_BLOCKED" -> {
                if (isController) {
                    ui.camStreaming = false
                    ui.status = msg.optString("reason", "Görüşme nedeniyle kamera engellendi")
                }
            }
            "CAMERA_STREAM_STOP" -> {
                if (isTarget) {
                    try { stopService(Intent(this, CameraStreamService::class.java)) } catch (_: Exception) {}
                    ui.status = "Canlı kamera yayını durduruldu"
                }
            }
            "CAMERA_FRAME" -> {
                if (isController) {
                    val b64 = msg.optString("data")
                    if (b64.isNotEmpty()) {
                        try {
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) ui.camPhoto = bmp
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            "CAMERA_REQ" -> {
                if (isTarget) {
                    if (CallGuard.isInCall(this)) {
                        ui.status = "Görüşme aktif olduğu için fotoğraf çekilmedi"
                        send("CAMERA_BLOCKED") { put("reason", "Hedef cihazda görüşme aktif — kamera engellendi") }
                    } else {
                        val useFront = msg.optString("lens", "BACK") == "FRONT"
                    ui.status = if (useFront) "Ön kameradan fotoğraf çekiliyor..." else "Arka kameradan fotoğraf çekiliyor..."
                    CameraCaptureHelper.captureSinglePhotoBase64(
                        context = this,
                        useFront = useFront,
                        onResult = { b64 ->
                            if (b64 != null) {
                                SessionHolder.signalingClient?.sendSignal(JSONObject().apply {
                                    put("type", "CAMERA_PHOTO")
                                    put("data", b64)
                                }, 1)
                            }
                        },
                        onError = { err -> runOnUiThread { ui.status = err } }
                    )
                    }
                }
            }
            "RING_ALARM" -> {
                if (isTarget) {
                    playFindPhoneRingtone()
                    ui.status = "Cihazı bul zili çalıyor"
                }
            }
            "FILE_LIST_REQ" -> {
                if (isTarget) sendFileList()
            }
            "FILE_LIST_RES" -> {
                if (isController) {
                    val arr = msg.optJSONArray("files")
                    val list = mutableListOf<RemoteFile>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            list.add(RemoteFile(o.optString("name"), o.optLong("size")))
                        }
                    }
                    ui.files = list
                    val err = msg.optString("error")
                    ui.status = if (err.isNotEmpty()) err else "${list.size} dosya listelendi"
                }
            }
            "FILE_GET_REQ" -> {
                if (isTarget) sendFile(msg.optString("name"))
            }
            "FILE_ERR" -> {
                if (isController) {
                    ui.downloading = null
                    ui.incoming = null
                    ui.status = msg.optString("reason", "Dosya alınamadı")
                }
            }
            "FILE_CHUNK" -> {
                if (isController) receiveChunk(msg)
            }
            "CHAT_MSG" -> {
                ui.chat.add(ChatLine(false, msg.optString("text")))
                ui.status = "Yeni mesaj"
            }
        }
    }

    // ------------------------------------------------------------------ Dosya aktarımı

    private fun receiveChunk(msg: JSONObject) {
        val name = msg.optString("name")
        val idx = msg.optInt("idx", -1)
        val total = msg.optInt("total", 0)
        if (total < 1 || total > MAX_CHUNKS || name != ui.downloading) return

        val existing = ui.incoming
        val inc = if (existing != null && existing.name == name && existing.total == total) {
            existing
        } else {
            IncomingFile(name, total).also { ui.incoming = it }
        }

        if (idx in 0 until total && inc.chunks[idx] == null) {
            try {
                inc.chunks[idx] = Base64.decode(msg.optString("data"), Base64.DEFAULT)
                inc.received = inc.received + 1
            } catch (_: Exception) {
            }
        }

        if (inc.received >= total) {
            val out = ByteArrayOutputStream()
            var complete = true
            for (part in inc.chunks) {
                if (part == null) {
                    complete = false
                    break
                }
                out.write(part)
            }
            ui.incoming = null
            ui.downloading = null
            if (!complete) {
                ui.status = "Dosya eksik geldi, tekrar deneyin"
                return
            }
            val saved = FileSaver.save(this, name, out.toByteArray())
            ui.status = if (saved != null) "İndirildi: $saved" else "Dosya kaydedilemedi"
        }
    }

    private fun sendFileList() {
        val tree = SharedFolder.saved(this)
        if (tree == null && !SharedFolder.hasAllFilesAccess()) {
            send("FILE_LIST_RES") {
                put("files", JSONArray())
                put("error", "Hedef cihazda paylaşılan klasör seçilmemiş")
            }
            return
        }
        worker.execute {
            val arr = JSONArray()
            for (e in SharedFolder.list(this, tree)) {
                arr.put(JSONObject().put("name", e.name).put("size", e.size))
            }
            SessionHolder.signalingClient?.sendSignal(JSONObject().apply {
                put("type", "FILE_LIST_RES")
                put("files", arr)
            }, 1)
        }
    }

    private fun sendFile(name: String) {
        val tree = SharedFolder.saved(this)
        worker.execute {
            val client = SessionHolder.signalingClient ?: return@execute
            fun fail(reason: String) {
                client.sendBlocking(JSONObject().apply {
                    put("type", "FILE_ERR")
                    put("reason", reason)
                })
            }
            if (tree == null && !SharedFolder.hasAllFilesAccess()) {
                fail("Hedef cihazda paylaşılan klasör seçilmemiş")
                return@execute
            }
            val entry = SharedFolder.list(this, tree).firstOrNull { it.name == name }
            if (entry == null) {
                fail("Dosya bulunamadı")
                return@execute
            }
            if (entry.size > MAX_FILE_BYTES) {
                fail("Dosya 20 MB sınırını aşıyor")
                return@execute
            }
            val stream = SharedFolder.open(this, tree, entry)
            if (stream == null) {
                fail("Dosya okunamadı")
                return@execute
            }
            val total = maxOf(1, ((entry.size + CHUNK_SIZE - 1) / CHUNK_SIZE).toInt())
            val buf = ByteArray(CHUNK_SIZE)
            var idx = 0
            stream.use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    val b64 = Base64.encodeToString(buf, 0, read, Base64.NO_WRAP)
                    val ok = client.sendBlocking(JSONObject().apply {
                        put("type", "FILE_CHUNK")
                        put("name", name)
                        put("idx", idx)
                        put("total", total)
                        put("data", b64)
                    })
                    if (!ok) {
                        runOnUiThread { ui.status = "Dosya gönderimi yarıda kesildi" }
                        return@execute
                    }
                    idx++
                }
            }
            runOnUiThread { ui.status = "Dosya gönderildi: $name" }
        }
    }

    // ------------------------------------------------------------------ Yardımcılar

    private fun triggerFallbackOnce() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            RemoteControlAccessibilityService.instance?.captureFallbackFrame { b64 ->
                SessionHolder.signalingClient?.sendSignal(JSONObject().apply {
                    put("type", "SCREEN_FRAME")
                    put("mode", "FALLBACK")
                    put("data", b64)
                }, 0)
            }
        }
    }

    private fun playFindPhoneRingtone() {
        try {
            activeRingtone?.stop()
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val rt = RingtoneManager.getRingtone(applicationContext, uri)
            activeRingtone = rt
            rt?.play()
            mainHandler.postDelayed({
                try {
                    rt?.stop()
                } catch (_: Exception) {
                }
            }, 6000L)
        } catch (_: Exception) {
        }
    }

    private companion object {
        const val CHUNK_SIZE = 24 * 1024
        const val MAX_FILE_BYTES = 20L * 1024L * 1024L
        const val MAX_CHUNKS = 1000
    }
}
