package com.droidlink.remote.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.droidlink.remote.BuildConfig
import com.droidlink.remote.network.DiscoveredServer
import com.droidlink.remote.network.SignalingClient
import com.droidlink.remote.network.UpdateInfo
import com.droidlink.remote.security.PinGenerator
import com.droidlink.remote.service.LauncherMode
import com.droidlink.remote.service.SavedDevice
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

class RemoteFile(val name: String, val size: Long)

class RemoteApp(val label: String, val pkg: String)

class ChatLine(val mine: Boolean, val text: String)

class MirroredNotif(val app: String, val title: String, val text: String, val time: String, val key: String = "")

class IncomingFile(val name: String, total: Int) {
    val chunks = ConcurrentHashMap<Int, ByteArray>()
    var expectedTotal by mutableStateOf(total)
    var received by mutableStateOf(0)
}

class UiState {
    var role by mutableStateOf(if (BuildConfig.APP_ROLE == "server") "target" else "controller")
    var brokerUrl by mutableStateOf(SignalingClient.DEFAULT_BROKER)
    var autoBroker by mutableStateOf(true)
    var channelScanning by mutableStateOf(false)
    var pin by mutableStateOf(PinGenerator.generateComplexPin())
    var pinInput by mutableStateOf("")
    var status by mutableStateOf("Hazır · QR veya güvenlik kodu ile bağlanın")
    var roomActive by mutableStateOf(false)
    var peerConnected by mutableStateOf(false)
    var rtcConnected by mutableStateOf(false)
    var rtcVideoActive by mutableStateOf(false)
    var remoteStreamExpected by mutableStateOf(false)
    var rtcVideoWidth by mutableStateOf(0)
    var rtcVideoHeight by mutableStateOf(0)
    var rtcIceType by mutableStateOf("")
    var rtcBitrateKbps by mutableStateOf(0)
    var rtcResolution by mutableStateOf("")
    var rtcFps by mutableStateOf(0)
    var remoteAudioListening by mutableStateOf(false)
    var micPttActive by mutableStateOf(false)
    var turnUrl by mutableStateOf("")
    var turnUser by mutableStateOf("")
    var turnPass by mutableStateOf("")
    var turnTesting by mutableStateOf(false)
    var turnTestResult by mutableStateOf<String?>(null)
    var remoteAppVersion by mutableStateOf<String?>(null)
    var controlEnabled by mutableStateOf(false)
    var sharing by mutableStateOf(false)
    var a11yOn by mutableStateOf(false)
    var cameraGranted by mutableStateOf(false)
    var audioGranted by mutableStateOf(false)
    var batteryOptIgnored by mutableStateOf(false)
    var notifAccessOn by mutableStateOf(false)
    var allFilesAccess by mutableStateOf(false)
    var rootProjectMediaGranted by mutableStateOf(false)
    var appLockPin by mutableStateOf<String?>(null)
    var appLocked by mutableStateOf(false)
    var biometricEnabled by mutableStateOf(false)
    var sessionApprovalRequired by mutableStateOf(false)
    var pendingPeerApproval by mutableStateOf(false)
    var callProtectEnabled by mutableStateOf(true)
    var autoConnect by mutableStateOf(true)
    var wallpaperId by mutableStateOf(0)
    var accentId by mutableStateOf(0)
    var launcherMode by mutableStateOf(LauncherMode.DEFAULT.id)
    var hideFromRecents by mutableStateOf(false)
    var secureScreen by mutableStateOf(false)
    var stealthNotification by mutableStateOf(false)
    var hidePinOnScreen by mutableStateOf(false)
    var pinRevealed by mutableStateOf(false)
    var callProtected by mutableStateOf(false)
    var appVersion by mutableStateOf(BuildConfig.VERSION_NAME)
    var updateInfo by mutableStateOf<UpdateInfo?>(null)
    var updateProgress by mutableStateOf<Int?>(null)
    var updateChecking by mutableStateOf(false)
    var fullscreen by mutableStateOf(false)
    var keyboardOpen by mutableStateOf(false)
    var quality by mutableStateOf("AUTO")
    var streamMode by mutableStateOf<String?>(null)
    var battery by mutableStateOf<Int?>(null)
    var charging by mutableStateOf(false)
    var tempC by mutableStateOf<Float?>(null)
    var ramFreeMb by mutableStateOf<Long?>(null)
    var storageFreeGb by mutableStateOf<Float?>(null)
    var netType by mutableStateOf<String?>(null)
    var frame by mutableStateOf<Bitmap?>(null)
    var camPhoto by mutableStateOf<Bitmap?>(null)
    var camStreaming by mutableStateOf(false)
    var camFront by mutableStateOf(false)
    var torchOn by mutableStateOf(false)
    var remoteClipboard by mutableStateOf<String?>(null)
    var latencyMs by mutableStateOf<Int?>(null)
    var fps by mutableStateOf(0)
    var accountEmail by mutableStateOf("")
    var pendingAccountEmail by mutableStateOf("")
    var serverName by mutableStateOf("")
    var discoveredServers by mutableStateOf<List<DiscoveredServer>>(emptyList())
    var directoryScanning by mutableStateOf(false)
    var directoryStatus by mutableStateOf("")
    var activeServerName by mutableStateOf<String?>(null)
    var openSessionNonce by mutableStateOf(0)
    var savedDevices by mutableStateOf<List<SavedDevice>>(emptyList())
    var savedOnlineMap by mutableStateOf<Map<String, Boolean?>>(emptyMap())
    var checkingSavedOnline by mutableStateOf(false)
    var files by mutableStateOf<List<RemoteFile>>(emptyList())
    var apps by mutableStateOf<List<RemoteApp>>(emptyList())
    var incoming by mutableStateOf<IncomingFile?>(null)
    var downloading by mutableStateOf<String?>(null)
    var pushingFile by mutableStateOf<String?>(null)
    var pushProgress by mutableStateOf<Int?>(null)
    var folderName by mutableStateOf<String?>(null)
    val chat = mutableStateListOf<ChatLine>()
    val notifications = mutableStateListOf<MirroredNotif>()
    val fileThumbs = mutableStateMapOf<String, Bitmap>()

    var frameCounter = 0
    var lastPongAt = 0L
    var lastPeerSeenAt = 0L
    var downloadRequestedAt = 0L
    var lastChunkAt = 0L
    var pushRequestedAt = 0L

    fun resetSession(clearHistory: Boolean = false) {
        peerConnected = false
        rtcConnected = false
        rtcVideoActive = false
        remoteStreamExpected = false
        rtcVideoWidth = 0
        rtcVideoHeight = 0
        rtcIceType = ""
        rtcBitrateKbps = 0
        rtcResolution = ""
        rtcFps = 0
        remoteAudioListening = false
        micPttActive = false
        remoteAppVersion = null
        channelScanning = false
        pendingPeerApproval = false
        controlEnabled = false
        fullscreen = false
        keyboardOpen = false
        frame = null
        camPhoto = null
        camStreaming = false
        torchOn = false
        remoteClipboard = null
        battery = null
        tempC = null
        ramFreeMb = null
        storageFreeGb = null
        netType = null
        latencyMs = null
        fps = 0
        streamMode = null
        callProtected = false
        files = emptyList()
        fileThumbs.clear()
        apps = emptyList()
        incoming = null
        downloading = null
        pushingFile = null
        pushProgress = null
        frameCounter = 0
        lastPongAt = 0L
        lastPeerSeenAt = 0L
        lastChunkAt = 0L
        pushRequestedAt = 0L
        if (clearHistory) {
            activeServerName = null
            chat.clear()
            notifications.clear()
        }
    }
}

interface Actions {
    fun send(type: String, qos: Int = 1, build: JSONObject.() -> Unit = {})
    fun startTarget()
    fun connectController(pin: String)
    fun reconnectNow()
    fun scanQr()
    fun disconnect()
    fun requestScreenShare()
    fun stopScreenShare()
    fun requestCameraPermission()
    fun requestAudioPermission()
    fun requestBatteryOptimizationExemption()
    fun openNotificationAccess()
    fun requestAllFilesAccess()
    fun grantRootProjectMedia()
    fun openAccessibility()
    fun openAppSettings()
    fun stopRing()
    fun setQuality(profile: String)
    fun download(file: RemoteFile)
    fun cancelDownload()
    fun pushFile()
    fun cancelPush()
    fun pickFolder()
    fun saveDevice(name: String, pin: String)
    fun removeDevice(pin: String)
    fun checkSavedDevicesOnline()
    fun regeneratePin()
    fun startCamStream(front: Boolean)
    fun stopCamStream()
    fun toggleRemoteAudioListen()
    fun setPttActive(active: Boolean)
    fun saveAppLock(pin: String?)
    fun setBiometric(enabled: Boolean)
    fun unlockWithBiometric()
    fun lockAppNow()
    fun setSessionApproval(required: Boolean)
    fun approvePendingPeer(approved: Boolean)
    fun setCallProtect(enabled: Boolean)
    fun setAutoConnect(enabled: Boolean)
    fun setAutoBroker(enabled: Boolean)
    fun setWallpaper(id: Int)
    fun setAccent(id: Int)
    fun setLauncherMode(mode: String)
    fun setHideFromRecents(hide: Boolean)
    fun setSecureScreen(secure: Boolean)
    fun setStealthNotification(stealth: Boolean)
    fun setHidePinOnScreen(hide: Boolean)
    fun switchRole(newRole: String)
    fun setBroker(url: String)
    fun setTurnConfig(url: String, user: String, pass: String)
    fun testTurn()
    fun checkForUpdates(manual: Boolean = true)
    fun installUpdate()
    fun saveCurrentFrame()
    fun toggleTorch()
    fun requestRemoteClipboard()
    fun requestAppList()
    fun launchRemoteApp(pkg: String)
    fun signInWithGmail()
    fun signInAccount(email: String, password: String)
    fun signOutGmail()
    fun saveServerName(name: String)
    fun refreshDiscoveredServers()
    fun connectToServer(server: DiscoveredServer)
    fun renameDiscoveredServer(server: DiscoveredServer, newName: String)
    fun deleteDiscoveredServer(server: DiscoveredServer)
    fun wakeDiscoveredServer(server: DiscoveredServer)
    fun requestFileThumb(file: RemoteFile)
    fun renameRemoteFile(oldName: String, newName: String)
    fun deleteRemoteFile(name: String)
    fun installRemoteApk(name: String, silentRoot: Boolean)
    fun openSessionTab()
}
