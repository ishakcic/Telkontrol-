package com.droidlink.remote.ui

import android.Manifest
import android.accounts.AccountManager
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.droidlink.remote.network.AccountDirectoryClient
import com.droidlink.remote.network.AppUpdater
import com.droidlink.remote.BuildConfig
import com.droidlink.remote.network.DiscoveredServer
import com.droidlink.remote.network.SignalingClient
import com.droidlink.remote.network.WebRtcManager
import com.droidlink.remote.service.ServiceWatchdogJobService
import com.droidlink.remote.security.CryptoBox
import com.droidlink.remote.service.CallGuard
import com.droidlink.remote.service.CameraCaptureHelper
import com.droidlink.remote.service.CameraStreamService
import com.droidlink.remote.service.FileSaver
import com.droidlink.remote.service.LauncherMode
import com.droidlink.remote.service.NotificationMirrorService
import com.droidlink.remote.service.RemoteControlAccessibilityService
import com.droidlink.remote.service.SavedDevices
import com.droidlink.remote.service.ScreenCaptureService
import com.droidlink.remote.service.SharedFolder
import com.droidlink.remote.service.StealthHelper
import com.droidlink.remote.service.TargetCommandHelper
import com.droidlink.remote.service.TargetConnectionService
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object SessionHolder {
    @Volatile var signalingClient: SignalingClient? = null
    @Volatile var activeRole: String = "controller"
    @Volatile var targetPeerConnected: Boolean = false
    @Volatile var sessionApproved: Boolean = false
    @Volatile var pendingPeerApproval: Boolean = false
    @Volatile var lastPeerSeenAt: Long = 0L
    @Volatile var uiMessageHandler: ((JSONObject) -> Unit)? = null
    @Volatile var uiStatusHandler: ((String) -> Unit)? = null
    @Volatile var uiConnectionLostHandler: (() -> Unit)? = null
    @Volatile var uiBrokerChangedHandler: ((String) -> Unit)? = null
    @Volatile var uiRtcStateHandler: ((Boolean) -> Unit)? = null
    @Volatile var remoteAppVersion: String? = null
    @Volatile var directoryStatus: String = ""
    @Volatile var uiDirectoryStatusHandler: ((String) -> Unit)? = null
    @Volatile var isUiForeground: Boolean = false
}

class MainActivity : ComponentActivity(), Actions {

    private val ui = UiState()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newCachedThreadPool()
    private val decodeExecutor = Executors.newSingleThreadExecutor()
    private val fileExecutor = Executors.newSingleThreadExecutor()
    private val activeProbes = CopyOnWriteArrayList<SignalingClient.BrokerProbe>()
    private val probeMatched = AtomicBoolean(false)
    private var roomStartedAt = 0L
    private var lastProbeAt = 0L
    private var activeControllerPin = ""
    private var skipSavedBrokerLookup = false
    private var tick = 0
    private var controllerNetCallback: ConnectivityManager.NetworkCallback? = null
    private val savedProbes = CopyOnWriteArrayList<SignalingClient.BrokerProbe>()
    private var controllerDirectoryClient: AccountDirectoryClient? = null
    private val decodingFrame = AtomicBoolean(false)
    @Volatile private var cancelPush = false
    @Volatile private var lastNetId: Long = -1L

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            ScreenCaptureService.projectionResultCode = result.resultCode
            ScreenCaptureService.projectionData = result.data
            ScreenCaptureService.signalingClient = SessionHolder.signalingClient
            ScreenCaptureService.onStatus = { st -> runOnUiThread { ui.status = st } }
            ScreenCaptureService.onStopped = { runOnUiThread { ui.sharing = false } }
            try {
                ContextCompat.startForegroundService(
                    this@MainActivity,
                    Intent(this@MainActivity, ScreenCaptureService::class.java)
                )
                ui.sharing = true
            } catch (e: Exception) {
                ui.sharing = false
                ui.status = "Ekran servisi başlatılamadı: ${e.message}"
            }
        } else {
            ui.status = "Ekran paylaşımı izni reddedildi"
        }
    }

    private val qrLauncher = registerForActivityResult(ScanContract()) { result ->
        val raw = result.contents?.trim()
        if (!raw.isNullOrEmpty()) {
            if (raw.startsWith("DL1|")) {
                val parts = raw.split("|", limit = 3)
                val scannedPin = parts.getOrNull(1)?.filter { !it.isWhitespace() }.orEmpty()
                val scannedBroker = parts.getOrNull(2)?.trim().orEmpty()
                if (Regex("^[A-Za-z0-9-]{8,40}$").matches(scannedPin)) {
                    if (scannedBroker.isNotEmpty()) {
                        SavedDevices.setBrokerUrl(this@MainActivity, scannedBroker)
                        ui.brokerUrl = scannedBroker
                        skipSavedBrokerLookup = true
                    }
                    ui.pinInput = scannedPin
                    connectController(scannedPin)
                } else {
                    ui.status = "Geçersiz QR kodu (güvenlik kodu formatı değil)"
                }
            } else {
                val scanned = raw.filter { !it.isWhitespace() }
                if (Regex("^[A-Za-z0-9-]{8,40}$").matches(scanned)) {
                    ui.pinInput = scanned
                    connectController(scanned)
                } else {
                    ui.status = "Geçersiz QR kodu (güvenlik kodu formatı değil)"
                }
            }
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

    private val pushFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            sendFileToTarget(uri)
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

    @Suppress("DEPRECATION")
    private val accountPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val email = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (email.isNotEmpty()) {
                ui.pendingAccountEmail = email
                ui.status = "Gmail seçildi ($email) · Şifreyi girip Giriş Yap'a basın"
            }
        }
    }

    private val audioPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        ui.audioGranted = granted
        ui.status = if (granted) "Mikrofon izni verildi" else "Mikrofon izni verilmedi"
    }

    private val ticker = object : Runnable {
        override fun run() {
            tick++
            val now = System.currentTimeMillis()
            ui.fps = ui.frameCounter
            ui.frameCounter = 0
            ui.a11yOn = RemoteControlAccessibilityService.instance != null
            ui.notifAccessOn = NotificationMirrorService.connected

            val ctrlClient = SessionHolder.signalingClient
            if (ui.role == "controller" && ctrlClient != null) {
                val client = ctrlClient
                ui.rtcConnected = client.isRtcConnected()
                if (!ui.rtcVideoActive && ui.remoteStreamExpected && client.hasRemoteVideoTrack()) {
                    ui.rtcVideoActive = true
                    ui.streamMode = "LIVE"
                }
                if (ui.roomActive && !client.isMqttConnected() && !client.isRtcConnected() && tick % 3 == 0) {
                    if (hasActiveInternet() && !client.isConnecting()) {
                        val downMs = client.disconnectedDurationMs()
                        client.reconnectIfNeeded(forceRecreate = downMs > 8_000L)
                    }
                }
                if (tick % 2 == 0 && (client.isConnected())) {
                    send("PING", 0) {
                        put("ts", System.currentTimeMillis())
                        ui.latencyMs?.let { put("lastLatencyMs", it) }
                        if (ui.rtcBitrateKbps > 0) put("lastKbps", ui.rtcBitrateKbps)
                    }
                    if (client.isRtcConnected()) {
                        client.collectStats { iceType, kbps, w, h, fps ->
                            runOnUiThread {
                                if (iceType.isNotEmpty()) ui.rtcIceType = iceType
                                ui.rtcBitrateKbps = kbps
                                if (w > 0 && h > 0) ui.rtcResolution = "${w}×${h}"
                                if (fps > 0) ui.rtcFps = fps
                            }
                        }
                    }
                }
                if (ui.accountEmail.isNotEmpty() && ui.discoveredServers.isEmpty() && tick % 10 == 0 && hasActiveInternet()) {
                    controllerDirectoryClient?.refreshController(ui.brokerUrl)
                }
                if (!ui.peerConnected && tick % 3 == 0 && client.isConnected()) {
                    send("peer-joined", 1) { put("role", "controller") }
                }
                if (ui.roomActive && !ui.peerConnected && ui.autoBroker && activeControllerPin.length >= 8) {
                    if (now - roomStartedAt > 3000L && now - lastProbeAt > 10_000L) {
                        startChannelDiscovery(activeControllerPin)
                    }
                }
                if (ui.peerConnected && ui.lastPongAt > 0L && now - ui.lastPongAt > 12_000L && !client.isRtcConnected()) {
                    ui.peerConnected = false
                    ui.latencyMs = null
                    ui.camStreaming = false
                    ui.status = "Karşı cihaz yanıt vermiyor"
                }
            } else if (ui.role == "controller" && ctrlClient == null) {
                if (ui.accountEmail.isNotEmpty() && ui.discoveredServers.isEmpty() && tick % 10 == 0 && hasActiveInternet()) {
                    controllerDirectoryClient?.refreshController(ui.brokerUrl)
                }
            } else if (ui.role == "target") {
                val client = SessionHolder.signalingClient
                ui.peerConnected = SessionHolder.targetPeerConnected
                ui.rtcConnected = client?.isRtcConnected() == true
                ui.remoteAppVersion = SessionHolder.remoteAppVersion
                ui.sharing = ScreenCaptureService.isRunning
                if (ui.autoConnect && client == null && tick % 5 == 0) {
                    startTarget()
                }
            }

            if (ui.latencyMs != null && ui.lastPongAt > 0L && now - ui.lastPongAt > 7000L) {
                ui.latencyMs = null
            }

            if (ui.role == "target") {
                val inCall = CallGuard.isInCall(this@MainActivity)
                val protectActive = ui.callProtectEnabled && inCall
                ui.callProtected = protectActive
                ScreenCaptureService.callProtected = protectActive
            }



            val lastDownloadActivity = maxOf(ui.downloadRequestedAt, ui.lastChunkAt)
            if (ui.downloading != null && now - lastDownloadActivity > 15000L) {
                ui.downloading = null
                ui.incoming = null
                ui.status = "Dosya isteği zaman aşımına uğradı"
            }

            if (ui.pushingFile != null && ui.pushRequestedAt > 0L && now - ui.pushRequestedAt > 30_000L) {
                ui.pushingFile = null
                ui.pushProgress = null
                ui.pushRequestedAt = 0L
                ui.status = "Dosya gönderimi zaman aşımına uğradı"
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = AndroidColor.parseColor("#07060F")
        window.navigationBarColor = AndroidColor.parseColor("#07060F")

        ui.folderName = SharedFolder.saved(this)?.let { SharedFolder.folderName(it) }
        val savedEmail = SavedDevices.getAccountEmail(this)
        val savedPass = SavedDevices.getAccountPassword(this)
        if (savedEmail.isNotEmpty() && savedPass.length >= 6) {
            ui.accountEmail = savedEmail
        } else {
            if (savedEmail.isNotEmpty()) {
                SavedDevices.setAccountEmail(this, null)
            }
            ui.accountEmail = ""
        }
        ui.serverName = SavedDevices.getServerName(this)
        ui.pin = SavedDevices.getOrCreateTargetPin(this)
        ui.savedDevices = SavedDevices.list(this)
        ui.appLockPin = SavedDevices.getAppLockPin(this)
        ui.biometricEnabled = SavedDevices.isBiometricEnabled(this)
        ui.appLocked = ui.appLockPin != null || ui.biometricEnabled
        ui.role = SavedDevices.getSavedRole(this)
        ui.brokerUrl = SavedDevices.getBrokerUrl(this)
        ui.autoBroker = SavedDevices.isAutoBrokerEnabled(this)
        ui.autoConnect = SavedDevices.isAutoConnectEnabled(this)
        ui.sessionApprovalRequired = SavedDevices.isSessionApprovalRequired(this)
        ui.wallpaperId = SavedDevices.getWallpaperId(this)
        ui.accentId = SavedDevices.getAccentId(this)
        ui.callProtectEnabled = SavedDevices.isCallProtectEnabled(this)
        ui.launcherMode = SavedDevices.getLauncherMode(this)
        ui.hideFromRecents = SavedDevices.isHideFromRecents(this)
        ui.secureScreen = SavedDevices.isSecureScreen(this)
        ui.stealthNotification = SavedDevices.isStealthNotification(this)
        ui.hidePinOnScreen = SavedDevices.isHidePinOnScreen(this)
        ui.turnUrl = SavedDevices.getTurnUrl(this)
        ui.turnUser = SavedDevices.getTurnUser(this)
        ui.turnPass = SavedDevices.getTurnPass(this)
        if (ui.role == "controller") {
            registerControllerNetworkWatchdog()
            if (ui.accountEmail.isNotEmpty()) startControllerDirectory()
            if (ui.savedDevices.isNotEmpty()) mainHandler.postDelayed({ checkSavedDevicesOnline() }, 900L)
        }

        StealthHelper.applyExcludeFromRecents(this, ui.hideFromRecents)
        StealthHelper.applySecureFlag(this, ui.secureScreen)

        refreshPermissions()
        attachUiCallbacks()

        if (SessionHolder.signalingClient != null && SessionHolder.activeRole == ui.role) {
            ui.roomActive = true
            ui.peerConnected = SessionHolder.targetPeerConnected
            ui.pendingPeerApproval = SessionHolder.pendingPeerApproval
            ui.lastPeerSeenAt = SessionHolder.lastPeerSeenAt
            ui.sharing = ScreenCaptureService.isRunning
            val isConn = SessionHolder.signalingClient?.isConnected() == true
            val label = SignalingClient.brokerLabel(ui.brokerUrl)
            ui.status = when {
                ui.peerConnected -> "Karşı cihaz bağlandı · şifreli kanal aktif"
                isConn -> "$label sunucusuna bağlı · Karşı cihaz bekleniyor"
                else -> "$label sunucusuna bağlanılıyor..."
            }
        } else if (ui.role == "target" && ui.autoConnect) {
            ServiceWatchdogJobService.schedule(this)
            ServiceWatchdogJobService.scheduleOnNetwork(this)
            startTarget()
        }

        RemoteControlAccessibilityService.onReady = {
            if (SavedDevices.getSavedRole(this) == "target" && SavedDevices.isAutoConnectEnabled(this) && SessionHolder.signalingClient == null) {
                runOnUiThread { startTarget() }
            }
        }

        checkForUpdates(manual = false)

        mainHandler.post(ticker)

        setContent {
            DroidTheme(accentColor(ui.accentId)) {
                Surface(modifier = Modifier.fillMaxSize(), color = Pal.Bg) {
                    AppRoot(ui, this@MainActivity)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)

    }

    override fun onResume() {
        super.onResume()
        SessionHolder.isUiForeground = true
        refreshPermissions()
        if (ui.role == "target" && SessionHolder.signalingClient != null) {
            ui.peerConnected = SessionHolder.targetPeerConnected
            ui.pendingPeerApproval = SessionHolder.pendingPeerApproval
            ui.sharing = ScreenCaptureService.isRunning
        }

        StealthHelper.applyExcludeFromRecents(this, ui.hideFromRecents)
        StealthHelper.applySecureFlag(this, ui.secureScreen)
    }

    private fun refreshPermissions() {
        ui.a11yOn = RemoteControlAccessibilityService.instance != null
        ui.cameraGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        ui.audioGranted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ui.batteryOptIgnored = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        ui.notifAccessOn = NotificationMirrorService.connected
        ui.allFilesAccess = SharedFolder.hasAllFilesAccess()
        ui.rootProjectMediaGranted = TargetCommandHelper.hasProjectMediaAppOp(this)
    }

    private fun attachUiCallbacks() {
        SessionHolder.uiMessageHandler = { msg -> runOnUiThread { process(msg) } }
        SessionHolder.uiStatusHandler = { st -> runOnUiThread { ui.status = st } }
        SessionHolder.uiBrokerChangedHandler = { newUrl -> runOnUiThread { ui.brokerUrl = newUrl } }
        SessionHolder.uiRtcStateHandler = { rtc -> runOnUiThread { ui.rtcConnected = rtc } }
        SessionHolder.uiDirectoryStatusHandler = { st -> runOnUiThread { ui.directoryStatus = st } }

        if (SessionHolder.directoryStatus.isNotEmpty()) {
            ui.directoryStatus = SessionHolder.directoryStatus
        }
        SessionHolder.uiConnectionLostHandler = {
            runOnUiThread {
                ui.peerConnected = false
                ui.latencyMs = null
                ui.camStreaming = false
                SessionHolder.targetPeerConnected = false
                SessionHolder.sessionApproved = false
            }
        }
        ScreenCaptureService.onStatus = { st -> runOnUiThread { ui.status = st } }
        ScreenCaptureService.onStopped = { runOnUiThread { ui.sharing = false } }
    }

    override fun onPause() {
        SessionHolder.isUiForeground = false
        super.onPause()
    }

    override fun onDestroy() {
        SessionHolder.isUiForeground = false
        super.onDestroy()
        mainHandler.removeCallbacks(ticker)
        try {
            controllerNetCallback?.let {
                (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(it)
            }
        } catch (_: Exception) {}
        stopChannelDiscovery()
        stopSavedProbes()
        stopControllerDirectory()
        SessionHolder.uiMessageHandler = null
        SessionHolder.uiStatusHandler = null
        SessionHolder.uiConnectionLostHandler = null
        SessionHolder.uiBrokerChangedHandler = null
        SessionHolder.uiRtcStateHandler = null
        SessionHolder.uiDirectoryStatusHandler = null
        ScreenCaptureService.onStatus = null
        ScreenCaptureService.onStopped = null
        CameraStreamService.onStatus = null
        RemoteControlAccessibilityService.onReady = null
        worker.shutdownNow()
        decodeExecutor.shutdownNow()
        fileExecutor.shutdownNow()
    }

    // ------------------------------------------------------------------ Kanal Keşfi & Failover

    private fun startChannelDiscovery(pin: String) {
        val cleanPin = pin.filter { !it.isWhitespace() }
        if (cleanPin.length < 8) return
        stopChannelDiscovery()
        lastProbeAt = System.currentTimeMillis()
        probeMatched.set(false)

        val current = ui.brokerUrl
        val candidates = SignalingClient.BROKERS
            .map { it.url }
            .filter { it != current }
        if (candidates.isEmpty()) return

        ui.channelScanning = true
        worker.execute {
            val box = try { CryptoBox(cleanPin) } catch (_: Exception) { return@execute }
            for (candidateUrl in candidates) {
                if (probeMatched.get() || !ui.roomActive || ui.peerConnected) break
                val probe = SignalingClient.BrokerProbe(candidateUrl, box) { matchedUrl ->
                    if (probeMatched.compareAndSet(false, true)) {
                        runOnUiThread {
                            stopChannelDiscovery()
                            if (ui.roomActive && !ui.peerConnected) {
                                SavedDevices.setBrokerUrl(this@MainActivity, matchedUrl)
                                ui.brokerUrl = matchedUrl
                                ui.savedDevices = SavedDevices.updateBrokerForPin(this@MainActivity, cleanPin, matchedUrl)
                                ui.status = "Server bulundu (${SignalingClient.brokerLabel(matchedUrl)}) · bağlanılıyor..."
                                skipSavedBrokerLookup = true
                                connectToRoom(cleanPin, "controller")
                            }
                        }
                    }
                }
                activeProbes.add(probe)
                probe.start()
            }
        }

        mainHandler.postDelayed({
            if (ui.channelScanning && !probeMatched.get()) {
                stopChannelDiscovery()
            }
        }, 5500L)
    }

    private fun stopChannelDiscovery() {
        ui.channelScanning = false
        for (p in activeProbes) {
            try { p.close() } catch (_: Exception) {}
        }
        activeProbes.clear()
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
        attachUiCallbacks()
        ui.roomActive = true
        ui.peerConnected = SessionHolder.targetPeerConnected
        ui.rtcConnected = SessionHolder.signalingClient?.isRtcConnected() == true
        ui.remoteAppVersion = SessionHolder.remoteAppVersion
        try {
            ContextCompat.startForegroundService(this, Intent(this, TargetConnectionService::class.java))
            if (BuildConfig.APP_ROLE == "server") ServiceWatchdogJobService.schedule(this)
        } catch (_: Exception) {
        }
        val isConn = SessionHolder.signalingClient?.isConnected() == true
        val label = SignalingClient.brokerLabel(ui.brokerUrl)
        ui.status = when {
            ui.peerConnected -> "Karşı cihaz bağlandı · şifreli kanal aktif"
            isConn -> "$label sunucusuna bağlı · Karşı cihaz bekleniyor"
            else -> "$label sunucusuna bağlanılıyor..."
        }

    }

    override fun connectController(pin: String) {
        val clean = pin.filter { !it.isWhitespace() }
        if (!skipSavedBrokerLookup && clean.length >= 8) {
            val saved = ui.savedDevices.firstOrNull { it.pin.filter { ch -> !ch.isWhitespace() } == clean }
            if (saved != null && saved.brokerUrl.isNotEmpty() && saved.brokerUrl != ui.brokerUrl) {
                SavedDevices.setBrokerUrl(this, saved.brokerUrl)
                ui.brokerUrl = saved.brokerUrl
            }
        }
        skipSavedBrokerLookup = false
        connectToRoom(pin, "controller")
    }

    override fun reconnectNow() {
        val client = SessionHolder.signalingClient
        if (client != null) {
            client.reconnectIfNeeded(forceRecreate = true)
            if (ui.role == "controller") {
                if (client.isConnected()) {
                    send("peer-joined", 1) { put("role", "controller") }
                }
                if (ui.peerConnected && !client.isRtcConnected()) {
                    client.restartIce()
                }
                if (ui.autoBroker && activeControllerPin.length >= 8) {
                    startChannelDiscovery(activeControllerPin)
                }
            }
            ui.status = "Yeniden bağlanılıyor..."
        } else if (ui.role == "target") {
            startTarget()
        } else if (ui.pinInput.filter { !it.isWhitespace() }.length >= 8) {
            connectController(ui.pinInput)
        } else {
            ui.status = "Önce güvenlik kodu girin veya QR okutun"
        }
    }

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

    override fun requestAudioPermission() {
        audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    override fun disconnect() {
        stopChannelDiscovery()
        cancelPush = true
        activeControllerPin = ""
        if (BuildConfig.APP_ROLE == "server") ServiceWatchdogJobService.cancel(this)
        try { stopService(Intent(this, TargetConnectionService::class.java)) } catch (_: Exception) {}
        try { stopService(Intent(this, CameraStreamService::class.java)) } catch (_: Exception) {}
        synchronized(SessionHolder) {
            SessionHolder.signalingClient?.disconnect(sendBye = true)
            SessionHolder.signalingClient = null
            SessionHolder.targetPeerConnected = false
            SessionHolder.sessionApproved = false
            SessionHolder.lastPeerSeenAt = 0L
        }
        ScreenCaptureService.signalingClient = null
        stopScreenShare()
        CameraCaptureHelper.stopLiveStream()
        ui.roomActive = false
        ui.resetSession(clearHistory = true)
        ui.status = "Bağlantı kesildi"
    }

    override fun requestScreenShare() {
        if (ui.role == "target" && SessionHolder.signalingClient == null) {
            startTarget()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchMediaProjectionPrompt()
        }
    }

    private fun launchMediaProjectionPrompt() {
        try {
            val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(mpm.createScreenCaptureIntent())
        } catch (e: Exception) {
            ui.status = "Ekran paylaşımı açılamadı: ${e.message}"
        }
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

    override fun toggleRemoteAudioListen() {
        val next = !ui.remoteAudioListening
        ui.remoteAudioListening = next
        SessionHolder.signalingClient?.setRemoteAudioEnabled(next)
        send("AUDIO_LISTEN_SET") { put("enabled", next) }
        ui.status = if (next) "Ortam dinleme açılıyor..." else "Ortam dinleme kapatıldı"
    }

    override fun setPttActive(active: Boolean) {
        if (active && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        ui.micPttActive = active
        SessionHolder.signalingClient?.setMicEnabled(active)
        send("AUDIO_PTT_SET") { put("enabled", active) }
    }

    override fun openNotificationAccess() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: Exception) {
        }
    }

    override fun grantRootProjectMedia() {
        ui.status = "Root ile ekran izni veriliyor..."
        worker.execute {
            val (ok, msg) = TargetCommandHelper.grantProjectMediaWithRoot(this)
            runOnUiThread {
                ui.rootProjectMediaGranted = ok || TargetCommandHelper.hasProjectMediaAppOp(this)
                ui.status = msg
            }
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

    override fun setBiometric(enabled: Boolean) {
        if (enabled) {
            val canBio = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bm = getSystemService(BiometricManager::class.java)
                bm?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val bm = getSystemService(BiometricManager::class.java)
                @Suppress("DEPRECATION")
                bm?.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
            } else {
                false
            }
            if (!canBio) {
                SavedDevices.setBiometricEnabled(this, false)
                ui.biometricEnabled = false
                ui.status = "Bu cihazda kayıtlı biyometrik doğrulama bulunamadı"
                return
            }
        }
        SavedDevices.setBiometricEnabled(this, enabled)
        ui.biometricEnabled = enabled
        ui.status = if (enabled) "Biyometrik kilit etkin" else "Biyometrik kilit kapatıldı"
    }

    override fun lockAppNow() {
        if (ui.appLockPin != null || ui.biometricEnabled) {
            ui.appLocked = true
        } else {
            ui.status = "Önce Ayarlar'dan PIN veya biyometrik kilit tanımlayın"
        }
    }

    override fun unlockWithBiometric() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        try {
            val prompt = BiometricPrompt.Builder(this)
                .setTitle("DriodGPP Kilidi")
                .setSubtitle("Devam etmek için kimliğinizi doğrulayın")
                .setNegativeButton("İptal", mainExecutor) { _, _ -> }
                .build()
            prompt.authenticate(
                CancellationSignal(),
                mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                        runOnUiThread { ui.appLocked = false }
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        runOnUiThread {
                            ui.status = "Biyometrik doğrulama: ${errString ?: "İptal edildi"}"
                        }
                    }

                    override fun onAuthenticationFailed() {
                        runOnUiThread {
                            ui.status = "Biyometrik doğrulama eşleşmedi"
                        }
                    }
                }
            )
        } catch (e: Exception) {
            ui.status = "Biyometrik doğrulama kullanılamıyor: ${e.message}"
        }
    }

    override fun setSessionApproval(required: Boolean) {
        SavedDevices.setSessionApprovalRequired(this, required)
        ui.sessionApprovalRequired = required
        ui.status = if (required) "Bağlantı onay diyaloğu açıldı" else "Bağlantı onay diyaloğu kapatıldı"
    }

    override fun approvePendingPeer(approved: Boolean) {
        ui.pendingPeerApproval = false
        SessionHolder.pendingPeerApproval = false
        if (approved) {
            SessionHolder.sessionApproved = true
            ui.peerConnected = true
            ui.lastPeerSeenAt = System.currentTimeMillis()
            SessionHolder.targetPeerConnected = true
            SessionHolder.lastPeerSeenAt = ui.lastPeerSeenAt
            ui.status = "Karşı cihaz onaylandı · şifreli kanal aktif"
            send("peer-ack")
            if (ui.sharing) {
                ScreenCaptureService.resendLastFrame()
            } else {
                triggerFallbackOnce()
            }
        } else {
            SessionHolder.sessionApproved = false
            SessionHolder.targetPeerConnected = false
            ui.peerConnected = false
            send("SESSION_REJECTED")
            ui.status = "Bağlantı isteği reddedildi"
        }
    }

    override fun switchRole(newRole: String) {
        // Kontrol ve Server artık ayrı uygulamalardır.
    }

    override fun setTurnConfig(url: String, user: String, pass: String) {
        SavedDevices.setTurnUrl(this, url)
        SavedDevices.setTurnUser(this, user)
        SavedDevices.setTurnPass(this, pass)
        ui.turnUrl = SavedDevices.getTurnUrl(this)
        ui.turnUser = SavedDevices.getTurnUser(this)
        ui.turnPass = SavedDevices.getTurnPass(this)
        ui.status = if (ui.turnUrl.isNotEmpty()) "TURN sunucusu kaydedildi" else "TURN sunucusu temizlendi"
    }

    override fun testTurn() {
        if (ui.turnTesting) return
        ui.turnTesting = true
        ui.turnTestResult = null
        WebRtcManager.testStunTurn(this) { ok, detail ->
            runOnUiThread {
                ui.turnTesting = false
                ui.turnTestResult = detail
                ui.status = if (ok) "STUN/TURN hazır: $detail" else detail
            }
        }
    }

    override fun setBroker(url: String) {
        val clean = url.trim().ifEmpty { SignalingClient.DEFAULT_BROKER }
        SavedDevices.setBrokerUrl(this, clean)
        ui.brokerUrl = clean
        ui.status = "Sunucu güncellendi: ${SignalingClient.brokerLabel(clean)}"
        if (ui.roomActive) {
            if (ui.role == "target") {
                try {
                    ContextCompat.startForegroundService(
                        this,
                        Intent(this, TargetConnectionService::class.java).setAction(TargetConnectionService.ACTION_RECONNECT)
                    )
                } catch (_: Exception) {}
            } else if (ui.pinInput.filter { !it.isWhitespace() }.length >= 8) {
                skipSavedBrokerLookup = true
                connectController(ui.pinInput)
            }
        } else if (ui.role == "target" && ui.autoConnect) {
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

    override fun setLauncherMode(mode: String) {
        SavedDevices.setLauncherMode(this, mode)
        ui.launcherMode = mode
        StealthHelper.applyLauncherMode(this, mode)
        val label = LauncherMode.values().firstOrNull { it.id == mode }?.label ?: mode
        ui.status = "Başlatıcı görünümü: $label"
    }

    override fun setHideFromRecents(hide: Boolean) {
        SavedDevices.setHideFromRecents(this, hide)
        ui.hideFromRecents = hide
        StealthHelper.applyExcludeFromRecents(this, hide)
        ui.status = if (hide) "Son uygulamalardan gizlendi" else "Son uygulamalarda görünür"
    }

    override fun setSecureScreen(secure: Boolean) {
        SavedDevices.setSecureScreen(this, secure)
        ui.secureScreen = secure
        StealthHelper.applySecureFlag(this, secure)
        ui.status = if (secure) "Ekran görüntüsü koruması açıldı" else "Ekran görüntüsü koruması kapatıldı"
    }

    override fun setStealthNotification(stealth: Boolean) {
        SavedDevices.setStealthNotification(this, stealth)
        ui.stealthNotification = stealth
        if (TargetConnectionService.isRunning) {
            try {
                ContextCompat.startForegroundService(this, Intent(this, TargetConnectionService::class.java))
            } catch (_: Exception) {
            }
        }
        ui.status = if (stealth) "Gizli bildirim modu açıldı" else "Standart bildirim modu açıldı"
    }

    override fun setHidePinOnScreen(hide: Boolean) {
        SavedDevices.setHidePinOnScreen(this, hide)
        ui.hidePinOnScreen = hide
        ui.pinRevealed = false
        ui.status = if (hide) "Güvenlik kodu ekranda maskelendi" else "Güvenlik kodu ekranda görünür"
    }

    override fun setAutoConnect(enabled: Boolean) {
        SavedDevices.setAutoConnectEnabled(this, enabled)
        ui.autoConnect = enabled
        ui.status = if (enabled) "Hedef otomatik bağlantı açıldı" else "Hedef otomatik bağlantı kapatıldı"
        if (enabled && ui.role == "target" && SessionHolder.signalingClient == null) {
            startTarget()
        }
    }

    override fun setAutoBroker(enabled: Boolean) {
        SavedDevices.setAutoBrokerEnabled(this, enabled)
        ui.autoBroker = enabled
        if (!enabled) stopChannelDiscovery()
        ui.status = if (enabled) "Otomatik kanal bulma açıldı" else "Otomatik kanal bulma kapatıldı"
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
        TargetConnectionService.stopFindPhoneRingtone()
        ui.status = "Zil durduruldu"
    }

    override fun setQuality(profile: String) {
        ui.quality = profile
        send("QUALITY_SET") { put("profile", profile) }
    }

    override fun download(file: RemoteFile) {
        ui.incoming = null
        ui.downloading = file.name
        ui.downloadRequestedAt = System.currentTimeMillis()
        ui.lastChunkAt = ui.downloadRequestedAt
        send("FILE_GET_REQ") { put("name", file.name) }
    }

    override fun cancelDownload() {
        ui.downloading = null
        ui.incoming = null
        send("FILE_CANCEL") { put("direction", "get") }
        ui.status = "İndirme iptal edildi"
    }

    override fun pushFile() {
        pushFileLauncher.launch(arrayOf("*/*"))
    }

    override fun cancelPush() {
        cancelPush = true
        ui.pushingFile = null
        ui.pushProgress = null
        ui.pushRequestedAt = 0L
        send("FILE_CANCEL") { put("direction", "push") }
        ui.status = "Gönderim iptal edildi"
    }

    override fun pickFolder() {
        folderLauncher.launch(null)
    }

    override fun saveDevice(name: String, pin: String) {
        ui.savedDevices = SavedDevices.save(this, name, pin, ui.brokerUrl)
        ui.status = "Cihaz kaydedildi"
    }

    override fun removeDevice(pin: String) {
        ui.savedDevices = SavedDevices.remove(this, pin)
    }

    private fun stopSavedProbes() {
        for (p in savedProbes) {
            try { p.close() } catch (_: Exception) {}
        }
        savedProbes.clear()
        ui.checkingSavedOnline = false
    }

    override fun checkSavedDevicesOnline() {
        val devs = ui.savedDevices
        if (devs.isEmpty()) return
        stopSavedProbes()
        ui.checkingSavedOnline = true
        val initial = mutableMapOf<String, Boolean?>()
        devs.forEach { d ->
            val cp = d.pin.filter { !it.isWhitespace() }
            if (cp.length >= 8) initial[cp] = null
        }
        ui.savedOnlineMap = initial
        worker.execute {
            for (d in devs) {
                val cp = d.pin.filter { !it.isWhitespace() }
                if (cp.length < 8) continue
                val box = try { CryptoBox(cp) } catch (_: Exception) { continue }
                val broker = d.brokerUrl.ifEmpty { ui.brokerUrl }
                val probe = SignalingClient.BrokerProbe(broker, box) {
                    runOnUiThread {
                        val m = ui.savedOnlineMap.toMutableMap()
                        m[cp] = true
                        ui.savedOnlineMap = m
                    }
                }
                savedProbes.add(probe)
                probe.start()
            }
        }
        mainHandler.postDelayed({
            val m = ui.savedOnlineMap.toMutableMap()
            m.keys.forEach { k -> if (m[k] == null) m[k] = false }
            ui.savedOnlineMap = m
            stopSavedProbes()
        }, 3500L)
    }

    override fun regeneratePin() {
        ui.pin = SavedDevices.regenerateTargetPin(this)
        if (ui.role == "target" && (ui.autoConnect || ui.roomActive)) {
            try {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, TargetConnectionService::class.java).setAction(TargetConnectionService.ACTION_RECONNECT)
                )
            } catch (_: Exception) {}
        }
    }

    override fun saveCurrentFrame() {
        val saveBmp: (Bitmap) -> Unit = { bmp ->
            worker.execute {
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                val saved = FileSaver.save(this, "DriodGPP_$stamp.png", out.toByteArray())
                runOnUiThread {
                    ui.status = if (saved != null) "Ekran görüntüsü kaydedildi: $saved" else "Ekran görüntüsü kaydedilemedi"
                }
            }
        }
        val client = SessionHolder.signalingClient
        if (ui.rtcVideoActive && client != null) {
            client.captureRendererSnapshot { snap ->
                if (snap != null) saveBmp(snap)
                else ui.frame?.let(saveBmp) ?: runOnUiThread { ui.status = "Kare yakalanamadı" }
            }
        } else {
            ui.frame?.let(saveBmp)
        }
    }

    override fun toggleTorch() {
        send("TORCH_SET") { put("on", !ui.torchOn) }
    }

    override fun requestRemoteClipboard() {
        send("CLIPBOARD_GET_REQ")
    }

    override fun requestAppList() {
        ui.status = "Hedef uygulamalar alınıyor..."
        send("APP_LIST_REQ")
    }

    override fun launchRemoteApp(pkg: String) {
        send("APP_LAUNCH_REQ") { put("pkg", pkg) }
    }

    private fun startControllerDirectory() {
        val email = ui.accountEmail.trim()
        val pass = SavedDevices.getAccountPassword(this)
        if (email.isEmpty() || pass.length < 6 || ui.role != "controller") return
        stopControllerDirectory()
        ui.directoryScanning = true
        val client = AccountDirectoryClient(
            email = email,
            password = pass,
            role = "controller",
            onServersUpdated = { list ->
                runOnUiThread {
                    ui.discoveredServers = list
                    ui.directoryScanning = false
                }
            },
            onStatusLog = { st ->
                runOnUiThread { ui.directoryStatus = st }
            }
        )
        client.applyLocalAliases(SavedDevices.getServerAliases(this))
        client.applyHiddenServerIds(SavedDevices.getHiddenServerIds(this))
        controllerDirectoryClient = client
        client.startController(ui.brokerUrl)
    }

    private fun stopControllerDirectory() {
        ui.directoryScanning = false
        ui.directoryStatus = ""
        controllerDirectoryClient?.close(publishOffline = false)
        controllerDirectoryClient = null
    }

    @Suppress("DEPRECATION")
    override fun signInWithGmail() {
        try {
            val intent = AccountManager.newChooseAccountIntent(
                null,
                null,
                arrayOf("com.google"),
                null,
                null,
                null,
                null
            )
            accountPickerLauncher.launch(intent)
        } catch (_: Throwable) {
            ui.status = "Google hesap seçici bu cihazda açılamadı; Gmail adresinizi aşağıya yazabilirsiniz"
        }
    }

    override fun signInAccount(email: String, password: String) {
        val cleanEmail = email.trim().lowercase(Locale.ROOT)
        val cleanPass = password.trim()
        if (!cleanEmail.contains("@") || !cleanEmail.contains(".")) {
            ui.status = "Geçerli bir Gmail adresi girin"
            return
        }
        if (cleanPass.length < 6) {
            ui.status = "Hesap şifresi en az 6 karakter olmalıdır"
            return
        }
        SavedDevices.setAccountEmail(this, cleanEmail)
        SavedDevices.setAccountPassword(this, cleanPass)
        ui.accountEmail = SavedDevices.getAccountEmail(this)
        ui.pendingAccountEmail = ""
        if (ui.role == "controller") {
            ui.discoveredServers = emptyList()
            startControllerDirectory()
        } else if (ui.roomActive || ui.autoConnect) {
            try {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, TargetConnectionService::class.java).setAction(TargetConnectionService.ACTION_REFRESH_DIRECTORY)
                )
            } catch (_: Exception) {}
        }
        ui.status = "Şifre korumalı giriş yapıldı: ${ui.accountEmail}"
    }

    override fun signOutGmail() {
        SavedDevices.setAccountEmail(this, null)
        SavedDevices.setAccountPassword(this, null)
        ui.accountEmail = ""
        ui.pendingAccountEmail = ""
        ui.discoveredServers = emptyList()
        if (ui.role == "controller") {
            stopControllerDirectory()
        } else if (TargetConnectionService.isRunning) {
            try {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, TargetConnectionService::class.java).setAction(TargetConnectionService.ACTION_REFRESH_DIRECTORY)
                )
            } catch (_: Exception) {}
        }
        ui.status = "Gmail oturumu kapatıldı"
    }

    override fun saveServerName(name: String) {
        SavedDevices.setServerName(this, name)
        ui.serverName = SavedDevices.getServerName(this)
        if (ui.role == "target" && TargetConnectionService.isRunning) {
            try {
                ContextCompat.startForegroundService(
                    this,
                    Intent(this, TargetConnectionService::class.java).setAction(TargetConnectionService.ACTION_REFRESH_DIRECTORY)
                )
            } catch (_: Exception) {}
        }
        ui.status = "Server adı kaydedildi: ${ui.serverName}"
    }

    override fun refreshDiscoveredServers() {
        if (ui.accountEmail.isEmpty()) return
        if (controllerDirectoryClient == null) {
            startControllerDirectory()
        } else {
            controllerDirectoryClient?.refreshController(ui.brokerUrl)
        }
        ui.status = "Sunucu listesi yenileniyor..."
    }

    override fun connectToServer(server: DiscoveredServer) {
        ui.activeServerName = server.serverName
        if (server.brokerUrl.isNotEmpty() && server.brokerUrl != ui.brokerUrl) {
            SavedDevices.setBrokerUrl(this, server.brokerUrl)
            ui.brokerUrl = server.brokerUrl
        }
        skipSavedBrokerLookup = true
        ui.pinInput = server.pin
        ui.savedDevices = SavedDevices.save(this, server.serverName, server.pin, server.brokerUrl)
        connectController(server.pin)
        ui.status = "${server.serverName} sunucusuna bağlanılıyor..."
    }

    override fun renameDiscoveredServer(server: DiscoveredServer, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        SavedDevices.setServerAlias(this, server.serverId, clean)
        controllerDirectoryClient?.renameServerFromController(server.serverId, clean)
        ui.discoveredServers = ui.discoveredServers.map {
            if (it.serverId == server.serverId) it.copy(serverName = clean) else it
        }
        val cleanPin = server.pin.filter { !it.isWhitespace() }
        if (ui.savedDevices.any { it.pin.filter { c -> !c.isWhitespace() } == cleanPin }) {
            ui.savedDevices = SavedDevices.save(this, clean, server.pin, server.brokerUrl)
        }
        if (ui.roomActive && ui.pinInput.filter { !it.isWhitespace() } == cleanPin) {
            ui.activeServerName = clean
            send("SERVER_RENAME", 1) { put("serverName", clean) }
        }
        ui.status = "Cihaz adı güncellendi: $clean"
    }

    override fun deleteDiscoveredServer(server: DiscoveredServer) {
        SavedDevices.addHiddenServerId(this, server.serverId)
        SavedDevices.setServerAlias(this, server.serverId, "")
        controllerDirectoryClient?.deleteServerFromController(server.serverId)
        ui.discoveredServers = ui.discoveredServers.filterNot { it.serverId == server.serverId }
        val cleanPin = server.pin.filter { !it.isWhitespace() }
        ui.savedDevices.firstOrNull { it.pin.filter { c -> !c.isWhitespace() } == cleanPin }?.let {
            ui.savedDevices = SavedDevices.remove(this, it.pin)
        }
        ui.status = "${server.serverName} listeden kalıcı olarak silindi"
    }

    override fun wakeDiscoveredServer(server: DiscoveredServer) {
        controllerDirectoryClient?.sendWakeSignal(server.serverId)
        ui.status = "${server.serverName} cihazına uyandırma sinyali gönderildi..."
    }

    override fun requestFileThumb(file: RemoteFile) {
        if (ui.fileThumbs.containsKey(file.name)) return
        send("FILE_THUMB_REQ", 0) { put("name", file.name) }
    }

    override fun renameRemoteFile(oldName: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty() || clean == oldName) return
        send("FILE_RENAME_REQ", 1) {
            put("oldName", oldName)
            put("newName", clean)
        }
        ui.status = "Dosya adı değiştiriliyor: $clean"
    }

    override fun deleteRemoteFile(name: String) {
        send("FILE_DELETE_REQ", 1) { put("name", name) }
        ui.status = "Dosya siliniyor: $name"
    }

    override fun installRemoteApk(name: String, silentRoot: Boolean) {
        send("APK_INSTALL_REQ", 1) {
            put("name", name)
            put("silentRoot", silentRoot)
        }
        ui.status = if (silentRoot) "Root ile sessiz APK kurulumu başlatılıyor: $name" else "APK yükleyici açılıyor: $name"
    }

    override fun openSessionTab() {
        ui.openSessionNonce++
    }

    // ------------------------------------------------------------------ Bağlantı

    private fun connectToRoom(pin: String, role: String) {
        val clean = pin.filter { !it.isWhitespace() }
        if (clean.length < 8) {
            ui.status = "Geçersiz güvenlik kodu"
            return
        }
        stopChannelDiscovery()
        if (role == "controller") {
            activeControllerPin = clean
            roomStartedAt = System.currentTimeMillis()
            lastProbeAt = 0L
        }
        synchronized(SessionHolder) {
            SessionHolder.signalingClient?.disconnect(sendBye = false)
            SessionHolder.targetPeerConnected = false
            SessionHolder.sessionApproved = false
            SessionHolder.lastPeerSeenAt = 0L
            ui.resetSession(clearHistory = true)

            attachUiCallbacks()
            val client = SignalingClient(
                context = this,
                onMessage = { msg -> SessionHolder.uiMessageHandler?.invoke(msg) },
                onStatusChange = { st -> SessionHolder.uiStatusHandler?.invoke(st) },
                onConnectionLost = { SessionHolder.uiConnectionLostHandler?.invoke() },
                onRemoteVideoState = { active ->
                    runOnUiThread {
                        if (active) {
                            if (ui.remoteStreamExpected) {
                                ui.rtcVideoActive = true
                                ui.streamMode = "LIVE"
                            }
                        } else {
                            ui.rtcVideoActive = false
                        }
                    }
                },
                onRtcStateChange = { rtc, _ ->
                    SessionHolder.uiRtcStateHandler?.invoke(rtc)
                    if (rtc) {
                        runOnUiThread {
                            ui.peerConnected = true
                            ui.rtcConnected = true
                            stopChannelDiscovery()
                        }
                    }
                },
                onConnectFailed = { failedBroker ->
                    runOnUiThread {
                        if (!ui.roomActive) return@runOnUiThread
                        if (role == "controller" && ui.autoBroker && activeControllerPin.length >= 8) {
                            val next = SignalingClient.nextBrokerAfter(failedBroker)
                            if (next != failedBroker && next != ui.brokerUrl) {
                                SavedDevices.setBrokerUrl(this@MainActivity, next)
                                ui.brokerUrl = next
                                ui.status = "${SignalingClient.brokerLabel(failedBroker)} erişilemedi · ${SignalingClient.brokerLabel(next)} deneniyor..."
                                skipSavedBrokerLookup = true
                                connectToRoom(activeControllerPin, "controller")
                            } else {
                                startChannelDiscovery(activeControllerPin)
                            }
                        }
                    }
                }
            )
            ui.roomActive = true
            SessionHolder.activeRole = role
            SessionHolder.signalingClient = client
            ScreenCaptureService.signalingClient = client
            client.connect(clean, role, ui.brokerUrl)
        }
    }

    // ------------------------------------------------------------------ Gelen mesajlar

    private fun process(msg: JSONObject) {
        val isController = ui.role == "controller"
        val isTarget = !isController
        val type = msg.optString("type")

        val remoteVer = msg.optString("appVersion").trim()
        if (remoteVer.isNotEmpty()) {
            ui.remoteAppVersion = remoteVer
        }

        if (isTarget) {
            // Hedef cihazdaki tüm komutlar TargetConnectionService.handleTargetMessage() tarafından yürütülür.
            // MainActivity açıkken burada yalnızca arayüz durumu güncellenir (çift çalıştırma önlenir).
            when (type) {
                "peer-joined" -> {
                    if (ui.sessionApprovalRequired && !SessionHolder.sessionApproved) {
                        ui.pendingPeerApproval = true
                        ui.status = "Bağlantı onayı bekleniyor"
                    } else {
                        ui.peerConnected = true
                        ui.lastPeerSeenAt = System.currentTimeMillis()
                        ui.status = "Karşı cihaz bağlandı · ${SessionHolder.signalingClient?.connectionModeLabel() ?: "şifreli kanal"}"
                    }
                }
                "peer-ack" -> {
                    ui.peerConnected = true
                    ui.lastPeerSeenAt = System.currentTimeMillis()
                    ui.status = "Karşı cihaz bağlandı · ${SessionHolder.signalingClient?.connectionModeLabel() ?: "şifreli kanal"}"
                }
                "peer-bye" -> {
                    ui.resetSession(clearHistory = false)
                    ui.status = "Karşı cihaz bağlantıyı kesti"
                }
                "PING" -> {
                    if (!ui.sessionApprovalRequired || SessionHolder.sessionApproved) {
                        ui.peerConnected = true
                        ui.lastPeerSeenAt = System.currentTimeMillis()
                    }
                }

                "TOUCH_TAP" -> {
                    if (RemoteControlAccessibilityService.instance == null) {
                        ui.status = "Dokunma geldi ama Erişilebilirlik kapalı"
                    }
                }
                "CLIPBOARD_SET" -> ui.status = "Pano güncellendi"
                "QUALITY_SET" -> ui.status = "Yayın kalitesi: ${msg.optString("profile", "AUTO")}"
                "RING_ALARM" -> ui.status = "Cihazı bul zili çalıyor"
                "CHAT_MSG" -> {
                    ui.chat.add(ChatLine(false, msg.optString("text")))
                    if (ui.chat.size > 200) ui.chat.removeAt(0)
                    ui.status = "Yeni mesaj"
                }
            }
            return
        }

        if (type != "peer-bye") {
            val nowAlive = System.currentTimeMillis()
            ui.lastPeerSeenAt = nowAlive
            SessionHolder.lastPeerSeenAt = nowAlive
            if (ui.peerConnected) {
                ui.lastPongAt = nowAlive
            }
        }

        when (type) {
            "peer-joined" -> {
                val nowTs = System.currentTimeMillis()
                ui.peerConnected = true
                ui.lastPeerSeenAt = nowTs
                ui.lastPongAt = nowTs
                stopChannelDiscovery()
                if (activeControllerPin.length >= 8) {
                    ui.savedDevices = SavedDevices.updateBrokerForPin(this, activeControllerPin, ui.brokerUrl)
                }
                SessionHolder.targetPeerConnected = true
                SessionHolder.lastPeerSeenAt = ui.lastPeerSeenAt
                ui.status = "Karşı cihaz bağlandı · şifreli kanal aktif (${SignalingClient.brokerLabel(ui.brokerUrl)})"
                send("peer-ack")

            }
            "peer-ack" -> {
                val nowTs = System.currentTimeMillis()
                ui.peerConnected = true
                ui.lastPeerSeenAt = nowTs
                ui.lastPongAt = nowTs
                stopChannelDiscovery()
                if (activeControllerPin.length >= 8) {
                    ui.savedDevices = SavedDevices.updateBrokerForPin(this, activeControllerPin, ui.brokerUrl)
                }
                SessionHolder.targetPeerConnected = true
                SessionHolder.lastPeerSeenAt = ui.lastPeerSeenAt
                ui.status = "Karşı cihaz bağlandı · şifreli kanal aktif (${SignalingClient.brokerLabel(ui.brokerUrl)})"
                if (msg.has("screenSharing") || msg.has("cameraStreaming")) {
                    val screenOn = msg.optBoolean("screenSharing", false)
                    val camOn = msg.optBoolean("cameraStreaming", false)
                    val remoteActive = screenOn || camOn
                    ui.remoteStreamExpected = remoteActive
                    ui.camStreaming = camOn
                    if (remoteActive && SessionHolder.signalingClient?.hasRemoteVideoTrack() == true) {
                        ui.rtcVideoActive = true
                        ui.streamMode = "LIVE"
                    }
                }

            }
            "SESSION_PENDING" -> {
                stopChannelDiscovery()
                ui.status = msg.optString("reason", "Hedef cihazda onay bekleniyor")
            }
            "SESSION_REJECTED" -> {
                disconnect()
                ui.status = "Bağlantı hedef cihaz tarafından reddedildi"
            }
            "peer-bye" -> {
                SessionHolder.targetPeerConnected = false
                SessionHolder.sessionApproved = false
                ui.resetSession(clearHistory = false)
                ui.status = "Karşı cihaz bağlantıyı kesti"
            }
            "PING" -> {
                val ts = msg.optLong("ts")
                val nowTs = System.currentTimeMillis()
                ui.peerConnected = true
                ui.lastPeerSeenAt = nowTs
                ui.lastPongAt = nowTs
                SessionHolder.targetPeerConnected = true
                SessionHolder.lastPeerSeenAt = ui.lastPeerSeenAt
                send("PONG", 0) { put("ts", ts) }
            }
            "PONG" -> {
                val wasConnected = ui.peerConnected
                ui.peerConnected = true
                ui.lastPongAt = System.currentTimeMillis()
                ui.latencyMs = (ui.lastPongAt - msg.optLong("ts")).toInt().coerceAtLeast(0)
                if (!wasConnected) {
                    stopChannelDiscovery()
                    if (activeControllerPin.length >= 8) {
                        ui.savedDevices = SavedDevices.updateBrokerForPin(this, activeControllerPin, ui.brokerUrl)
                    }
                    ui.status = "Karşı cihaz bağlandı · şifreli kanal aktif (${SignalingClient.brokerLabel(ui.brokerUrl)})"
                }
            }
            "VIDEO_STARTED" -> {
                val kind = msg.optString("kind", "SCREEN")
                ui.remoteStreamExpected = true
                if (SessionHolder.signalingClient?.hasRemoteVideoTrack() == true) {
                    ui.rtcVideoActive = true
                    ui.streamMode = "LIVE"
                }
                if (kind == "CAMERA") {
                    ui.camStreaming = true
                }
            }
            "VIDEO_STOPPED" -> {
                ui.remoteStreamExpected = false
                ui.rtcVideoActive = false
                ui.camStreaming = false
                if (ui.streamMode == "LIVE") ui.streamMode = null
            }
            "SCREEN_FRAME" -> {
                val b64 = msg.optString("data")
                val mode = msg.optString("mode", "LIVE")
                if (b64.isNotEmpty() && !decodeExecutor.isShutdown && decodingFrame.compareAndSet(false, true)) {
                    decodeExecutor.execute {
                        try {
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) {
                                runOnUiThread {
                                    ui.frame = bmp
                                    ui.frameCounter++
                                    ui.streamMode = mode
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            decodingFrame.set(false)
                        }
                    }
                }
            }
            "CAMERA_PHOTO" -> {
                val b64 = msg.optString("data")
                if (b64.isNotEmpty() && !decodeExecutor.isShutdown) {
                    decodeExecutor.execute {
                        try {
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) {
                                runOnUiThread {
                                    ui.camPhoto = bmp
                                    ui.status = "Kamera fotoğrafı alındı"
                                }
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            "TELEMETRY" -> {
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
                if (msg.has("screenSharing") || msg.has("cameraStreaming")) {
                    val screenOn = msg.optBoolean("screenSharing", false)
                    val camOn = msg.optBoolean("cameraStreaming", false)
                    val remoteActive = screenOn || camOn
                    ui.remoteStreamExpected = remoteActive
                    ui.camStreaming = camOn
                    if (remoteActive && SessionHolder.signalingClient?.hasRemoteVideoTrack() == true) {
                        ui.rtcVideoActive = true
                        ui.streamMode = "LIVE"
                    } else if (!remoteActive && ui.rtcVideoActive) {
                        ui.rtcVideoActive = false
                        if (ui.streamMode == "LIVE") ui.streamMode = null
                    }
                }
            }
            "NOTIF_PUSH" -> {
                val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
                val nKey = msg.optString("key", "")
                val nApp = msg.optString("app", "Uygulama")
                val nTitle = msg.optString("title", "")
                val nText = msg.optString("text", "")
                val item = MirroredNotif(app = nApp, title = nTitle, text = nText, time = time, key = nKey)
                val existingIdx = ui.notifications.indexOfFirst {
                    (nKey.isNotEmpty() && it.key == nKey) ||
                        (it.app == nApp && it.title == nTitle && nTitle.isNotEmpty())
                }
                if (existingIdx >= 0) {
                    ui.notifications.removeAt(existingIdx)
                }
                ui.notifications.add(0, item)
                if (ui.notifications.size > 30) ui.notifications.removeAt(ui.notifications.lastIndex)
            }
            "TYPE_RES" -> {
                if (!msg.optBoolean("ok", false)) {
                    ui.status = "Hedefte yazılabilir bir alan odakta değil (parola alanları desteklenmez)"
                }
            }
            "CLIPBOARD_RES" -> {
                val txt = msg.optString("text")
                ui.remoteClipboard = txt
                ui.status = if (txt.isEmpty()) "Hedef pano boş veya erişim kısıtlı" else "Hedef pano alındı"
            }
            "TORCH_RES" -> {
                ui.torchOn = msg.optBoolean("on", false)
                ui.status = if (!msg.optBoolean("ok", false)) "Fener desteklenmiyor" else if (ui.torchOn) "Hedef fener açıldı" else "Hedef fener kapatıldı"
            }
            "APP_LIST_RES" -> {
                val arr = msg.optJSONArray("apps")
                val list = mutableListOf<RemoteApp>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        list.add(RemoteApp(o.optString("label"), o.optString("pkg")))
                    }
                }
                ui.apps = list
                ui.status = "${list.size} uygulama listelendi"
            }
            "APP_LAUNCH_RES" -> {
                ui.status = if (msg.optBoolean("ok", false)) "Uygulama açıldı" else "Uygulama açılamadı"
            }
            "AUDIO_LISTEN_RES" -> {
                val ok = msg.optBoolean("ok", false)
                val enabled = msg.optBoolean("enabled", false)
                ui.remoteAudioListening = ok && enabled
                SessionHolder.signalingClient?.setRemoteAudioEnabled(ok && enabled)
                ui.status = if (!ok) {
                    msg.optString("reason", "Ortam dinleme başlatılamadı")
                } else if (enabled) {
                    "Ortam dinleme aktif"
                } else {
                    "Ortam dinleme kapalı"
                }
            }
            "RTC_RESTART_REQ" -> {
                SessionHolder.signalingClient?.restartIce()
            }
            "CAMERA_BLOCKED" -> {
                ui.camStreaming = false
                ui.status = msg.optString("reason", "Görüşme nedeniyle kamera engellendi")
            }
            "CAMERA_FRAME" -> {
                val b64 = msg.optString("data")
                if (b64.isNotEmpty() && !decodeExecutor.isShutdown) {
                    decodeExecutor.execute {
                        try {
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) {
                                runOnUiThread { ui.camPhoto = bmp }
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            "FILE_LIST_RES" -> {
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
            "FILE_ERR" -> {
                ui.downloading = null
                ui.incoming = null
                ui.status = msg.optString("reason", "Dosya alınamadı")
            }
            "FILE_CHUNK" -> receiveChunk(msg)
            "FILE_DONE" -> handleFileDone(msg)
            "FILE_THUMB_RES" -> {
                val name = msg.optString("name")
                val b64 = msg.optString("data")
                if (name.isNotEmpty() && b64.isNotEmpty()) {
                    decodeExecutor.execute {
                        try {
                            val bytes = Base64.decode(b64, Base64.DEFAULT)
                            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            if (bmp != null) {
                                runOnUiThread { ui.fileThumbs[name] = bmp }
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            "FILE_OP_RES" -> {
                val ok = msg.optBoolean("ok", false)
                val op = msg.optString("op")
                ui.status = when {
                    ok && op == "rename" -> "Yeniden adlandırıldı: ${msg.optString("newName")}"
                    ok && op == "delete" -> "Silindi: ${msg.optString("name")}"
                    else -> "Dosya işlemi başarısız: ${msg.optString("name")}"
                }
            }
            "APK_INSTALL_RES" -> {
                ui.status = msg.optString("reason", if (msg.optBoolean("ok")) "APK kurulumu başlatıldı" else "APK kurulumu başarısız")
            }
            "FILE_PUSH_RES" -> {
                ui.pushingFile = null
                ui.pushProgress = null
                ui.pushRequestedAt = 0L
                ui.status = if (msg.optBoolean("ok", false)) {
                    "Hedefe kaydedildi: ${msg.optString("path")}"
                } else {
                    "Dosya gönderilemedi: ${msg.optString("reason")}"
                }
            }
            "CHAT_MSG" -> {
                ui.chat.add(ChatLine(false, msg.optString("text")))
                if (ui.chat.size > 200) ui.chat.removeAt(0)
                ui.status = "Yeni mesaj"
            }
        }
    }

    // ------------------------------------------------------------------ Dosya aktarımı

    private fun receiveChunk(msg: JSONObject) {
        val name = msg.optString("name")
        val idx = msg.optInt("idx", -1)
        val total = msg.optInt("total", -1)
        val b64 = msg.optString("data")
        if (idx < 0 || idx >= MAX_CHUNKS || name != ui.downloading || b64.isEmpty()) return

        ui.lastChunkAt = System.currentTimeMillis()
        val existing = ui.incoming
        val inc = if (existing != null && existing.name == name) {
            if (total > 0 && existing.expectedTotal <= 0) existing.expectedTotal = total
            existing
        } else {
            IncomingFile(name, total).also { ui.incoming = it }
        }

        if (!fileExecutor.isShutdown) {
            fileExecutor.execute {
                try {
                    if (!inc.chunks.containsKey(idx)) {
                        inc.chunks[idx] = Base64.decode(b64, Base64.DEFAULT)
                        val count = inc.chunks.size
                        runOnUiThread {
                            inc.received = count
                            if (inc.expectedTotal > 0 && count >= inc.expectedTotal) {
                                finalizeDownload(name, inc.expectedTotal, inc)
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun handleFileDone(msg: JSONObject) {
        val name = msg.optString("name")
        val totalChunks = msg.optInt("totalChunks", 0)
        if (name != ui.downloading || totalChunks < 0) return
        if (!fileExecutor.isShutdown) {
            fileExecutor.execute {
                runOnUiThread {
                    if (name != ui.downloading) return@runOnUiThread
                    val existing = ui.incoming
                    val inc = if (existing != null && existing.name == name) {
                        existing
                    } else {
                        IncomingFile(name, totalChunks).also { ui.incoming = it }
                    }
                    inc.expectedTotal = totalChunks
                    if (inc.chunks.size >= totalChunks) {
                        finalizeDownload(name, totalChunks, inc)
                    }
                }
            }
        }
    }

    private fun finalizeDownload(name: String, totalChunks: Int, inc: IncomingFile) {
        if (ui.downloading != name) return
        ui.downloading = null
        ui.incoming = null
        fileExecutor.execute {
            var complete = true
            for (i in 0 until totalChunks) {
                if (inc.chunks[i] == null) {
                    complete = false
                    break
                }
            }
            if (!complete) {
                inc.chunks.clear()
                runOnUiThread { ui.status = "Dosya eksik geldi, tekrar deneyin" }
                return@execute
            }
            val saved = FileSaver.saveFromChunks(this, name, totalChunks) { idx -> inc.chunks[idx] }
            inc.chunks.clear()
            runOnUiThread {
                ui.status = if (saved != null) "İndirildi: $saved" else "Dosya kaydedilemedi"
            }
        }
    }

    private fun sendFileToTarget(uri: Uri) {
        var displayName = "dosya_${System.currentTimeMillis()}"
        var fileSize = -1L
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nIdx >= 0 && !c.isNull(nIdx)) displayName = c.getString(nIdx)
                if (sIdx >= 0 && !c.isNull(sIdx)) fileSize = c.getLong(sIdx)
            }
        }
        if (fileSize > MAX_FILE_BYTES) {
            ui.status = "Dosya 20 MB sınırını aşıyor"
            return
        }
        cancelPush = false
        ui.pushingFile = displayName
        ui.pushProgress = 0
        ui.pushRequestedAt = System.currentTimeMillis()
        ui.status = "Hedefe gönderiliyor: $displayName"
        worker.execute {
            val client = SessionHolder.signalingClient
            if (client == null) {
                runOnUiThread { ui.pushingFile = null; ui.pushProgress = null; ui.pushRequestedAt = 0L; ui.status = "Bağlantı yok" }
                return@execute
            }
            try {
                val input = contentResolver.openInputStream(uri)
                if (input == null) {
                    runOnUiThread { ui.pushingFile = null; ui.pushProgress = null; ui.pushRequestedAt = 0L; ui.status = "Dosya açılamadı" }
                    return@execute
                }
                val buf = ByteArray(CHUNK_SIZE)
                var idx = 0
                var sentBytes = 0L
                input.use { stream ->
                    while (true) {
                        if (cancelPush) {
                            runOnUiThread { ui.pushingFile = null; ui.pushProgress = null; ui.pushRequestedAt = 0L }
                            return@execute
                        }
                        val read = stream.read(buf)
                        if (read <= 0) break
                        sentBytes += read
                        if (sentBytes > MAX_FILE_BYTES) {
                            runOnUiThread { ui.pushingFile = null; ui.pushProgress = null; ui.pushRequestedAt = 0L; ui.status = "Dosya 20 MB sınırını aşıyor" }
                            return@execute
                        }
                        var waitMs = 0
                        while (client.isDataChannelOpen() && client.getBufferedAmount() > 1_048_576L && !cancelPush && waitMs < 5000) {
                            try { Thread.sleep(15) } catch (_: InterruptedException) { break }
                            waitMs += 15
                        }
                        if (cancelPush) {
                            runOnUiThread { ui.pushingFile = null; ui.pushProgress = null; ui.pushRequestedAt = 0L }
                            return@execute
                        }
                        val b64 = Base64.encodeToString(buf, 0, read, Base64.NO_WRAP)
                        val ok = client.sendBlocking(JSONObject().apply {
                            put("type", "FILE_PUSH_CHUNK")
                            put("name", displayName)
                            put("idx", idx)
                            put("data", b64)
                        })
                        if (!ok) {
                            runOnUiThread { ui.pushingFile = null; ui.pushProgress = null; ui.pushRequestedAt = 0L; ui.status = "Gönderim yarıda kesildi" }
                            return@execute
                        }
                        val nowPush = System.currentTimeMillis()
                        val pct = if (fileSize > 0L) ((sentBytes * 100) / fileSize).toInt().coerceIn(0, 99) else null
                        runOnUiThread {
                            ui.pushRequestedAt = nowPush
                            if (pct != null) ui.pushProgress = pct
                        }
                        idx++
                        if (!client.isDataChannelOpen() && idx % 10 == 0) Thread.sleep(20)
                    }
                }
                if (cancelPush) return@execute
                client.sendBlocking(JSONObject().apply {
                    put("type", "FILE_PUSH_DONE")
                    put("name", displayName)
                    put("totalChunks", idx)
                })
                runOnUiThread { ui.pushProgress = 100 }
            } catch (e: Exception) {
                runOnUiThread { ui.pushingFile = null; ui.pushProgress = null; ui.pushRequestedAt = 0L; ui.status = "Gönderim hatası: ${e.message}" }
            }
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

    private fun hasActiveInternet(): Boolean {
        return try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    private fun registerControllerNetworkWatchdog() {
        try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val handle = network.networkHandle
                    val switched = lastNetId != -1L && lastNetId != handle
                    lastNetId = handle
                    mainHandler.postDelayed({
                        if (ui.accountEmail.isNotEmpty()) {
                            controllerDirectoryClient?.refreshController(ui.brokerUrl)
                        }
                        val client = SessionHolder.signalingClient
                        if (ui.roomActive && client != null) {
                            if (switched) {
                                ui.status = "Ağ değişti · Bağlantı sessizce yenileniyor..."
                            }
                            if (!client.isMqttConnected() && !client.isConnecting()) {
                                client.reconnectIfNeeded(forceRecreate = switched)
                            }
                            if (switched && (client.isRtcConnected() || ui.peerConnected)) {
                                client.restartIce()
                            }
                        }
                    }, 400L)
                }
            }
            cm.registerDefaultNetworkCallback(cb)
            controllerNetCallback = cb
        } catch (_: Exception) {}
    }

    private companion object {
        const val CHUNK_SIZE = 24 * 1024
        const val MAX_FILE_BYTES = 20L * 1024L * 1024L
        const val MAX_CHUNKS = 1000
    }
}
