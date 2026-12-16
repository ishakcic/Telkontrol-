package com.droidlink.remote.service

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.droidlink.remote.network.AccountDirectoryClient
import com.droidlink.remote.network.SignalingClient
import com.droidlink.remote.ui.MainActivity
import com.droidlink.remote.ui.SessionHolder
import org.json.JSONObject
import java.util.concurrent.Executors

class TargetConnectionService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newCachedThreadPool()
    private var wakeLock: PowerManager.WakeLock? = null
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private var reqNetCallback: ConnectivityManager.NetworkCallback? = null
    private var tick = 0
    @Volatile private var lastFailoverAt = 0L
    @Volatile private var directoryClient: AccountDirectoryClient? = null
    @Volatile private var directoryEmail: String = ""
    @Volatile private var lastTransport: String = ""

    private val bgTicker = object : Runnable {
        override fun run() {
            tick++
            val now = System.currentTimeMillis()

            if (tick % 1800 == 0) {
                renewWakeLock()
            }

            if (SessionHolder.targetPeerConnected && SessionHolder.lastPeerSeenAt > 0L &&
                now - SessionHolder.lastPeerSeenAt > 15_000L
            ) {
                SessionHolder.targetPeerConnected = false
                SessionHolder.sessionApproved = false
                SessionHolder.uiConnectionLostHandler?.invoke()
                SessionHolder.uiStatusHandler?.invoke("Bağlı · Karşı cihaz bekleniyor")
            }

            if (SavedDevices.getSavedRole(this@TargetConnectionService) == "target" &&
                SavedDevices.isAutoConnectEnabled(this@TargetConnectionService) &&
                tick % 5 == 0
            ) {
                val client = SessionHolder.signalingClient
                if (client == null) {
                    ensureConnected()
                } else if (!client.isMqttConnected() && !client.isRtcConnected()) {
                    if (hasActiveInternet()) {
                        val downMs = client.disconnectedDurationMs()
                        if (SavedDevices.isAutoBrokerEnabled(this@TargetConnectionService) &&
                            downMs > 6_000L && now - lastFailoverAt > 8_000L
                        ) {
                            failoverToNextBroker("Otomatik broker geçişi")
                        } else {
                            client.reconnectIfNeeded(forceRecreate = downMs > 5_000L)
                        }
                    }
                } else if (!client.isMqttConnected() && client.isRtcConnected() && tick % 15 == 0 && hasActiveInternet()) {
                    client.reconnectIfNeeded(forceRecreate = false)
                }
            }

            if (SavedDevices.getSavedRole(this@TargetConnectionService) == "target" &&
                SessionHolder.signalingClient != null
            ) {
                val inCall = CallGuard.isInCall(this@TargetConnectionService)
                val protectActive = SavedDevices.isCallProtectEnabled(this@TargetConnectionService) && inCall
                ScreenCaptureService.callProtected = protectActive

                if (inCall && (CameraCaptureHelper.isStreaming() || CameraStreamService.isRunning)) {
                    try {
                        stopService(Intent(this@TargetConnectionService, CameraStreamService::class.java))
                    } catch (_: Exception) {
                    }
                    sendSignal("CAMERA_BLOCKED") {
                        put("reason", "Hedef cihazda görüntülü/sesli görüşme başladı — kamera durduruldu")
                    }
                }

                if (!SessionHolder.targetPeerConnected && tick % 3 == 0 && SessionHolder.signalingClient?.isConnected() == true) {
                    sendSignal("peer-joined", 1) { put("role", "target") }
                }
                if (SessionHolder.targetPeerConnected && tick % 5 == 0) {
                    SessionHolder.signalingClient?.sendSignal(
                        DeviceTelemetry.collect(this@TargetConnectionService, protectActive),
                        0
                    )
                }

                val fallbackDue = if (protectActive) (tick % 3 == 0) else true
                if (SessionHolder.targetPeerConnected && !ScreenCaptureService.isRunning &&
                    !CameraStreamService.isRunning && fallbackDue && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ) {
                    RemoteControlAccessibilityService.instance?.captureFallbackFrame { b64 ->
                        SessionHolder.signalingClient?.sendSignal(JSONObject().apply {
                            put("type", "SCREEN_FRAME")
                            put("mode", "FALLBACK")
                            put("data", b64)
                        }, 0)
                    }
                }
            }
            if (tick % 20 == 0 && SavedDevices.getSavedRole(this@TargetConnectionService) == "target") {
                val email = SavedDevices.getAccountEmail(this@TargetConnectionService)
                val pass = SavedDevices.getAccountPassword(this@TargetConnectionService)
                val credKey = "$email|$pass"
                if (email.isNotEmpty() && pass.length >= 6) {
                    if (directoryClient == null || directoryEmail != credKey) {
                        syncDirectoryClient()
                    } else {
                        directoryClient?.refreshServerPresence()
                    }
                }
            }
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        renewWakeLock()
        registerNetworkWatchdog()
        ServiceWatchdogJobService.schedule(this)
        ServiceWatchdogJobService.scheduleOnNetwork(this)
        mainHandler.post(bgTicker)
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

    private fun renewWakeLock() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DriodGPP::TargetKeepAlive")
            }
            wakeLock?.let { wl ->
                if (wl.isHeld) wl.release()
                wl.acquire(2 * 60 * 60 * 1000L)
            }
        } catch (_: Exception) {
        }
    }

    private fun triggerReconnectOnNetwork() {
        if (SavedDevices.getSavedRole(this) != "target" || !SavedDevices.isAutoConnectEnabled(this)) return
        lastFailoverAt = 0L
        mainHandler.postDelayed({
            if (!hasActiveInternet()) return@postDelayed
            val client = SessionHolder.signalingClient
            if (client == null) {
                ensureConnected()
            } else {
                if (!client.isMqttConnected() && !client.isConnecting()) {
                    client.reconnectIfNeeded(forceRecreate = true)
                }
                if (client.isRtcConnected()) {
                    sendSignal("RTC_RESTART_REQ")
                }
            }
        }, 600L)
    }

    private fun registerNetworkWatchdog() {
        try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            val defaultCb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    triggerReconnectOnNetwork()
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    val hasNet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    val transport = when {
                        networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
                        networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELL"
                        else -> "OTHER"
                    }
                    val transportSwitched = lastTransport.isNotEmpty() && lastTransport != transport
                    lastTransport = transport
                    if (hasNet && SavedDevices.getSavedRole(this@TargetConnectionService) == "target" &&
                        SavedDevices.isAutoConnectEnabled(this@TargetConnectionService)
                    ) {
                        val client = SessionHolder.signalingClient
                        if (client == null) {
                            mainHandler.postDelayed({ ensureConnected() }, 350L)
                        } else if (transportSwitched) {
                            SessionHolder.uiStatusHandler?.invoke("Ağ geçişi ($transport) · Bağlantı yenileniyor...")
                            mainHandler.postDelayed({
                                client.reconnectIfNeeded(forceRecreate = true)
                                if (client.isRtcConnected()) sendSignal("RTC_RESTART_REQ")
                                directoryClient?.refreshServerPresence()
                            }, 350L)
                        } else if (!client.isMqttConnected() && !client.isConnecting()) {
                            mainHandler.postDelayed({ client.reconnectIfNeeded(forceRecreate = true) }, 350L)
                        }
                    }
                }

                override fun onLost(network: Network) {
                    ServiceWatchdogJobService.scheduleOnNetwork(this@TargetConnectionService)
                }
            }
            cm.registerDefaultNetworkCallback(defaultCb)
            netCallback = defaultCb

            val reqCb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    triggerReconnectOnNetwork()
                }
            }
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, reqCb)
            reqNetCallback = reqCb
        } catch (_: Exception) {
        }
    }

    private fun buildForegroundNotification(): Notification {
        createChannel()
        val stealth = SavedDevices.isStealthNotification(this)
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(if (stealth) "Sistem Senkronizasyonu" else "DriodGPP Server Hazır")
            .setContentText(if (stealth) "Arka plan servisi hazır" else "Uzaktan bağlantı için arka planda her zaman hazır")
            .setSmallIcon(if (stealth) android.R.drawable.stat_notify_sync else android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    @Volatile private var micFgsActive = false

    private fun startOrUpdateForeground() {
        val notif = buildForegroundNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasMic = micFgsActive && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && hasMic) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
            try {
                startForeground(NOTIFICATION_ID, notif, fgsType)
            } catch (_: SecurityException) {
                try {
                    startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } catch (_: Exception) {
                }
            }
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startOrUpdateForeground()

        when (intent?.action) {
            ACTION_RECONNECT -> {
                reconnectFresh()
                syncDirectoryClient()
            }
            ACTION_REFRESH_DIRECTORY -> {
                ensureConnected()
                syncDirectoryClient()
            }
            else -> {
                ensureConnected()
                syncDirectoryClient()
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (SavedDevices.getSavedRole(this) == "target" && SavedDevices.isAutoConnectEnabled(this)) {
            try {
                val restartIntent = Intent(applicationContext, TargetConnectionService::class.java)
                val pi = PendingIntent.getForegroundService(
                    applicationContext,
                    16009,
                    restartIntent,
                    PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
                )
                val am = getSystemService(ALARM_SERVICE) as AlarmManager
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 1200L, pi)
            } catch (_: Exception) {
            }
        }
    }

    private fun reconnectFresh() {
        synchronized(SessionHolder) {
            SessionHolder.signalingClient?.disconnect(sendBye = false)
            SessionHolder.signalingClient = null
            ScreenCaptureService.signalingClient = null
            SessionHolder.targetPeerConnected = false
            SessionHolder.sessionApproved = false
            SessionHolder.lastPeerSeenAt = 0L
        }
        ensureConnected()
    }

    private fun failoverToNextBroker(reason: String) {
        if (!hasActiveInternet()) return
        val now = System.currentTimeMillis()
        if (now - lastFailoverAt < 12_000L) return
        lastFailoverAt = now
        val current = SavedDevices.getBrokerUrl(this)
        val next = SignalingClient.nextBrokerAfter(current)
        if (next == current) return
        SavedDevices.setBrokerUrl(this, next)
        SessionHolder.uiBrokerChangedHandler?.invoke(next)
        syncDirectoryClient()
        SessionHolder.uiStatusHandler?.invoke("$reason · ${SignalingClient.brokerLabel(next)} kanalına geçiliyor...")
        synchronized(SessionHolder) {
            SessionHolder.signalingClient?.disconnect(sendBye = false)
            SessionHolder.signalingClient = null
            ScreenCaptureService.signalingClient = null
        }
        ensureConnected()
    }

    private fun syncDirectoryClient() {
        if (SavedDevices.getSavedRole(this) != "target") return
        val email = SavedDevices.getAccountEmail(this)
        val pass = SavedDevices.getAccountPassword(this)
        val credKey = "$email|$pass"
        if (email.isEmpty() || pass.length < 6) {
            directoryClient?.close(publishOffline = true)
            directoryClient = null
            directoryEmail = ""
            SessionHolder.directoryStatus = ""
            SessionHolder.uiDirectoryStatusHandler?.invoke("")
            return
        }
        if (directoryClient == null || directoryEmail != credKey) {
            directoryClient?.close(publishOffline = true)
            directoryClient = AccountDirectoryClient(
                email = email,
                password = pass,
                role = "target",
                onStatusLog = { st ->
                    SessionHolder.directoryStatus = st
                    SessionHolder.uiDirectoryStatusHandler?.invoke(st)
                },
                onRenameRequested = { nextName ->
                    SavedDevices.setServerName(this, nextName)
                    SessionHolder.uiStatusHandler?.invoke("Server adı uzaktan güncellendi: $nextName")
                },
                onWakeRequested = {
                    mainHandler.post {
                        renewWakeLock()
                        ensureConnected()
                        SessionHolder.signalingClient?.reconnectIfNeeded(forceRecreate = false)
                        directoryClient?.refreshServerPresence()
                    }
                }
            )
            directoryEmail = credKey
        }
        directoryClient?.startOrUpdateServer(
            id = SavedDevices.getOrCreateServerId(this),
            name = SavedDevices.getServerName(this),
            model = Build.MODEL ?: "Android",
            pin = SavedDevices.getOrCreateTargetPin(this),
            brokerUrl = SavedDevices.getBrokerUrl(this)
        )
    }

    private fun ensureConnected() {
        if (SavedDevices.getSavedRole(this) != "target") return
        synchronized(SessionHolder) {
            if (SessionHolder.signalingClient != null) return
            val pin = SavedDevices.getOrCreateTargetPin(this)
            val broker = SavedDevices.getBrokerUrl(this)
            val client = SignalingClient(
                context = this@TargetConnectionService,
                onMessage = { msg ->
                    mainHandler.post {
                        handleTargetMessage(msg)
                        SessionHolder.uiMessageHandler?.invoke(msg)
                    }
                },
                onStatusChange = { st ->
                    SessionHolder.uiStatusHandler?.invoke(st)
                },
                onConnectionLost = {
                    if (SessionHolder.signalingClient?.isRtcConnected() != true) {
                        SessionHolder.targetPeerConnected = false
                        SessionHolder.sessionApproved = false
                        SessionHolder.uiConnectionLostHandler?.invoke()
                    }
                },
                onConnectFailed = { failedBroker ->
                    if (SavedDevices.isAutoBrokerEnabled(this@TargetConnectionService) &&
                        SavedDevices.isAutoConnectEnabled(this@TargetConnectionService) &&
                        hasActiveInternet()
                    ) {
                        mainHandler.postDelayed({
                            val cur = SessionHolder.signalingClient
                            if (cur != null && !cur.isConnected() && cur.currentBrokerUrl() == failedBroker) {
                                failoverToNextBroker("${SignalingClient.brokerLabel(failedBroker)} erişilemedi")
                            }
                        }, 1500L)
                    }
                },
                onRtcStateChange = { rtcConnected, _ ->
                    SessionHolder.uiRtcStateHandler?.invoke(rtcConnected)
                }
            )
            SessionHolder.activeRole = "target"
            SessionHolder.signalingClient = client
            ScreenCaptureService.signalingClient = client
            if (ScreenCaptureService.isRunning) {
                ScreenCaptureService.rebindSignalingClient(this@TargetConnectionService, client)
            }
            client.connect(pin, "target", broker)
        }
    }

    private fun sendSignal(type: String, qos: Int = 1, build: JSONObject.() -> Unit = {}) {
        val payload = JSONObject().put("type", type)
        payload.build()
        SessionHolder.signalingClient?.sendSignal(payload, qos)
    }

    private fun showApprovalNotification() {
        try {
            val openIntent = PendingIntent.getActivity(
                this,
                16011,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Bağlantı Onayı Bekleniyor")
                .setContentText("Bir kontrolcü cihaz bağlanmak istiyor. Onaylamak için dokunun.")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            getSystemService(NotificationManager::class.java).notify(APPROVAL_NOTIF_ID, notif)
        } catch (_: Exception) {
        }
    }

    private fun pushInitialFrameAndAck() {
        sendSignal("peer-ack") {
            put("screenSharing", ScreenCaptureService.isRunning)
            put("cameraStreaming", CameraStreamService.isRunning)
        }
        if (ScreenCaptureService.isRunning) {
            ScreenCaptureService.resendLastFrame()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            RemoteControlAccessibilityService.instance?.captureFallbackFrame { b64 ->
                sendSignal("SCREEN_FRAME", 0) {
                    put("mode", "FALLBACK")
                    put("data", b64)
                }
            }
        }
    }

    private fun handleTargetMessage(msg: JSONObject) {
        val type = msg.optString("type")
        if (type == "PROBE") {
            sendSignal("PROBE_ACK", 0) { put("role", "target") }
            return
        }

        val approvalRequired = SavedDevices.isSessionApprovalRequired(this)
        if (approvalRequired && !SessionHolder.sessionApproved &&
            type !in setOf("peer-joined", "peer-ack", "peer-bye", "PING", "PONG")
        ) {
            sendSignal("SESSION_PENDING") { put("reason", "Hedef cihazda oturum onayı bekleniyor") }
            return
        }

        if (type != "peer-bye" && (!approvalRequired || SessionHolder.sessionApproved)) {
            SessionHolder.lastPeerSeenAt = System.currentTimeMillis()
        }

        val remoteVer = msg.optString("appVersion").trim()
        if (remoteVer.isNotEmpty()) {
            SessionHolder.remoteAppVersion = remoteVer
        }

        when (type) {
            "peer-joined" -> {
                if (approvalRequired && !SessionHolder.sessionApproved) {
                    SessionHolder.targetPeerConnected = false
                    SessionHolder.sessionApproved = false
                    SessionHolder.pendingPeerApproval = true
                    if (SessionHolder.uiMessageHandler == null) {
                        showApprovalNotification()
                    }
                    sendSignal("SESSION_PENDING") {
                        put("reason", "Hedef cihazda bağlantı onayı bekleniyor — uygulamayı açın")
                    }
                    return
                }
                SessionHolder.targetPeerConnected = true
                SessionHolder.lastPeerSeenAt = System.currentTimeMillis()
                pushInitialFrameAndAck()
            }
            "peer-ack" -> {
                SessionHolder.targetPeerConnected = true
                SessionHolder.lastPeerSeenAt = System.currentTimeMillis()
            }
            "peer-bye" -> {
                SessionHolder.targetPeerConnected = false
                SessionHolder.sessionApproved = false
                SessionHolder.pendingPeerApproval = false
                SessionHolder.remoteAppVersion = null
                micFgsActive = false
                try { startOrUpdateForeground() } catch (_: Exception) {}
                SessionHolder.signalingClient?.setMicEnabled(false)
                SessionHolder.signalingClient?.setRemoteAudioEnabled(false)
            }
            "PING" -> {
                if (approvalRequired && !SessionHolder.sessionApproved) return
                val wasConnected = SessionHolder.targetPeerConnected
                SessionHolder.targetPeerConnected = true
                SessionHolder.lastPeerSeenAt = System.currentTimeMillis()
                val ts = msg.optLong("ts")
                val rttMs = msg.optInt("lastLatencyMs", -1).takeIf { it >= 0 }
                ScreenCaptureService.currentLatencyMs = rttMs
                if (rttMs != null) {
                    SessionHolder.signalingClient?.applyAdaptiveBitrate(rttMs, msg.optInt("lastKbps", 0))
                }
                sendSignal("PONG", 0) { put("ts", ts) }
                if (!wasConnected) {
                    pushInitialFrameAndAck()
                }
            }
            "SCREEN_SHARE_START_REQ" -> {
                if (CameraStreamService.isRunning) {
                    try { stopService(Intent(this, CameraStreamService::class.java)) } catch (_: Exception) {}
                }
                if (ScreenCaptureService.isRunning) {
                    ScreenCaptureService.resendLastFrame()
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    RemoteControlAccessibilityService.instance?.captureFallbackFrame { b64 ->
                        sendSignal("SCREEN_FRAME", 0) {
                            put("mode", "FALLBACK")
                            put("data", b64)
                        }
                    }
                }
            }
            "TOUCH_TAP" -> {
                val duration = msg.optLong("durationMs", 60L).coerceIn(40L, 1200L)
                RemoteControlAccessibilityService.instance?.performTap(
                    msg.optDouble("xRatio", 0.5).toFloat(),
                    msg.optDouble("yRatio", 0.5).toFloat(),
                    duration
                )
            }
            "TOUCH_SWIPE" -> {
                RemoteControlAccessibilityService.instance?.performSwipe(
                    msg.optDouble("x1", 0.5).toFloat(),
                    msg.optDouble("y1", 0.7).toFloat(),
                    msg.optDouble("x2", 0.5).toFloat(),
                    msg.optDouble("y2", 0.3).toFloat()
                )
            }
            "SYSTEM_ACTION" -> {
                RemoteControlAccessibilityService.instance?.executeSystemAction(msg.optString("action"))
            }
            "TYPE_TEXT" -> {
                val ok = RemoteControlAccessibilityService.instance?.typeText(msg.optString("text")) ?: false
                sendSignal("TYPE_RES") { put("ok", ok) }
            }
            "TYPE_KEY" -> {
                val acc = RemoteControlAccessibilityService.instance
                val ok = when (msg.optString("key")) {
                    "DEL" -> acc?.deleteLast() ?: false
                    "ENTER" -> acc?.pressEnter() ?: false
                    else -> false
                }
                sendSignal("TYPE_RES") { put("ok", ok) }
            }
            "CLIPBOARD_SET" -> {
                try {
                    val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("DriodGPP", msg.optString("text")))
                } catch (_: Exception) {
                }
            }
            "CLIPBOARD_GET_REQ" -> {
                try {
                    val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    val txt = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
                    sendSignal("CLIPBOARD_RES") { put("text", txt.take(4000)) }
                } catch (_: Exception) {
                    sendSignal("CLIPBOARD_RES") { put("text", "") }
                }
            }
            "AUDIO_ACTION" -> {
                TargetCommandHelper.adjustAudio(this, msg.optString("action"))
            }
            "AUDIO_LISTEN_SET" -> {
                val enabled = msg.optBoolean("enabled", false)
                val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                if (!enabled) {
                    micFgsActive = false
                    try { startOrUpdateForeground() } catch (_: Exception) {}
                    SessionHolder.signalingClient?.setMicEnabled(false)
                    sendSignal("AUDIO_LISTEN_RES") { put("enabled", false); put("ok", true) }
                } else if (hasMic) {
                    micFgsActive = true
                    try { startOrUpdateForeground() } catch (_: Exception) {}
                    SessionHolder.signalingClient?.setMicEnabled(true)
                    sendSignal("AUDIO_LISTEN_RES") { put("enabled", true); put("ok", true) }
                } else {
                    SessionHolder.signalingClient?.setMicEnabled(false)
                    sendSignal("AUDIO_LISTEN_RES") {
                        put("enabled", false)
                        put("ok", false)
                        put("reason", "Hedef cihazda mikrofon izni verilmemiş")
                    }
                }
            }
            "AUDIO_PTT_SET" -> {
                val enabled = msg.optBoolean("enabled", false)
                SessionHolder.signalingClient?.setRemoteAudioEnabled(enabled)
            }
            "TORCH_SET" -> {
                val on = msg.optBoolean("on", false)
                val ok = CameraCaptureHelper.setTorch(this, on)
                sendSignal("TORCH_RES") { put("on", CameraCaptureHelper.torchOn); put("ok", ok) }
            }
            "APP_LIST_REQ" -> {
                worker.execute {
                    val arr = TargetCommandHelper.listInstalledApps(this)
                    sendSignal("APP_LIST_RES", 1) { put("apps", arr) }
                }
            }
            "APP_LAUNCH_REQ" -> {
                val ok = TargetCommandHelper.launchApp(this, msg.optString("pkg"))
                sendSignal("APP_LAUNCH_RES") { put("ok", ok); put("pkg", msg.optString("pkg")) }
            }
            "QUALITY_SET" -> {
                val prof = msg.optString("profile", "AUTO")
                ScreenCaptureService.applyQualityLive(this, prof)
            }
            "CAMERA_STREAM_START" -> {
                if (CallGuard.isInCall(this)) {
                    sendSignal("CAMERA_BLOCKED") { put("reason", "Hedef cihazda görüşme aktif — kamera açılmadı") }
                } else {
                    if (ScreenCaptureService.isRunning) {
                        try { stopService(Intent(this, ScreenCaptureService::class.java)) } catch (_: Exception) {}
                    }
                    val useFront = msg.optString("lens", "BACK") == "FRONT"
                    try {
                        ContextCompat.startForegroundService(
                            this,
                            Intent(this, CameraStreamService::class.java).putExtra(CameraStreamService.EXTRA_FRONT, useFront)
                        )
                    } catch (e: Exception) {
                        sendSignal("CAMERA_BLOCKED") {
                            put("reason", "Arka plan kamera kısıtı (${e.javaClass.simpleName}) · Tek kare çekimi kullanın veya uygulamayı açın")
                        }
                    }
                }
            }
            "CAMERA_STREAM_STOP" -> {
                try {
                    stopService(Intent(this, CameraStreamService::class.java))
                } catch (_: Exception) {
                }
            }
            "CAMERA_REQ" -> {
                if (CallGuard.isInCall(this)) {
                    sendSignal("CAMERA_BLOCKED") { put("reason", "Hedef cihazda görüşme aktif — kamera engellendi") }
                } else {
                    val useFront = msg.optString("lens", "BACK") == "FRONT"
                    CameraCaptureHelper.captureSinglePhotoBase64(
                        context = this,
                        useFront = useFront,
                        onResult = { b64 ->
                            if (b64 != null) {
                                sendSignal("CAMERA_PHOTO", 1) { put("data", b64) }
                            }
                        },
                        onError = { err ->
                            sendSignal("CAMERA_BLOCKED") { put("reason", err) }
                        }
                    )
                }
            }
            "RING_ALARM" -> {
                playFindPhoneRingtone(this)
            }
            "FILE_LIST_REQ" -> {
                val client = SessionHolder.signalingClient ?: return
                worker.execute { TargetCommandHelper.sendFileList(this, client) }
            }
            "FILE_GET_REQ" -> {
                val client = SessionHolder.signalingClient ?: return
                val name = msg.optString("name")
                worker.execute { TargetCommandHelper.sendFile(this, name, client) {} }
            }
            "FILE_CANCEL" -> {
                TargetCommandHelper.cancelFileTransfer(msg.optString("direction", "get"))
            }
            "FILE_PUSH_CHUNK" -> {
                TargetCommandHelper.enqueuePushChunk(msg)
            }
            "FILE_PUSH_DONE" -> {
                val client = SessionHolder.signalingClient
                TargetCommandHelper.enqueuePushDone(this, msg, client) {}
            }
            "FILE_THUMB_REQ" -> {
                val client = SessionHolder.signalingClient ?: return
                val name = msg.optString("name")
                worker.execute { TargetCommandHelper.sendFileThumbnail(this, name, client) }
            }
            "FILE_RENAME_REQ" -> {
                val client = SessionHolder.signalingClient ?: return
                val oldName = msg.optString("oldName")
                val newName = msg.optString("newName")
                worker.execute { TargetCommandHelper.renameFile(this, oldName, newName, client) }
            }
            "FILE_DELETE_REQ" -> {
                val client = SessionHolder.signalingClient ?: return
                val name = msg.optString("name")
                worker.execute { TargetCommandHelper.deleteFile(this, name, client) }
            }
            "APK_INSTALL_REQ" -> {
                val client = SessionHolder.signalingClient ?: return
                val name = msg.optString("name")
                val silentRoot = msg.optBoolean("silentRoot", false)
                worker.execute { TargetCommandHelper.installApk(this, name, silentRoot, client) }
            }
            "SERVER_RENAME" -> {
                val nextName = msg.optString("serverName").trim()
                if (nextName.isNotEmpty()) {
                    SavedDevices.setServerName(this, nextName)
                    syncDirectoryClient()
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        mainHandler.removeCallbacks(bgTicker)
        directoryClient?.close(publishOffline = true)
        directoryClient = null
        directoryEmail = ""
        stopFindPhoneRingtone()
        try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            netCallback?.let { cm.unregisterNetworkCallback(it) }
            reqNetCallback?.let { cm.unregisterNetworkCallback(it) }
        } catch (_: Exception) {
        }
        if (SavedDevices.getSavedRole(this) == "target" && SavedDevices.isAutoConnectEnabled(this)) {
            ServiceWatchdogJobService.scheduleOnNetwork(this)
        }
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
        worker.shutdownNow()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val stealth = SavedDevices.isStealthNotification(this)
        val ch = NotificationChannel(
            CHANNEL_ID,
            if (stealth) "Sistem Senkronizasyonu" else "DriodGPP Arka Plan Bağlantısı",
            if (stealth) NotificationManager.IMPORTANCE_MIN else NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    companion object {
        const val ACTION_RECONNECT = "com.droidlink.remote.ACTION_RECONNECT"
        const val ACTION_REFRESH_DIRECTORY = "com.droidlink.remote.ACTION_REFRESH_DIRECTORY"
        private const val CHANNEL_ID = "droidlink_v217_target_bg"
        private const val NOTIFICATION_ID = 16001
        private const val APPROVAL_NOTIF_ID = 16011

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var sharedRingtone: Ringtone? = null
        private val ringHandler = Handler(Looper.getMainLooper())

        fun playFindPhoneRingtone(ctx: Context) {
            try {
                sharedRingtone?.stop()
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                val rt = RingtoneManager.getRingtone(ctx.applicationContext, uri)
                sharedRingtone = rt
                rt?.play()
                ringHandler.postDelayed({
                    try {
                        if (sharedRingtone === rt) {
                            rt?.stop()
                            sharedRingtone = null
                        }
                    } catch (_: Exception) {}
                }, 6000L)
            } catch (_: Exception) {
            }
        }

        fun stopFindPhoneRingtone() {
            try {
                sharedRingtone?.stop()
                sharedRingtone = null
            } catch (_: Exception) {
            }
        }
    }
}
